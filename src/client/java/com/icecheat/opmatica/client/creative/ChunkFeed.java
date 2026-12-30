package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.packet.s2c.play.ChunkData;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkRenderDistanceCenterS2CPacket;
import net.minecraft.network.packet.s2c.play.UnloadChunkS2CPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Sends the schematic to Minecraft in chunks around the player, the same way as a server does. */
final class ChunkFeed {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static final int EMPTY_PER_TICK = 48, JOBS = 6;
    private static final long EMPTY_NANOS = 2_000_000;
    /** While the player is still on the server, the game there comes first. */
    private static final int EARLY_JOBS = 2;

    private final ClientWorld world;
    private final ClientPlayNetworkHandler network;
    private final Executor worker;
    /** These three are null as long as nobody is in this world. */
    private SchematicEditor editor;
    private Supplier<BlockPos> origin;
    private Consumer<ChunkPos> delivered;
    private final LongSet loaded = new LongOpenHashSet();
    /** Loaded chunks that Minecraft still shows as they were. */
    private final LongSet stale = new LongOpenHashSet();
    private final Map<Long, Job> jobs = new HashMap<>();
    /** What the signs and so on in the chunks from {@link #collect} contain. */
    private final Map<Long, Map<BlockPos, NbtCompound>> early = new HashMap<>();
    private List<ChunkPos> nearest = List.of();
    private int radius = -1;
    private ChunkPos center;

    /** A chunk that is being prepared on another thread. */
    private static final class Job {
        private CompletableFuture<ChunkDataS2CPacket> result;
        private Map<BlockPos, NbtCompound> data;
        /** A block has changed after the work began. */
        private boolean outdated;
    }

    ChunkFeed(ClientWorld world, ClientPlayNetworkHandler network, Executor worker) {
        this.world = world;
        this.network = network;
        this.worker = worker;
    }

    /**
     * From now on all chunks come from a schematic. Those from {@link #collect} stay.
     *
     * @param origin    where the first block of the grid lies in the world
     * @param delivered hears about every chunk that Minecraft has received
     * @param outdated  chunks that are different in the schematic
     */
    void begin(SchematicEditor editor, Supplier<BlockPos> origin, Consumer<ChunkPos> delivered, LongSet outdated) {
        this.editor = editor;
        this.origin = origin;
        this.delivered = delivered;
        stopCollecting();
        early.clear();
        stale.clear();
        outdated.forEach((long pos) -> reload(ChunkPos.getPackedX(pos), ChunkPos.getPackedZ(pos)));
    }

    boolean isLoaded(BlockPos pos) { return loaded.contains(ChunkPos.toLong(pos)); }
    LongSet loaded() { return loaded; }

    /** Call it once per tick. */
    void update(ChunkPos player) {
        int wanted = MinecraftClient.getInstance().options.getClampedViewDistance() + 1;
        if (!player.equals(center) || wanted != radius) moveTo(player, wanted);
        jobs.entrySet().removeIf(entry -> finish(new ChunkPos(entry.getKey()), entry.getValue()));
        if (nearest.size() != (2 * radius + 1) * (2 * radius + 1)) {
            nearest = new ArrayList<>();
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) nearest.add(new ChunkPos(x, z));
            }
            nearest.sort(Comparator.comparingInt(pos -> pos.x * pos.x + pos.z * pos.z));
        }
        int empty = EMPTY_PER_TICK;
        long begin = System.nanoTime();
        for (ChunkPos offset : nearest) {
            ChunkPos pos = new ChunkPos(center.x + offset.x, center.z + offset.z);
            if (loaded.contains(pos.toLong()) && !stale.contains(pos.toLong()) || jobs.containsKey(pos.toLong())) continue;
            if (isDark(pos)) {
                if (jobs.size() >= JOBS) return;
                jobs.put(pos.toLong(), start(pos));
            } else {
                if (--empty < 0 || System.nanoTime() - begin > EMPTY_NANOS) continue;
                deliver(pos, prepare(pos, null, null));
            }
        }
    }

    private void moveTo(ChunkPos player, int wanted) {
        center = player;
        radius = wanted;
        network.onChunkRenderDistanceCenter(new ChunkRenderDistanceCenterS2CPacket(player.x, player.z));
        for (LongIterator all = loaded.iterator(); all.hasNext(); ) {
            ChunkPos pos = new ChunkPos(all.nextLong());
            if (isNear(pos)) continue;
            all.remove();
            stale.remove(pos.toLong());
            early.remove(pos.toLong());
            network.onUnloadChunk(new UnloadChunkS2CPacket(pos));
        }
    }

    private boolean isNear(ChunkPos pos) { return Math.abs(pos.x - center.x) <= radius && Math.abs(pos.z - center.z) <= radius; }

    /** True when the schematic has blocks in this chunk or can shade it. */
    private boolean isDark(ChunkPos pos) {
        BlockPos start = origin.get();
        BlockGrid grid = editor.grid();
        int reach = ChunkLight.REACH;
        return pos.getEndX() >= start.getX() - reach && pos.getStartX() < start.getX() + grid.width + reach
                && pos.getEndZ() >= start.getZ() - reach && pos.getStartZ() < start.getZ() + grid.length + reach;
    }

    /** A block has changed. Chunks that are being prepared would not know about it. */
    void changed(BlockPos pos) {
        int x = ChunkSectionPos.getSectionCoord(pos.getX()), z = ChunkSectionPos.getSectionCoord(pos.getZ());
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Job job = jobs.get(ChunkPos.toLong(x + dx, z + dz));
                if (job != null) job.outdated = true;
            }
        }
    }

    /** Sends a whole chunk again. After many changes that is quicker than sending every block. */
    void reload(int x, int z) {
        long pos = ChunkPos.toLong(x, z);
        if (loaded.contains(pos)) stale.add(pos);
        Job job = jobs.get(pos);
        if (job != null) job.outdated = true;
    }

    // ---- Before there is a schematic -------------------------------------------------------------------------

    /** What a chunk and everything that can shade it consists of. */
    record Content(Part part, Map<BlockPos, NbtCompound> data) {}

    /**
     * Prepares some of the given chunks, the nearest ones first. Call it once per tick.
     *
     * @param contents gives null for a chunk that is not known yet. The rest of the work happens on another thread.
     */
    void collect(ChunkPos player, int distance, Collection<ChunkPos> wanted, Function<ChunkPos, Supplier<Content>> contents) {
        if (!player.equals(center) || distance != radius) moveTo(player, distance);
        jobs.entrySet().removeIf(entry -> finish(new ChunkPos(entry.getKey()), entry.getValue()));
        if (jobs.size() >= EARLY_JOBS) return;
        List<ChunkPos> open = new ArrayList<>();
        for (ChunkPos pos : wanted) {
            if (isNear(pos) && !jobs.containsKey(pos.toLong()) && (!loaded.contains(pos.toLong()) || stale.contains(pos.toLong()))) open.add(pos);
        }
        open.sort(Comparator.comparingInt(player::getSquaredDistance));
        for (ChunkPos pos : open) {
            Supplier<Content> content = contents.apply(pos);
            if (content == null) continue;
            Job job = new Job();
            job.result = CompletableFuture.supplyAsync(() -> {
                Content now = content.get();
                job.data = now.data();
                return prepare(pos, now.part(), now.data());
            }, worker);
            jobs.put(pos.toLong(), job);
            if (jobs.size() >= EARLY_JOBS) return;
        }
    }

    void stopCollecting() { jobs.clear(); }

    /** What is in the chunks at the moment, so that another thread can compare it. */
    Map<WorldChunk, Map<BlockPos, NbtCompound>> collected() {
        Map<WorldChunk, Map<BlockPos, NbtCompound>> result = new HashMap<>();
        loaded.forEach((long pos) -> {
            WorldChunk chunk = world.getChunkManager().getChunk(ChunkPos.getPackedX(pos), ChunkPos.getPackedZ(pos), ChunkStatus.FULL, false);
            if (chunk != null) result.put(chunk, early.getOrDefault(pos, Map.of()));
        });
        return result;
    }

    private Job start(ChunkPos pos) {
        SchematicDocument document = editor.document();
        BlockPos start = origin.get();
        // Everything that may change while the worker reads it is copied first. The blocks themselves are checked afterwards.
        List<BlockState> palette = List.copyOf(document.grid().palette().subList(1, document.grid().palette().size()));
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        document.blockEntities().forEach((inside, nbt) -> {
            // Most of them lie somewhere else.
            if (inside.getX() + start.getX() >> 4 == pos.x && inside.getZ() + start.getZ() >> 4 == pos.z) data.put(inside.add(start), nbt);
        });
        Job job = new Job();
        job.result = CompletableFuture.supplyAsync(() -> prepare(pos, new Part(document.grid(), palette, start), data), worker);
        return job;
    }

    private boolean finish(ChunkPos pos, Job job) {
        if (!job.result.isDone()) return false;
        if (job.outdated || !isNear(pos)) return true;
        ChunkDataS2CPacket packet;
        try {
            packet = job.result.join();
        } catch (CompletionException e) {
            // Without its blocks the chunk can at least be flown through, and the game goes on.
            LOGGER.warn("Chunk {} of the schematic could not be prepared", pos, e.getCause());
            packet = prepare(pos, null, null);
        }
        deliver(pos, packet);
        if (editor == null && job.data != null) early.put(pos.toLong(), job.data);
        return true;
    }

    private void deliver(ChunkPos pos, ChunkDataS2CPacket packet) {
        loaded.add(pos.toLong());
        stale.remove(pos.toLong());
        network.onChunkData(packet);
        if (delivered != null) delivered.accept(pos);
    }

    // ---- Chunks ----------------------------------------------------------------------------------------------

    record Part(BlockGrid grid, List<BlockState> palette, BlockPos origin) {
        BlockState block(int x, int y, int z) {
            int gx = x - origin.getX(), gy = y - origin.getY(), gz = z - origin.getZ();
            if (!grid.contains(gx, gy, gz)) return null;
            int index = grid.index(gx, gy, gz);
            return index == 0 || index > palette.size() ? null : palette.get(index - 1);
        }
    }

    /** @param part the schematic, or null for a chunk without any blocks */
    private ChunkDataS2CPacket prepare(ChunkPos pos, Part part, Map<BlockPos, NbtCompound> data) {
        WorldChunk chunk = new WorldChunk(world, pos);
        if (part != null) fill(chunk, part, data);
        RegistryByteBuf buffer = new RegistryByteBuf(Unpooled.buffer(), world.getRegistryManager());
        try {
            buffer.writeInt(pos.x);
            buffer.writeInt(pos.z);
            new ChunkData(chunk).write(buffer);
            int bottom = world.getLightingProvider().getBottomY(), top = world.getLightingProvider().getTopY() - 1;
            if (part == null) {
                ChunkLight.writeNone(buffer);
            } else {
                BlockPos origin = part.origin();
                new ChunkLight(part.grid(), part.palette(), pos.getStartX() - origin.getX(), pos.getStartZ() - origin.getZ(),
                        origin.getY(), bottom, top).write(buffer, bottom);
            }
            return ChunkDataS2CPacket.CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    private void fill(WorldChunk chunk, Part part, Map<BlockPos, NbtCompound> data) {
        BlockPos origin = part.origin();
        ChunkPos pos = chunk.getPos();
        int x0 = Math.max(pos.getStartX(), origin.getX()), x1 = Math.min(pos.getEndX(), origin.getX() + part.grid().width - 1);
        int z0 = Math.max(pos.getStartZ(), origin.getZ()), z1 = Math.min(pos.getEndZ(), origin.getZ() + part.grid().length - 1);
        int y0 = Math.max(world.getBottomY(), origin.getY()), y1 = Math.min(world.getTopYInclusive(), origin.getY() + part.grid().height - 1);
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    BlockState state = part.block(x, y, z);
                    if (state == null) continue;
                    chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x & 15, y & 15, z & 15, state, false);
                    if (!state.hasBlockEntity()) continue;
                    BlockPos place = new BlockPos(x, y, z);
                    BlockEntity entity = blockEntity(place, state, data.get(place));
                    if (entity != null) chunk.setBlockEntity(entity);
                }
            }
        }
        Heightmap.populateHeightmaps(chunk, EnumSet.allOf(Heightmap.Type.class));
    }

    /** The content of a chest, the text of a sign and so on. */
    private BlockEntity blockEntity(BlockPos pos, BlockState state, NbtCompound data) {
        try {
            BlockEntity entity = data == null ? null : BlockEntity.createFromNbt(pos, state, data, world.getRegistryManager());
            return entity != null || !(state.getBlock() instanceof BlockEntityProvider provider) ? entity : provider.createBlockEntity(pos, state);
        } catch (RuntimeException e) {
            // Data of another version or another mod. The block itself is still shown.
            return null;
        }
    }

    static BlockState orAir(BlockState state) { return state == null ? Blocks.AIR.getDefaultState() : state; }
}
