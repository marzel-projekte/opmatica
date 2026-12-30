package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.net.FabricSession;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.packet.Packet;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.dimension.DimensionTypes;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The world for a schematic. It can begin before the schematic is there: while the player still flies over a plot, the
 * chunks that they have seen are already put into it. Whoever makes one has to close it. Main thread only.
 */
public final class SchematicSpace {
    static final int NORMAL_HEIGHT = 64;
    private static final int MAX_DISTANCE = 32;
    private static final long NOON = 6000;

    /** The one in which nobody is yet. */
    private static SchematicSpace early;

    final ClientWorld world;
    final SchematicNetwork network;
    final ChunkFeed chunks;
    private Consumer<Packet<?>> receiver = packet -> {};
    private LongSet outdated = new LongOpenHashSet();

    /**
     * A part of the server's world.
     *
     * @param origin where the first block of the grid lies in the world
     * @param data   contents of chests, signs and so on by their position in the world
     */
    public record Piece(BlockGrid grid, BlockPos origin, Map<BlockPos, NbtCompound> data) {}

    /** The chunks as they are at one moment. */
    public record Snapshot(Map<WorldChunk, Map<BlockPos, NbtCompound>> chunks) {}

    SchematicSpace(ClientPlayNetworkHandler server, DynamicRegistryManager.Immutable registries) {
        MinecraftClient client = MinecraftClient.getInstance();
        network = new SchematicNetwork(client, server, registries, packet -> receiver.accept(packet));
        RegistryEntry<DimensionType> dimension = registries.getOrThrow(RegistryKeys.DIMENSION_TYPE).getOptional(DimensionTypes.OVERWORLD)
                .<RegistryEntry<DimensionType>>map(entry -> entry).orElseGet(client.world::getDimensionEntry);
        // A flat world has no dark sky below the horizon.
        world = new ClientWorld(network, new ClientWorld.Properties(Difficulty.PEACEFUL, false, true), World.OVERWORLD, dimension,
                MAX_DISTANCE, MAX_DISTANCE, client.worldRenderer, false, 0, NORMAL_HEIGHT);
        world.setTime(NOON, NOON, false);
        network.setWorld(world);
        chunks = new ChunkFeed(world, network, OPMaticaClient.getExecutor());
    }

    /** Begins with a world for a schematic that does not exist yet, or returns null when it would not help. */
    public static SchematicSpace early() {
        // A living world makes its chunks itself.
        if (CreativeMode.needsLiving()) return null;
        ClientPlayNetworkHandler server = MinecraftClient.getInstance().player.networkHandler;
        return early = new SchematicSpace(server, server.getRegistryManager());
    }

    static boolean isEarly(ClientWorld world) { return early != null && early.world == world; }

    /**
     * Puts some of the wanted chunks into the world. Call it once per tick.
     *
     * @param pieces what lies in a chunk and up to 15 blocks around it, or null when it is not known yet. The result is asked on another thread.
     */
    public void collect(ChunkPos player, Collection<ChunkPos> wanted, Function<ChunkPos, Supplier<Piece>> pieces) {
        chunks.collect(player, MAX_DISTANCE, wanted, pos -> {
            Supplier<Piece> piece = pieces.apply(pos);
            return piece == null ? null : () -> {
                Piece now = piece.get();
                return new ChunkFeed.Content(new ChunkFeed.Part(now.grid(), now.grid().palette().subList(1, now.grid().palette().size()), now.origin()), now.data());
            };
        });
        world.runQueuedChunkUpdates();
        world.getChunkManager().getLightingProvider().doLightUpdates();
    }

    /** A chunk is not right any more. */
    public void reload(ChunkPos pos) { chunks.reload(pos.x, pos.z); }

    /** Collects nothing more. The snapshot may be read on another thread until a schematic is entered with this. */
    public Snapshot stop() {
        chunks.stopCollecting();
        return new Snapshot(chunks.collected());
    }

    /**
     * Finds the chunks that are different in the finished schematic. Any thread.
     *
     * @param corner where the first block of the schematic lies in the world
     */
    public static LongSet compare(Snapshot there, SchematicDocument document, BlockPos corner) {
        Map<Long, Map<BlockPos, NbtCompound>> data = new HashMap<>();
        document.blockEntities().forEach((pos, nbt) -> {
            BlockPos place = pos.add(corner);
            data.computeIfAbsent(ChunkPos.toLong(place), key -> new HashMap<>()).put(place, nbt);
        });
        LongSet different = new LongOpenHashSet();
        there.chunks().forEach((chunk, contents) -> {
            ChunkPos pos = chunk.getPos();
            if (!isSame(chunk, document.grid(), corner)) {
                // Light goes from one chunk to the next.
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) different.add(ChunkPos.toLong(pos.x + x, pos.z + z));
            } else if (!contents.equals(data.getOrDefault(pos.toLong(), Map.of()))) different.add(pos.toLong());
        });
        return different;
    }

    private static boolean isSame(WorldChunk chunk, BlockGrid grid, BlockPos corner) {
        int x0 = chunk.getPos().getStartX() - corner.getX(), z0 = chunk.getPos().getStartZ() - corner.getZ();
        for (int i = 0; i < chunk.getSectionArray().length; i++) {
            ChunkSection section = chunk.getSection(i);
            int y0 = chunk.getBottomY() + i * 16 - corner.getY();
            boolean empty = section.isEmpty();
            if (empty && y0 >= grid.height) continue;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState wanted = grid.get(x0 + x, y0 + y, z0 + z);
                        if (empty ? wanted != null : section.getBlockState(x, y, z) != ChunkFeed.orAir(wanted)) return false;
                    }
                }
            }
        }
        return true;
    }

    /** What {@link #compare} has found. */
    public void setOutdated(LongSet chunks) { outdated = chunks; }
    LongSet outdated() { return outdated; }
    void setReceiver(Consumer<Packet<?>> receiver) { this.receiver = receiver; }

    /** The player comes in, so it is not an early one any more. */
    void taken() { if (early == this) early = null; }

    public void close() {
        taken();
        chunks.stopCollecting();
        FabricSession.end(network);
    }
}
