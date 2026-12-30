package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.mojang.serialization.MapCodec;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.fluid.FluidState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.structure.StructureSet;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.biome.source.FixedBiomeSource;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.Blender;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.VerticalBlockSample;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.tick.OrderedTick;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/** Makes the chunks of a world out of a schematic. Everything around it stays empty. */
final class LivingGenerator extends ChunkGenerator {
    /**
     * What the threads that make chunks may read. Blocks can still change in the meantime, which does no harm: every
     * change is also made in the world, and that waits until the chunk is there.
     */
    private record Source(BlockGrid grid, List<BlockState> palette, BlockPos origin, Long2ObjectMap<Map<BlockPos, NbtCompound>> data) {}

    private volatile Source source;

    LivingGenerator(RegistryEntry<Biome> biome) { super(new FixedBiomeSource(biome)); }

    /** Main thread only. */
    void update(SchematicDocument document, BlockPos origin, boolean newData) {
        Source old = source;
        BlockGrid grid = document.grid();
        boolean same = old != null && old.grid() == grid && old.origin().equals(origin);
        if (same && !newData && old.palette().size() == grid.palette().size() - 1) return;
        Long2ObjectMap<Map<BlockPos, NbtCompound>> data;
        if (same && !newData) {
            data = old.data();
        } else {
            data = new Long2ObjectOpenHashMap<>();
            document.blockEntities().forEach((inside, nbt) -> {
                BlockPos pos = inside.add(origin);
                data.computeIfAbsent(ChunkPos.toLong(pos), key -> new HashMap<>()).put(pos, nbt);
            });
        }
        source = new Source(grid, List.copyOf(grid.palette().subList(1, grid.palette().size())), origin, data);
    }

    @Override
    public CompletableFuture<Chunk> populateNoise(Blender blender, NoiseConfig noise, StructureAccessor structures, Chunk chunk) {
        Source from = source;
        BlockPos origin = from.origin();
        BlockGrid grid = from.grid();
        ChunkPos pos = chunk.getPos();
        int x0 = Math.max(pos.getStartX(), origin.getX()), x1 = Math.min(pos.getEndX(), origin.getX() + grid.width - 1);
        int z0 = Math.max(pos.getStartZ(), origin.getZ()), z1 = Math.min(pos.getEndZ(), origin.getZ() + grid.length - 1);
        if (x0 > x1 || z0 > z1) return CompletableFuture.completedFuture(chunk);
        int y0 = Math.max(chunk.getBottomY(), origin.getY()), y1 = Math.min(chunk.getTopYInclusive(), origin.getY() + grid.height - 1);
        boolean flows = WorldRules.water() != WorldRules.Water.STILL;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    int index = grid.index(x - origin.getX(), y - origin.getY(), z - origin.getZ());
                    if (index == 0 || index > from.palette().size()) continue;
                    BlockState state = from.palette().get(index - 1);
                    chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x & 15, y & 15, z & 15, state, false);
                    FluidState fluid = state.getFluidState();
                    // Water begins to flow as soon as somebody comes near it.
                    if (!fluid.isEmpty() && flows && canLeave(grid, x - origin.getX(), y - origin.getY(), z - origin.getZ())) {
                        chunk.getFluidTickScheduler().scheduleTick(OrderedTick.create(fluid.getFluid(), new BlockPos(x, y, z)));
                    }
                }
            }
        }
        Heightmap.populateHeightmaps(chunk, EnumSet.allOf(Heightmap.Type.class));
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    BlockState state = chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15);
                    if (!state.hasBlockEntity()) continue;
                    BlockPos place = new BlockPos(x, y, z);
                    NbtCompound saved = from.data().getOrDefault(pos.toLong(), Map.of()).get(place);
                    NbtCompound nbt = saved == null ? new NbtCompound() : saved.copy();
                    // Minecraft makes a new one for this word.
                    if (!nbt.contains("id")) nbt.putString("id", "DUMMY");
                    nbt.putInt("x", x);
                    nbt.putInt("y", y);
                    nbt.putInt("z", z);
                    chunk.addPendingBlockEntityNbt(nbt);
                }
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    static boolean canLeave(BlockGrid grid, int x, int y, int z) {
        return grid.get(x, y - 1, z) == null || grid.get(x - 1, y, z) == null || grid.get(x + 1, y, z) == null
                || grid.get(x, y, z - 1) == null || grid.get(x, y, z + 1) == null;
    }

    @Override
    public StructurePlacementCalculator createStructurePlacementCalculator(RegistryWrapper<StructureSet> structures, NoiseConfig noise, long seed) {
        return StructurePlacementCalculator.create(noise, seed, getBiomeSource(), Stream.empty());
    }

    // Never written to a level file.
    @Override protected MapCodec<? extends ChunkGenerator> getCodec() { throw new UnsupportedOperationException("A schematic is not saved as a world"); }
    @Override public void carve(ChunkRegion region, long seed, NoiseConfig noise, BiomeAccess biomes, StructureAccessor structures, Chunk chunk) {}
    @Override public void buildSurface(ChunkRegion region, StructureAccessor structures, NoiseConfig noise, Chunk chunk) {}
    @Override public void generateFeatures(StructureWorldAccess world, Chunk chunk, StructureAccessor structures) {}
    @Override public void populateEntities(ChunkRegion region) {}
    @Override public int getWorldHeight() { return 384; }
    @Override public int getMinimumY() { return -64; }
    @Override public int getSeaLevel() { return -64; }
    @Override public int getHeight(int x, int z, Heightmap.Type type, HeightLimitView world, NoiseConfig noise) { return world.getBottomY(); }
    @Override public VerticalBlockSample getColumnSample(int x, int z, HeightLimitView world, NoiseConfig noise) { return new VerticalBlockSample(world.getBottomY(), new BlockState[0]); }
    @Override public void appendDebugHudText(List<String> text, NoiseConfig noise, BlockPos pos) {}
}
