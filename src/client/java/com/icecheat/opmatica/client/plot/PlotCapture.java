package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.creative.SchematicSpace;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.debug.gizmo.GizmoDrawer;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Copies the plot on which the player stands into a schematic and lets them play inside of it. The server says who may
 * build there. What is too far away to be seen is copied as soon as the player has flown there. Main thread only.
 */
public final class PlotCapture implements PlotShape.Roads {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** How long the server may take for an answer, and how often the surroundings are looked at, in ticks. */
    private static final int ANSWER_TICKS = 100, LOOK_TICKS = 5;
    private static final int COMMAND_TICKS = 30;
    /** For how long new roads are looked at in one tick, in nanoseconds. The others follow in the next one. */
    private static final long ROADS_NANOS = 4_000_000, COPY_NANOS = 4_000_000;
    /** Behind the edge of a plot comes a row of stairs. It is looked for in this distance from the plot. */
    private static final int STAIRS_DISTANCE = 4;
    /** So many equal stairs in one row make an edge. A few may be missing. */
    private static final int STAIRS_IN_ROW = PlotPlan.PLOT * 3 / 4;
    /** An edge is still whole when so many blocks of it are missing. From so many on it is the rest of one. */
    private static final int EDGE_MISSING = 2, EDGE_REST = 4;
    /** What is near is sent a moment later. Pictures of maps may take as long as an answer. */
    private static final int SETTLE_TICKS = 20;
    /** Curtains around what is missing. */
    private static final int MISSING_EDGE = 0xFFFFCC00, MISSING_FILL = 0x40FFCC00;
    private static final float MISSING_EDGE_WIDTH = 2;
    /** Light reaches this far. */
    private static final int LIGHT = 15;
    /** Reading signs and so on takes no longer than this in one tick. */
    private static final long READ_NANOS = 1_000_000;
    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    private enum Step { INFO, LOOK, SAVE, OPEN }

    private static PlotCapture active;

    /**
     * A part of the world as the player has seen it last. Minecraft leaves the blocks of a chunk as they are when it
     * unloads it, but takes the signs and so on out of it.
     */
    private record Seen(WorldChunk chunk, List<BlockEntity> data) {}

    /** Equal blocks along a road, on one of its sides. Without a block it counts all of them. */
    private record Row(int distance, int y, Block block, boolean far) {}

    /** What lies along a road: whether there are stairs on both sides, and what may be an edge, with its length. */
    private record RoadSides(boolean stairs, Map<PlotShape.Edge, Integer> near, Map<PlotShape.Edge, Integer> behind) {}

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Workspace workspace;
    private final Citybuild citybuild;
    private final ClientWorld world;
    /** Where the player was when they asked for the plot. */
    private final BlockPos start;
    private final Map<Long, Seen> seen = new HashMap<>();
    private final Map<PlotShape.Road, RoadSides> roads = new HashMap<>();
    /** Until when roads are looked at in this tick, and whether some of them have to wait for the next one. */
    private long roadsUntil;
    private boolean roadsLeft, lookedNow;
    /** The height of the edges, or null while no road with one has been seen. */
    private Integer edgeY;
    private final StringBuilder answer = new StringBuilder();
    private Step step = Step.INFO;
    private int ticks;
    /** For how long everything has been seen, in ticks. */
    private int settled;
    private PlotInfo info;
    /** Number of merged plots, or 0 as long as the server has not told it. */
    private int size;
    /** How often this has asked for the number, and how many titles and numbers have come. More are for the player. */
    private int asked, titles, sizes;
    /** The chunks to which the player still has to fly. */
    private Set<Long> missing = Set.of();
    /** What the player was told last. */
    private int percent;
    /** What is left to copy. Hundreds of chunks and entities would hold up the game. */
    private final Deque<Runnable> copying = new ArrayDeque<>();
    private SchematicInfo saved;
    private SchematicDocument copied;
    /** Already gets the chunks that the player has seen. Null when it would not help. */
    private SchematicSpace early;
    /** What the player has seen of the plot until now, its chunks, and those of the schematic. */
    private PlotShape shape;
    private Set<Long> plotChunks = Set.of();
    private List<ChunkPos> wanted = List.of();
    /** The chunk whose signs and so on are being read, what is left of them, and until when this may take in this tick. */
    private Seen reading;
    private Iterator<BlockEntity> unread;
    private Map<BlockPos, NbtCompound> read;
    private long readUntil;
    /** The north west corner of the schematic. */
    private BlockPos corner;

    private PlotCapture(Workspace workspace, Citybuild citybuild) {
        this.workspace = workspace;
        this.citybuild = citybuild;
        world = client.world;
        start = client.player.getBlockPos();
    }

    public static void register() {
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || active == null || !active.take(message.getString()));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            PlotView.tick(client);
            if (active != null) active.tick();
        });
    }

    public static boolean isRunning() { return active != null; }

    /** Closes the opened schematic and begins. The player has to be in the world of the server. */
    public static void start(Workspace workspace, Citybuild citybuild) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (active != null || client.player == null || CreativeMode.isActive()) return;
        workspace.close();
        active = new PlotCapture(workspace, citybuild);
        client.player.networkHandler.sendChatCommand("p i");
        active.show(Text.translatable("opmatica.ui.capture.asking"));
    }

    public static void cancel() {
        if (active != null) active.end("cancelled");
    }

    private void end(String reason, Object... values) {
        active = null;
        if (early != null) early.close();
        if (client.player != null) client.player.sendMessage(Text.translatable("opmatica.ui.capture." + reason, values), false);
    }

    private void show(Text text) { client.inGameHud.setOverlayMessage(text, false); }

    // ---- What the server says --------------------------------------------------------------------------------

    /** Returns true for an answer that only this has asked for. */
    private boolean take(String message) {
        String text = Formatting.strip(message);
        if (step == Step.INFO) {
            // Some servers send every line on its own.
            boolean begins = answer.isEmpty() && text.contains("INFO");
            if (!begins && (answer.isEmpty() || !text.contains("INFO") && !text.matches("(?s)\\s*\\p{L}+:.*"))) return false;
            answer.append(text).append('\n');
            if (answer.indexOf("INFO") != answer.lastIndexOf("INFO")) client.execute(this::takeInfo);
            return true;
        }
        if (step == Step.LOOK && titles < asked && text.contains(PlotInfo.LIMIT_TITLE)) {
            titles++;
            return true;
        }
        if (step == Step.LOOK && sizes < asked && PlotInfo.readSize(text) > 0) {
            sizes++;
            size = PlotInfo.readSize(text);
            return true;
        }
        return false;
    }

    private void takeInfo() {
        if (active != this || step != Step.INFO) return;
        info = PlotInfo.read(answer.toString());
        if (info == null) {
            end("no_info");
        } else if (!info.mayBuild(client.getSession().getUsername())) {
            end("not_allowed", info.plotX() + ";" + info.plotZ());
        } else {
            step = Step.LOOK;
            ticks = 0;
            early = SchematicSpace.early();
            // A living world has to load something as well.
            if (early == null) CreativeMode.prepare();
        }
    }

    // ---- Looking at the plot ---------------------------------------------------------------------------------

    private void tick() {
        if (client.world != world || client.player == null) {
            // The finished file stays, and playing inside of another schematic is no reason to open it.
            end(saved == null ? "left" : "saved_only", saved == null ? "" : saved.title());
            return;
        }
        ticks++;
        switch (step) {
            case INFO -> {
                if (ticks > ANSWER_TICKS) end("no_info");
            }
            case LOOK -> {
                // The server only takes one command per second. The second one is for an answer that did not come.
                if (size == 0 && (ticks == COMMAND_TICKS || ticks == 2 * COMMAND_TICKS)) {
                    client.player.networkHandler.sendChatCommand("p limit");
                    asked++;
                }
                if (roadsLeft || ticks % LOOK_TICKS == 0) look();
                if (step == Step.LOOK && early != null && shape != null) {
                    readUntil = System.nanoTime() + READ_NANOS;
                    early.collect(client.player.getChunkPos(), wanted, this::piece);
                }
                if (step == Step.LOOK && !missing.isEmpty() && !client.options.hudHidden) GizmoDrawing.collect((drawer, opacity) -> drawMissing(drawer));
            }
            case OPEN -> open();
            case SAVE -> {
                long begin = System.nanoTime();
                while (!copying.isEmpty() && System.nanoTime() - begin < COPY_NANOS) copying.remove().run();
            }
        }
    }

    private void look() {
        seeAround();
        List<PlotShape.Id> known = new ArrayList<>(List.of(new PlotShape.Id(info.plotX(), info.plotZ())));
        // Merged plots all have the same number, so the one below the player belongs to it as well.
        PlotShape.Id here = PlotShape.at(citybuild.roadWidth, start.getX(), start.getZ());
        if (here != null) known.add(here);
        roadsUntil = System.nanoTime() + ROADS_NANOS;
        roadsLeft = lookedNow = false;
        PlotShape shape = new PlotShape(citybuild.roadWidth, known, this);
        if (roadsLeft) return;
        if (shape.size() >= PlotShape.MAX_PLOTS) {
            end("no_edge", citybuild.name());
            return;
        }
        PlotView.look(client);

        // The road around the plot belongs to the server, so nobody has to come near it for animals and frames.
        Set<Long> needed = new LinkedHashSet<>(), own = new HashSet<>();
        for (PlotShape.Area piece : shape.pieces()) {
            addChunks(piece.grow(citybuild.roadWidth), needed);
            addChunks(piece.grow(1), own);
        }
        prepare(shape, Set.copyOf(needed));
        int copied = needed.size();
        needed.removeIf(chunk -> (PlotView.isSeen(chunk) || !own.contains(chunk)) && see(ChunkPos.getPackedX(chunk), ChunkPos.getPackedZ(chunk)) != null);
        copied -= needed.size();
        for (PlotShape.Road road : shape.unseen()) addMissing(PlotShape.area(citybuild.roadWidth, road).grow(1), needed);
        missing = needed;
        if (!needed.isEmpty()) {
            settled = 0;
            // Merged plots are only found on the way, so the ones that are still to come count from the beginning.
            int all = (copied + needed.size()) * Math.max(size, shape.size()) / shape.size();
            if (size > 0 || ticks >= ANSWER_TICKS) percent = Math.max(percent, Math.min(99, 100 * copied / all));
            showWay();
            return;
        }
        // Without this answer nobody notices when a part of the plot has not been found.
        if (size == 0 && ticks < ANSWER_TICKS) return;
        if (!shape.contains(start.getX(), start.getZ())) {
            end("no_edge", citybuild.name());
            return;
        }
        settled += LOOK_TICKS;
        if (settled <= SETTLE_TICKS || settled <= ANSWER_TICKS && PlotMaps.isWaiting(world)) {
            show(Text.translatable("opmatica.ui.capture.saving"));
            return;
        }
        save(shape);
    }

    private static void addChunks(PlotShape.Area area, Set<Long> chunks) {
        for (int x = area.minX() >> 4; x <= area.maxX() >> 4; x++) {
            for (int z = area.minZ() >> 4; z <= area.maxZ() >> 4; z++) chunks.add(ChunkPos.toLong(x, z));
        }
    }

    private void addMissing(PlotShape.Area area, Set<Long> missing) {
        Set<Long> chunks = new HashSet<>();
        addChunks(area, chunks);
        for (long chunk : chunks) if (see(ChunkPos.getPackedX(chunk), ChunkPos.getPackedZ(chunk)) == null) missing.add(chunk);
    }

    /** The chunk as it is now or as it was before the player has gone away, or null when they have not been there. */
    private Seen see(int x, int z) {
        long key = ChunkPos.toLong(x, z);
        WorldChunk loaded = world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
        Seen known = seen.get(key);
        if (loaded == null || known != null && known.chunk == loaded) return known;
        Seen now = new Seen(loaded, List.copyOf(loaded.getBlockEntities().values()));
        seen.put(key, now);
        return now;
    }

    /** Nobody knows yet how far the plot goes, so everything counts that the player comes along. */
    private void seeAround() {
        ChunkPos player = client.player.getChunkPos();
        int distance = client.options.getClampedViewDistance() + 1;
        // The plot cannot reach further than this, wherever the player flies to.
        int plots = size == 0 ? PlotShape.MAX_PLOTS : size, reach = (plots * (PlotPlan.PLOT + citybuild.roadWidth) >> 4) + 1;
        ChunkPos first = new ChunkPos(start);
        for (int x = Math.max(player.x - distance, first.x - reach); x <= Math.min(player.x + distance, first.x + reach); x++) {
            for (int z = Math.max(player.z - distance, first.z - reach); z <= Math.min(player.z + distance, first.z + reach); z++) see(x, z);
        }
    }

    /** Looks at a road once the player has seen all of it, otherwise null. */
    private RoadSides sides(PlotShape.Road road) {
        RoadSides known = roads.get(road);
        if (known != null) return known;
        PlotShape.Area area = PlotShape.area(citybuild.roadWidth, road);
        Set<Long> missing = new HashSet<>();
        addMissing(area.grow(1), missing);
        if (!missing.isEmpty()) return null;
        // At least one in every tick, however long it takes.
        if (lookedNow && System.nanoTime() > roadsUntil) roadsLeft = true;
        if (roadsLeft) return null;
        lookedNow = true;
        Map<Row, Integer> rows = new HashMap<>();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int along = 0; along < PlotPlan.PLOT; along++) {
            for (int distance = -1; distance < STAIRS_DISTANCE; distance++) {
                for (boolean far : new boolean[]{false, true}) {
                    int across = far ? citybuild.roadWidth - 1 - distance : distance;
                    int x = area.minX() + (road.east() ? across : along), z = area.minZ() + (road.east() ? along : across);
                    WorldChunk chunk = see(x >> 4, z >> 4).chunk;
                    for (int y = world.getBottomY(); y <= world.getTopYInclusive(); y++) {
                        if (chunk.getSection(chunk.getSectionIndex(y)).isEmpty()) {
                            y |= 15;
                            continue;
                        }
                        BlockState state = chunk.getBlockState(pos.set(x, y, z));
                        if (state.isAir() || distance > 1 && !(state.getBlock() instanceof StairsBlock)) continue;
                        rows.merge(new Row(distance, y, state.getBlock(), far), 1, Integer::sum);
                        if (distance == 0) rows.merge(new Row(0, y, null, far), 1, Integer::sum);
                    }
                }
            }
        }
        boolean stairs = false;
        Map<PlotShape.Edge, Integer> near = new HashMap<>(), behind = new HashMap<>();
        for (Map.Entry<Row, Integer> entry : rows.entrySet()) {
            Row row = entry.getKey();
            int count = entry.getValue();
            if (row.block == null) continue;
            if (row.block instanceof StairsBlock && !row.far && row.distance >= 0 && count >= STAIRS_IN_ROW
                    && rows.getOrDefault(new Row(row.distance, row.y, row.block, true), 0) >= STAIRS_IN_ROW) stairs = true;
            // An edge is a single line. Ground and walls go on beside it.
            if (row.distance != 0 || count < EDGE_REST || rows.getOrDefault(new Row(-1, row.y, row.block, row.far), 0) > EDGE_MISSING
                    || rows.getOrDefault(new Row(1, row.y, row.block, row.far), 0) > EDGE_MISSING) continue;
            boolean top = rows.getOrDefault(new Row(0, row.y + 1, null, row.far), 0) <= EDGE_MISSING;
            // A part of a line only says something when it is already known how the edge looks.
            (row.far ? behind : near).put(new PlotShape.Edge(row.block, row.y), top ? count : Math.min(count, PlotPlan.PLOT - EDGE_MISSING - 1));
        }
        RoadSides sides = new RoadSides(stairs, near, behind);
        roads.put(road, sides);
        // The edge lies at the same height everywhere.
        if (stairs && edgeY == null) near.forEach((edge, count) -> { if (isWhole(count) && behind.keySet().stream().anyMatch(other -> other.y() == edge.y())) edgeY = edge.y(); });
        return sides;
    }

    private static boolean isWhole(int count) { return count >= PlotPlan.PLOT - EDGE_MISSING; }

    /**
     * An edge and a row of stairs lie on both sides of every road, and both are gone where plots are merged. Players may
     * have built over one side of a road or even both, so a whole edge on one side is enough, or a rest of the own one.
     */
    @Override
    public Boolean isThere(PlotShape.Road road, PlotShape.Edge own) {
        RoadSides sides = sides(road);
        if (sides == null) return null;
        return sides.stairs || wholeEdge(sides.near) != null || wholeEdge(sides.behind) != null || own != null && (sides.near.containsKey(own) || sides.behind.containsKey(own));
    }

    @Override
    public PlotShape.Edge edge(PlotShape.Road road, boolean behind) {
        RoadSides sides = sides(road);
        // Without stairs it may also be a hedge that somebody has planted there.
        return sides == null || !sides.stairs ? null : wholeEdge(behind ? sides.behind : sides.near);
    }

    private PlotShape.Edge wholeEdge(Map<PlotShape.Edge, Integer> edges) {
        for (Map.Entry<PlotShape.Edge, Integer> entry : edges.entrySet()) {
            if (isWhole(entry.getValue()) && (edgeY == null || entry.getKey().y() == edgeY)) return entry.getKey();
        }
        return null;
    }

    /** Leads the player to the nearest part that is missing. */
    private void showWay() {
        Vec3d player = client.player.getEntityPos();
        double dx = 0, dz = 0, nearest = Double.MAX_VALUE;
        for (long chunk : missing) {
            double x = ChunkPos.getPackedX(chunk) * 16 + 8 - player.x, z = ChunkPos.getPackedZ(chunk) * 16 + 8 - player.z;
            if (x * x + z * z >= nearest) continue;
            nearest = x * x + z * z;
            dx = x;
            dz = z;
        }
        float turn = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(-dx, dz)) - client.player.getYaw());
        show(Text.translatable("opmatica.ui.capture.fly", percent, ARROWS[Math.floorMod(Math.round(turn / 45), ARROWS.length)], (int) Math.sqrt(nearest)));
    }

    private void drawMissing(GizmoDrawer drawer) {
        int bottom = world.getBottomY(), top = world.getTopYInclusive() + 1;
        for (long chunk : missing) {
            int x = ChunkPos.getPackedX(chunk), z = ChunkPos.getPackedZ(chunk);
            // Not between two of them, otherwise a big plot is a maze.
            if (!missing.contains(ChunkPos.toLong(x - 1, z))) drawSide(drawer, x, z, x, z + 1, bottom, top);
            if (!missing.contains(ChunkPos.toLong(x + 1, z))) drawSide(drawer, x + 1, z, x + 1, z + 1, bottom, top);
            if (!missing.contains(ChunkPos.toLong(x, z - 1))) drawSide(drawer, x, z, x + 1, z, bottom, top);
            if (!missing.contains(ChunkPos.toLong(x, z + 1))) drawSide(drawer, x, z + 1, x + 1, z + 1, bottom, top);
        }
    }

    private static void drawSide(GizmoDrawer drawer, int fromX, int fromZ, int toX, int toZ, int bottom, int top) {
        Vec3d from = new Vec3d(fromX * 16, bottom, fromZ * 16), to = new Vec3d(toX * 16, bottom, toZ * 16);
        drawer.addQuad(from, to, to.withAxis(Direction.Axis.Y, top), from.withAxis(Direction.Axis.Y, top), MISSING_FILL);
        drawer.addLine(from, from.withAxis(Direction.Axis.Y, top), MISSING_EDGE, MISSING_EDGE_WIDTH);
        drawer.addLine(to, to.withAxis(Direction.Axis.Y, top), MISSING_EDGE, MISSING_EDGE_WIDTH);
    }

    // ---- Making its world already ----------------------------------------------------------------------------

    /** Merged plots are only found on the way, so chunks may have to be made again. */
    private void prepare(PlotShape found, Set<Long> chunks) {
        if (early == null || shape != null && shape.covers(found)) return;
        PlotShape before = shape;
        List<ChunkPos> old = wanted;
        shape = found;
        plotChunks = chunks;
        Set<Long> all = new HashSet<>();
        addChunks(found.bounds().grow(citybuild.roadWidth + LIGHT), all);
        wanted = all.stream().map(ChunkPos::new).toList();
        if (before == null) return;
        OPMaticaClient.getExecutor().execute(() -> {
            List<ChunkPos> changed = old.stream().filter(pos -> isOther(pos, before, found)).toList();
            client.execute(() -> {
                if (active != this) return;
                for (ChunkPos pos : changed) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) early.reload(new ChunkPos(pos.x + x, pos.z + z));
            });
        });
    }

    private static boolean isOther(ChunkPos pos, PlotShape before, PlotShape now) {
        for (int x = pos.getStartX(); x <= pos.getEndX(); x++) {
            for (int z = pos.getStartZ(); z <= pos.getEndZ(); z++) if (before.touches(x, z) != now.touches(x, z)) return true;
        }
        return false;
    }

    /** The part of the plot in a chunk and beside it, or null when the player has not seen all of that yet. */
    private Supplier<SchematicSpace.Piece> piece(ChunkPos pos) {
        if (System.nanoTime() > readUntil) return null;
        List<WorldChunk> around = new ArrayList<>();
        for (int x = pos.x - 1; x <= pos.x + 1; x++) {
            for (int z = pos.z - 1; z <= pos.z + 1; z++) {
                if (!plotChunks.contains(ChunkPos.toLong(x, z))) continue;
                Seen chunk = see(x, z);
                if (chunk == null) return null;
                around.add(chunk.chunk);
            }
        }
        Map<BlockPos, NbtCompound> data = plotChunks.contains(pos.toLong()) ? read(see(pos.x, pos.z)) : Map.of();
        PlotShape shape = this.shape;
        int bottom = world.getBottomY();
        return data == null ? null : () -> piece(pos, around, shape, bottom, data);
    }

    /** Null as long as there is more to read. */
    private Map<BlockPos, NbtCompound> read(Seen chunk) {
        if (reading != chunk) {
            reading = chunk;
            unread = List.copyOf(isLoaded(chunk) ? chunk.chunk.getBlockEntities().values() : chunk.data).iterator();
            read = new HashMap<>();
        }
        while (unread.hasNext()) {
            if (System.nanoTime() > readUntil) return null;
            BlockEntity entity = unread.next();
            read.put(entity.getPos().toImmutable(), entity.createNbtWithIdentifyingData(world.getRegistryManager()));
        }
        reading = null;
        return read;
    }

    private boolean isLoaded(Seen chunk) {
        ChunkPos pos = chunk.chunk.getPos();
        return world.getChunkManager().getChunk(pos.x, pos.z, ChunkStatus.FULL, false) == chunk.chunk;
    }

    /** Blocks may change meanwhile. The finished schematic is compared with what has come out of this. */
    private static SchematicSpace.Piece piece(ChunkPos pos, List<WorldChunk> around, PlotShape shape, int bottom, Map<BlockPos, NbtCompound> data) {
        int sections = 1;
        for (WorldChunk chunk : around) sections = Math.max(sections, chunk.getHighestNonEmptySection() + 1);
        BlockPos corner = new BlockPos(pos.getStartX() - 16, bottom, pos.getStartZ() - 16);
        BlockGrid grid = new BlockGrid(48, sections * 16, 48);
        for (WorldChunk chunk : around) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int worldX = chunk.getPos().getStartX() + x, worldZ = chunk.getPos().getStartZ() + z;
                    if (!shape.touches(worldX, worldZ)) continue;
                    for (int i = 0; i < sections; i++) {
                        ChunkSection section = chunk.getSection(i);
                        if (section.isEmpty()) continue;
                        for (int y = 0; y < 16; y++) grid.set(worldX - corner.getX(), i * 16 + y, worldZ - corner.getZ(), section.getBlockState(x, y, z));
                    }
                }
            }
        }
        Map<BlockPos, NbtCompound> inside = new HashMap<>(data);
        inside.keySet().removeIf(place -> grid.get(place.getX() - corner.getX(), place.getY() - bottom, place.getZ() - corner.getZ()) == null);
        return new SchematicSpace.Piece(grid, corner, inside);
    }

    // ---- Making the schematic --------------------------------------------------------------------------------

    private void save(PlotShape shape) {
        step = Step.SAVE;
        show(Text.translatable("opmatica.ui.capture.saving"));
        if (size > 0 && shape.size() != size) client.player.sendMessage(Text.translatable("opmatica.ui.capture.smaller", size, shape.size()), false);
        PlotShape.Area area = shape.bounds().grow(citybuild.roadWidth);
        int bottom = world.getBottomY();
        Map<Long, ChunkSection[]> blocks = new HashMap<>();
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        Set<Long> needed = new HashSet<>();
        for (PlotShape.Area piece : shape.pieces()) addChunks(piece.grow(citybuild.roadWidth), needed);
        seen.keySet().retainAll(needed);
        seen.forEach((key, chunk) -> copying.add(() -> {
            ChunkSection[] sections = chunk.chunk.getSectionArray().clone();
            for (int i = 0; i < sections.length; i++) sections[i] = sections[i].isEmpty() ? null : sections[i].copy();
            blocks.put(key, sections);
            // Something may have been built since the player has seen it first.
            for (BlockEntity entity : isLoaded(chunk) ? chunk.chunk.getBlockEntities().values() : chunk.data) {
                if (!shape.touches(entity.getPos().getX(), entity.getPos().getZ())) continue;
                copying.addFirst(() -> data.put(entity.getPos().toImmutable(), entity.createNbtWithIdentifyingData(world.getRegistryManager())));
            }
        }));
        List<NbtCompound> entities = new ArrayList<>();
        PlotView.on(shape).forEach(entity -> copying.add(() -> PlotView.save(entity).ifPresent(entities::add)));
        corner = new BlockPos(area.minX(), bottom, area.minZ());
        String author = client.getSession().getUsername(), description = new PlotSpot(citybuild.name(), corner).description();
        PlotMaps.keep(PlotView.maps());
        copying.add(() -> {
            SchematicSpace.Snapshot made = early == null ? null : early.stop();
            OPMaticaClient.getExecutor().execute(() -> {
                SchematicDocument document;
                LongSet outdated = null;
                try {
                    document = copy(shape, area, bottom, blocks, data, entities, author, description);
                    if (made != null) outdated = SchematicSpace.compare(made, document, corner);
                } catch (RuntimeException | OutOfMemoryError e) {
                    LOGGER.error("The plot could not be copied", e);
                    document = null;
                }
                SchematicDocument result = document;
                LongSet changed = outdated;
                client.execute(() -> {
                    if (active == this && early != null && changed != null) early.setOutdated(changed);
                    write(result);
                });
            });
        });
    }

    private static SchematicDocument copy(PlotShape shape, PlotShape.Area area, int bottom, Map<Long, ChunkSection[]> blocks,
                                          Map<BlockPos, NbtCompound> data, List<NbtCompound> entities, String author, String description) {
        int width = area.maxX() - area.minX() + 1, length = area.maxZ() - area.minZ() + 1;
        boolean[] inside = new boolean[width * length];
        for (int z = 0; z < length; z++) for (int x = 0; x < width; x++) inside[z * width + x] = shape.touches(area.minX() + x, area.minZ() + z);
        // Empty space above everything is left out. The schematic grows when somebody builds there.
        int sections = 1;
        for (ChunkSection[] column : blocks.values()) for (int i = 0; i < column.length; i++) if (column[i] != null) sections = Math.max(sections, i + 1);
        BlockGrid grid = new BlockGrid(width, sections * 16, length);
        for (int z = 0; z < length; z++) {
            for (int x = 0; x < width; x++) {
                if (!inside[z * width + x]) continue;
                int worldX = area.minX() + x, worldZ = area.minZ() + z;
                ChunkSection[] column = blocks.get(ChunkPos.toLong(worldX >> 4, worldZ >> 4));
                for (int y = 0; y < grid.height; y++) {
                    ChunkSection section = column[y >> 4];
                    if (section == null) {
                        y |= 15;
                        continue;
                    }
                    BlockState state = section.getBlockState(worldX & 15, y & 15, worldZ & 15);
                    if (!state.isAir()) grid.set(x, y, z, state);
                }
            }
        }
        BlockPos corner = new BlockPos(area.minX(), bottom, area.minZ()), back = BlockPos.ORIGIN.subtract(corner);
        Map<BlockPos, NbtCompound> contents = new HashMap<>();
        data.forEach((pos, nbt) -> {
            BlockPos place = pos.subtract(corner);
            if (grid.get(place.getX(), place.getY(), place.getZ()) != null) contents.put(place, nbt);
        });
        List<NbtCompound> moved = new ArrayList<>();
        for (NbtCompound entity : entities) moved.add(EntityData.move(entity, back));
        return new SchematicDocument(grid, BlockPos.ORIGIN, contents, moved, author, description);
    }

    private void write(SchematicDocument document) {
        if (active != this) return;
        if (document == null) {
            end("failed");
            return;
        }
        SchematicLibrary library = SchematicLoader.library();
        String folder = library.plotFolder(), title = "Plot " + citybuild.name() + " " + info.plotX() + ";" + info.plotZ(), free = title;
        for (int i = 2; library.checkNewName(free, folder) == SchematicLibrary.Problem.EXISTS; i++) free = title + " " + i;
        library.save(document, free, folder, null, (file, problem) -> {
            if (file != null) {
                library.markUsed(file);
                ConfigManager.save();
            }
            if (active != this) return;
            if (file == null) {
                end("failed");
                return;
            }
            saved = file;
            copied = document;
            // The world of the schematic needs the memory now.
            seen.clear();
            step = Step.OPEN;
        });
    }

    /** Goes into the schematic as soon as nothing else is open, to the same place where the player is. */
    private void open() {
        if (client.currentScreen != null) return;
        if (workspace.info() == null) workspace.open(saved, copied);
        boolean own = workspace.info().path().equals(saved.path());
        if (own && workspace.state() == Workspace.State.LOADING) return;
        if (!own || !workspace.isReady()) {
            // The player has opened another schematic in the meantime.
            end("saved_only", saved.title());
            return;
        }
        BlockPos place = client.player.getBlockPos().subtract(corner);
        active = null;
        CreativeMode.start(workspace, place, early, () -> show(Text.translatable("opmatica.ui.capture.done", saved.title())));
    }
}
