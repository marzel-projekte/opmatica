package com.icecheat.opmatica.client.history;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Plays how a schematic came to be. It needs nothing but the states that {@link History} keeps anyway: between two of
 * them the changed blocks appear from the bottom up. Only the states that are needed right now are in memory, and the
 * schematic itself is never touched. Main thread only.
 */
public final class TimeLapse {
    /** So long the whole film takes, unless there are very few or very many states. */
    private static final float SECONDS = 24, SHORTEST_STEP = 0.4F, LONGEST_STEP = 6;
    private static final int PLACES_PER_FRAME = 4 << 20;
    /** Up to this size the next state is loaded while the one before is still being played. */
    private static final int LOAD_AHEAD = 8 << 20;

    /** Everything that is needed to play the way to a state. {@code start} is null while the size stays the same. */
    private record Step(int index, BlockGrid start, BlockPos offset, BlockGrid goal, int changes) {}

    private final MinecraftClient client = MinecraftClient.getInstance();
    private List<Checkpoint> states = List.of();
    private boolean listed, playing = true, loading;
    private volatile boolean closed;
    /** The state that was chosen by hand, or -1. */
    private int wanted;

    /** What is visible. It becomes like {@link #goal}, which never changes. */
    private BlockGrid shown;
    private BlockPos offset = BlockPos.ORIGIN;
    private BlockGrid goal;
    private int[] indices;
    private int index, cell, changed, changes;
    private float progress;
    private Step next;

    public TimeLapse(SchematicInfo info) {
        History.list(info, found -> {
            if (closed) return;
            states = new ArrayList<>(found);
            listed = true;
        });
    }

    /** Nothing is kept in memory afterwards. */
    public void close() {
        closed = true;
        forget();
    }

    private void forget() {
        shown = goal = null;
        next = null;
        indices = null;
    }

    public boolean isListed() { return listed; }
    public int size() { return states.size(); }
    /** The state that is shown or to which the film is on its way. */
    public int index() { return wanted >= 0 ? wanted : index; }
    public Checkpoint state() { return states.get(index()); }
    public boolean isPlaying() { return playing; }
    /** The blocks to be drawn, or null while nothing has been loaded. */
    public BlockGrid grid() { return shown; }
    /** Where the first block lies, relative to the origin of a placement. Changes when the schematic has grown. */
    public BlockPos offset() { return offset; }

    public void setPlaying(boolean play) {
        if (play && !playing && index == states.size() - 1 && isReached()) wanted = 0;
        playing = play;
    }

    public void show(int state) {
        if (state != index()) wanted = state;
    }

    private boolean isReached() { return goal == null || cell == goal.volume(); }

    /** Call it once per frame. */
    public void proceed(float seconds, int speed) {
        if (!listed || closed || states.size() < 2) return;
        if (wanted >= 0) {
            next = null;
            if (!loading) load(wanted, null);
            return;
        }
        if (!playing || shown == null) return;
        boolean last = index == states.size() - 1;
        if (!isReached()) {
            float length = Math.clamp(SECONDS / (states.size() - 1), SHORTEST_STEP, LONGEST_STEP);
            progress = Math.min(1, progress + Math.min(seconds, 0.1F) * speed / length);
            int[] done = shown.approach(goal, indices, cell, PLACES_PER_FRAME, (int) Math.ceil((double) progress * changes) - changed);
            cell = done[0];
            changed += done[1];
            if (!last && next == null && !loading && shown.volume() <= LOAD_AHEAD) load(index + 1, goal);
        } else if (last) {
            playing = false;
        } else if (next != null) {
            Step step = next;
            next = null;
            begin(step);
        } else if (!loading) {
            load(index + 1, goal);
        }
    }

    private void begin(Step step) {
        index = step.index();
        if (step.start() != null) {
            shown = step.start();
            offset = step.offset();
        }
        goal = step.goal();
        changes = step.changes();
        changed = cell = 0;
        progress = 0;
        indices = new int[goal.palette().size()];
        for (int i = 1; i < indices.length; i++) indices[i] = shown.indexOf(goal.palette().get(i));
    }

    /** @param before what will be visible when the state is needed, or null to begin with the state itself */
    private void load(int state, BlockGrid before) {
        loading = true;
        Checkpoint checkpoint = states.get(state);
        BlockPos from = offset;
        OPMaticaClient.getExecutor().execute(() -> {
            Step step = null;
            try {
                if (!closed) step = read(state, checkpoint, before, from);
            } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
                LoggerFactory.getLogger("OPMatica").warn("The kept state {} could not be read", checkpoint.file(), e);
            }
            Step result = step;
            client.execute(() -> loaded(checkpoint, before, result));
        });
    }

    private void loaded(Checkpoint checkpoint, BlockGrid before, Step step) {
        loading = false;
        if (closed) return;
        if (step == null) {
            // It may have been deleted in the meantime. The film goes on without it.
            int at = states.indexOf(checkpoint);
            states.remove(at);
            if (at < index) index--;
            if (wanted >= states.size()) wanted = states.size() - 1;
            if (states.size() < 2) forget();
        } else if (wanted >= 0) {
            if (before != null || step.index() != wanted) return;
            wanted = -1;
            begin(step);
            cell = goal.volume();
        } else if (before == goal) {
            next = step;
        }
    }

    private static Step read(int index, Checkpoint checkpoint, BlockGrid before, BlockPos from) throws IOException {
        SchematicDocument document = SchematicTransfer.read(checkpoint.file()).document();
        BlockGrid grid = document.grid();
        BlockPos at = document.offset();
        if (before == null) return new Step(index, grid.copy(), at, grid, 0);
        int x = Math.min(from.getX(), at.getX()), y = Math.min(from.getY(), at.getY()), z = Math.min(from.getZ(), at.getZ());
        int width = Math.max(from.getX() + before.width, at.getX() + grid.width) - x;
        int height = Math.max(from.getY() + before.height, at.getY() + grid.height) - y;
        int length = Math.max(from.getZ() + before.length, at.getZ() + grid.length) - z;
        if ((long) width * height * length > BlockGrid.MAX_VOLUME) return new Step(index, grid.copy(), at, grid, 0);
        BlockPos corner = new BlockPos(x, y, z);
        BlockGrid start = fit(before, from, corner, width, height, length), goal = fit(grid, at, corner, width, height, length);
        int[] changes = {0};
        goal.compare(start, 0, 0, 0, (cx, cy, cz, now) -> changes[0]++);
        return new Step(index, start == before ? null : start, corner, goal, changes[0]);
    }

    private static BlockGrid fit(BlockGrid grid, BlockPos at, BlockPos corner, int width, int height, int length) {
        if (at.equals(corner) && grid.width == width && grid.height == height && grid.length == length) return grid;
        return grid.part(corner.getX() - at.getX(), corner.getY() - at.getY(), corner.getZ() - at.getZ(), width, height, length);
    }
}
