package com.icecheat.opmatica.client.history;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.history.Checkpoint.Kind;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Keeps states of the schematic in which the player builds, so that they can go back to one of them, also after the next
 * start of the game. The game only copies the blocks, a little in every tick, and everything else happens in the
 * background. Main thread only.
 */
public final class History {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** Copying this many blocks takes a fraction of a millisecond. */
    private static final int BLOCKS_PER_TICK = 1 << 20;
    private static final long MINUTE_NANOS = 60_000_000_000L;
    private static final int MOST_MINUTES = 24 * 60;

    /** What happens at the moment. Only one of it at a time. */
    public enum Work { NONE, KEEPING, GOING_BACK }

    private static History current;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Workspace workspace;
    private final SchematicEditor editor;
    private List<Checkpoint> checkpoints = List.of();
    private boolean listed;
    private Work work = Work.NONE;
    private boolean failed;

    /** The state of the editor that was kept last, and when. */
    private int kept;
    private long keptAt = System.nanoTime();

    /** Why a copy is being made, or null. */
    private Kind copying;
    private CompletableFuture<BlockGrid> empty;
    private BlockGrid source;
    private BlockGrid.Copying copy;

    private History(Workspace workspace) {
        this.workspace = workspace;
        editor = workspace.editor();
        // Nothing has been kept yet.
        kept = editor.revision() - 1;
    }

    // ---- While the player is in the schematic ----------------------------------------------------------------

    /** The states of the schematic in which the player is, or null when they are in none. */
    public static History current() { return current; }

    /** The player has entered the opened schematic. */
    public static void start(Workspace workspace) {
        current = new History(workspace);
        current.refresh();
        if (minutes() > 0 && Room.mayBuild()) current.beginCopy(Kind.ENTERED);
    }

    /** The player leaves the schematic. Whatever has not been kept yet is kept now. */
    public static void stop() {
        if (current == null) return;
        History history = current;
        current = null;
        boolean unfinished = history.copying == Kind.MARKED;
        history.stopCopy();
        if (unfinished || minutes() > 0 && history.isNew() && Room.mayBuild()) history.keepNow(unfinished ? Kind.MARKED : Kind.LEFT);
    }

    /** Call it once per tick while the player is in the schematic. */
    public static void tick() {
        if (current != null) current.proceed();
    }

    public Workspace workspace() { return workspace; }

    private boolean isNew() { return editor.revision() != kept; }

    private void proceed() {
        if (copying != null) {
            goOnCopying();
            return;
        }
        int minutes = minutes();
        if (minutes == 0 || work != Work.NONE || !isNew() || System.nanoTime() - keptAt < minutes * MINUTE_NANOS || !Room.mayBuild()) return;
        beginCopy(Kind.AUTOMATIC);
    }

    private void beginCopy(Kind kind) {
        stopCopy();
        copying = kind;
        if (work == Work.NONE) work = Work.KEEPING;
        source = editor.grid();
        int width = source.width, height = source.height, length = source.length;
        // Making room for many blocks takes longer than copying some of them.
        empty = CompletableFuture.supplyAsync(() -> new BlockGrid(width, height, length), OPMaticaClient.getExecutor());
    }

    private void goOnCopying() {
        if (source != editor.grid()) {
            // The schematic has got another size.
            beginCopy(copying);
            return;
        }
        if (!empty.isDone()) return;
        if (empty.isCompletedExceptionally()) {
            // Not enough memory. The next attempt comes after the usual time.
            keptAt = System.nanoTime();
            stopCopy();
            finished(true);
            return;
        }
        if (copy == null) copy = source.copyInto(empty.join());
        BlockGrid grid = copy.proceed(BLOCKS_PER_TICK);
        if (grid == null) return;
        Kind kind = copying;
        stopCopy();
        keep(kind, grid);
    }

    private void stopCopy() {
        if (copy != null) copy.stop();
        copying = null;
        copy = null;
        source = null;
        empty = null;
    }

    private void keepNow(Kind kind) {
        try {
            keep(kind, editor.grid().copy());
        } catch (OutOfMemoryError e) {
            LOGGER.warn("There is not enough memory to keep the state of the schematic");
        }
    }

    /** @param grid a copy of the blocks as they are now */
    private void keep(Kind kind, BlockGrid grid) {
        kept = editor.revision();
        keptAt = System.nanoTime();
        SchematicDocument now = editor.document();
        SchematicDocument state = new SchematicDocument(grid, now.offset(), new HashMap<>(now.blockEntities()), List.copyOf(now.entities()),
                now.author(), now.description());
        String schematic = key(workspace.info()), title = workspace.info().title();
        long time = System.currentTimeMillis();
        inBackground(() -> HistoryFiles.keep(HistoryFiles.root(), schematic, title, state, kind, time));
    }

    // ---- On the disk -----------------------------------------------------------------------------------------

    private interface DiskWork {
        void run() throws IOException;
    }

    private static final DiskWork NOTHING = () -> {};

    /** What belongs together also has the same name in the library, whatever format the file has. */
    private static String key(SchematicInfo info) { return info.folder() + "/" + info.title(); }

    /** Does something with the files and reads the list again. */
    private void inBackground(DiskWork action) {
        String schematic = key(workspace.info());
        execute(() -> {
            boolean problem = attempt(action);
            List<Checkpoint> found = null;
            try {
                found = HistoryFiles.list(HistoryFiles.root(), schematic);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("The kept states of the schematic could not be listed", e);
                problem = true;
            }
            List<Checkpoint> result = found;
            boolean reported = problem;
            client.execute(() -> {
                if (result != null) checkpoints = result;
                listed = true;
                // Reading the list again does not make up for a state that could not be kept.
                finished(reported || action == NOTHING && failed);
            });
        });
    }

    private static void execute(Runnable action) {
        try {
            OPMaticaClient.getExecutor().execute(action);
        } catch (RejectedExecutionException closing) {
            // The game ends, and nobody else works any more.
            action.run();
        }
    }

    /** Returns true when it has failed. */
    private static boolean attempt(DiskWork action) {
        try {
            action.run();
            return false;
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            LOGGER.warn("The state of the schematic could not be kept", e);
            return true;
        }
    }

    private void finished(boolean problem) {
        failed = problem;
        if (work == Work.KEEPING && copying == null) work = Work.NONE;
    }

    /** Finds the kept states of any schematic, the oldest first. The answer comes on the main thread. */
    public static void list(SchematicInfo info, Consumer<List<Checkpoint>> then) {
        execute(() -> {
            List<Checkpoint> found = List.of();
            try {
                found = HistoryFiles.list(HistoryFiles.root(), key(info)).reversed();
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("The kept states of the schematic could not be listed", e);
            }
            List<Checkpoint> result = found;
            MinecraftClient.getInstance().execute(() -> then.accept(result));
        });
    }

    /** Reads the list again. */
    public void refresh() { inBackground(NOTHING); }

    /** A schematic has got another name or lies in another folder. */
    public static void moved(SchematicInfo before, SchematicInfo now) {
        String old = key(before);
        // Another file of the same name shares the states, and they stay with it.
        if (SchematicLoader.library().entries().stream().anyMatch(other -> key(other).equals(old))) return;
        execute(() -> attempt(() -> HistoryFiles.move(HistoryFiles.root(), old, key(now))));
    }

    // ---- For the interface -----------------------------------------------------------------------------------

    /** How often a state is kept while something changes. 0 means only when the player wants it. */
    public static int minutes() { return Math.clamp(ConfigManager.getConfig().playerMode.historyMinutes, 0, MOST_MINUTES); }

    public static void setMinutes(int minutes) {
        ConfigManager.getConfig().playerMode.historyMinutes = minutes;
        ConfigManager.save();
    }

    /** All kept states, the newest first. */
    public List<Checkpoint> checkpoints() { return checkpoints; }
    /** False until the files have been listed. */
    public boolean isListed() { return listed; }
    public Work work() { return work; }
    /** The last thing did not work, for example because the disk is full. */
    public boolean hasFailed() { return failed; }

    /** Keeps the state as it is now, until the player deletes it. */
    public void mark() {
        if (work != Work.NONE) return;
        CreativeMode.flush();
        beginCopy(Kind.MARKED);
    }

    public void delete(Checkpoint checkpoint) {
        checkpoints = checkpoints.stream().filter(other -> !other.equals(checkpoint)).toList();
        inBackground(() -> HistoryFiles.delete(checkpoint));
    }

    /**
     * Goes back to a state. What is there now is kept before.
     *
     * @param done hears whether it has worked
     */
    public void goBack(Checkpoint checkpoint, Consumer<Boolean> done) {
        if (work != Work.NONE || !Room.mayBuild()) return;
        work = Work.GOING_BACK;
        execute(() -> {
            SchematicDocument read = null;
            try {
                read = SchematicTransfer.read(checkpoint.file()).document();
            } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
                LOGGER.warn("The kept state {} could not be read", checkpoint.file(), e);
            }
            SchematicDocument state = read;
            client.execute(() -> {
                work = Work.NONE;
                done.accept(state != null && this == current && replace(state));
            });
        });
    }

    private boolean replace(SchematicDocument state) {
        CreativeMode.flush();
        stopCopy();
        if (isNew()) keepNow(Kind.BEFORE);
        return CreativeMode.restore(editor, state);
    }
}
