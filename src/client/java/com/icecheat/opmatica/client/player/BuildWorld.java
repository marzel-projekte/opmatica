package com.icecheat.opmatica.client.player;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.type.MapIdComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.dragon.EnderDragonPart;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.item.FuelRegistry;
import net.minecraft.item.map.MapState;
import net.minecraft.particle.BlockParticleEffect;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.recipe.BrewingRecipeRegistry;
import net.minecraft.recipe.RecipeManager;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.resource.featuretoggle.FeatureFlags;
import net.minecraft.resource.featuretoggle.FeatureSet;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypeFilter;
import net.minecraft.util.collection.Pool;
import net.minecraft.util.function.LazyIterationConsumer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.Difficulty;
import net.minecraft.world.World;
import net.minecraft.world.WorldProperties.SpawnPoint;
import net.minecraft.world.attribute.WorldEnvironmentAttributeAccess;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.border.WorldBorder;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkManager;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.entity.EntityLookup;
import net.minecraft.world.event.GameEvent;
import net.minecraft.world.explosion.ExplosionBehavior;
import net.minecraft.world.tick.EmptyTickSchedulers;
import net.minecraft.world.tick.QueryableTickScheduler;
import net.minecraft.world.tick.TickManager;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Shows a schematic to Minecraft's own block rules as if it were a world, so that stairs, fences, doors and all
 * other blocks behave as usual when they are placed. Has no chunks, no entities and no connection to a server.
 * Changes are only collected and have to be taken with {@link #takeChanges}.
 */
final class BuildWorld extends World {
    private static final RegistryKey<World> KEY = RegistryKey.of(RegistryKeys.WORLD, Identifier.of("opmatica", "schematic"));
    private final Supplier<BlockGrid> grid;
    private final Supplier<Box> visitor;
    private final IntSupplier bottom;
    private final int height;
    private ChangedBlocks changes = new ChangedBlocks();
    private final TickManager ticks = new TickManager();
    private final Scoreboard scoreboard = new Scoreboard();
    private final WorldBorder border = new WorldBorder();
    private final EntityLookup<Entity> noEntities = new NoEntities();
    private SpawnPoint spawn = SpawnPoint.DEFAULT;
    /** True while blocks react to a change next to them. */
    private boolean adjusting;

    /**
     * @param visitor the space that has to stay free of new blocks
     * @param bottom  the lowest layer that may be used. It is below zero when the schematic can still grow downwards.
     */
    BuildWorld(DynamicRegistryManager registries, RegistryEntry<DimensionType> dimension, Supplier<BlockGrid> grid,
               Supplier<Box> visitor, IntSupplier bottom) {
        // Not a client world, because some blocks only place their second half on the server.
        super(new ClientWorld.Properties(Difficulty.PEACEFUL, false, true), KEY, registries, dimension, false, false, 0, MAX_UPDATE_DEPTH);
        this.grid = grid;
        this.visitor = visitor;
        this.bottom = bottom;
        height = dimension.value().height();
    }

    /** The collected changes. The next ones are collected from the beginning. */
    Long2ObjectMap<BlockState> takeChanges() {
        Long2ObjectMap<BlockState> taken = changes.toMap();
        changes = new ChangedBlocks();
        return taken;
    }

    int changeCount() { return changes.size(); }

    // ---- Blocks ----------------------------------------------------------------------------------------------

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState changed = changes.get(pos);
        if (changed != null) return changed;
        BlockState state = grid.get().get(pos.getX(), pos.getY(), pos.getZ());
        return state == null ? Blocks.AIR.getDefaultState() : state;
    }

    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

    @Override
    public boolean setBlockState(BlockPos pos, BlockState state, int flags, int depth) {
        BlockState old = getBlockState(pos);
        if (isOutOfHeightLimit(pos) || old == state) return false;
        BlockPos place = pos.toImmutable();
        changes.put(place, state);
        if ((flags & Block.FORCE_STATE) == 0 && depth > 0) adjustNeighbors(place, old, state, flags, depth);
        return true;
    }

    /** The same calls as in a real world, so neighbours adjust their shape. See {@link #breakBlock} for the difference. */
    void adjustNeighbors(BlockPos pos, BlockState old, BlockState state, int flags, int depth) {
        if (isPlain(old) && isPlain(state) && hasPlainNeighbors(pos)) return;
        int forNeighbors = flags & ~(Block.NOTIFY_NEIGHBORS | Block.SKIP_DROPS);
        boolean outer = adjusting;
        adjusting = true;
        try {
            old.prepare(this, pos, forNeighbors, depth - 1);
            state.updateNeighbors(this, pos, forNeighbors, depth - 1);
            state.prepare(this, pos, forNeighbors, depth - 1);
        } finally {
            adjusting = outer;
        }
    }

    /** True for blocks like stone that never care about their neighbours. Most of a schematic consists of them. */
    private static boolean isPlain(BlockState state) { return state.isAir() || state.getBlock().getClass() == Block.class; }

    private boolean hasPlainNeighbors(BlockPos pos) {
        BlockPos.Mutable neighbor = new BlockPos.Mutable();
        for (Direction side : Direction.values()) {
            if (!isPlain(getBlockState(neighbor.set(pos, side)))) return false;
        }
        return true;
    }

    /**
     * Blocks do not fall off when they lose their hold. A map made of carpets often has no floor, and one missing carpet
     * would take all others with it. Only the second half of a door, a bed and so on goes together with the first one.
     */
    @Override
    public boolean breakBlock(BlockPos pos, boolean drop, Entity breaker, int depth) {
        if (adjusting && !Halves.hasLostOther(this, pos, getBlockState(pos))) return false;
        return !getBlockState(pos).isAir() && setBlockState(pos, getFluidState(pos).getBlockState(), Block.NOTIFY_ALL, depth);
    }

    @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }

    @Override
    public boolean doesNotIntersectEntities(Entity except, VoxelShape shape) {
        Box space = visitor.get().contract(1e-5);
        return shape.getBoundingBoxes().stream().noneMatch(space::intersects);
    }

    @Override public int getBottomY() { return bottom.getAsInt(); }
    @Override public int getHeight() { return height; }
    @Override public WorldBorder getWorldBorder() { return border; }
    @Override public FeatureSet getEnabledFeatures() { return FeatureFlags.FEATURE_MANAGER.getFeatureSet(); }

    // ---- Everything a schematic does not have ----------------------------------------------------------------

    @Override public QueryableTickScheduler<Block> getBlockTickScheduler() { return EmptyTickSchedulers.getClientTickScheduler(); }
    @Override public QueryableTickScheduler<Fluid> getFluidTickScheduler() { return EmptyTickSchedulers.getClientTickScheduler(); }
    @Override public TickManager getTickManager() { return ticks; }
    @Override public Scoreboard getScoreboard() { return scoreboard; }
    @Override public List<? extends PlayerEntity> getPlayers() { return List.of(); }
    @Override public Entity getEntityById(int id) { return null; }
    @Override public Collection<EnderDragonPart> getEnderDragonParts() { return List.of(); }
    @Override protected EntityLookup<Entity> getEntityLookup() { return noEntities; }
    @Override public MapState getMapState(MapIdComponent id) { return null; }
    @Override public SpawnPoint getSpawnPoint() { return spawn; }
    @Override public void setSpawnPoint(SpawnPoint spawn) { this.spawn = spawn; }
    @Override public BrewingRecipeRegistry getBrewingRecipeRegistry() { return BrewingRecipeRegistry.EMPTY; }
    @Override public int getSeaLevel() { return 0; }
    @Override public float getBrightness(Direction side, boolean shaded) { return 1; }
    @Override public String asString() { return "OPMatica schematic"; }
    @Override public void updateListeners(BlockPos pos, BlockState old, BlockState state, int flags) {}
    @Override public void setBlockBreakingInfo(int entity, BlockPos pos, int progress) {}
    @Override public void syncWorldEvent(Entity source, int event, BlockPos pos, int data) {}
    @Override public void syncGlobalEvent(int event, BlockPos pos, int data) {}
    @Override public void emitGameEvent(RegistryEntry<GameEvent> event, Vec3d pos, GameEvent.Emitter emitter) {}

    @Override
    public void playSound(Entity source, double x, double y, double z, RegistryEntry<SoundEvent> sound, SoundCategory category,
                          float volume, float pitch, long seed) {}

    @Override
    public void playSoundFromEntity(Entity source, Entity entity, RegistryEntry<SoundEvent> sound, SoundCategory category,
                                    float volume, float pitch, long seed) {}

    @Override
    public void createExplosion(Entity entity, DamageSource source, ExplosionBehavior behavior, double x, double y, double z,
                                float power, boolean fire, ExplosionSourceType type, ParticleEffect small, ParticleEffect large,
                                Pool<BlockParticleEffect> blocks, RegistryEntry<SoundEvent> sound) {}

    // A block that asks for one of these cannot be placed by its own rules. The caller handles that.
    @Override public RecipeManager getRecipeManager() { throw missing(); }
    @Override public FuelRegistry getFuelRegistry() { throw missing(); }
    @Override public WorldEnvironmentAttributeAccess getEnvironmentAttributes() { throw missing(); }
    @Override public ChunkManager getChunkManager() { throw missing(); }
    @Override public Chunk getChunk(int x, int z, ChunkStatus status, boolean create) { throw missing(); }
    @Override public RegistryEntry<Biome> getGeneratorStoredBiome(int x, int y, int z) { throw missing(); }

    private static UnsupportedOperationException missing() {
        return new UnsupportedOperationException("A schematic is not a complete world");
    }

    private static final class NoEntities implements EntityLookup<Entity> {
        @Override public Entity get(int id) { return null; }
        @Override public Entity get(UUID id) { return null; }
        @Override public Iterable<Entity> iterate() { return List.of(); }
        @Override public <U extends Entity> void forEach(TypeFilter<Entity, U> filter, LazyIterationConsumer<U> action) {}
        @Override public void forEachIntersects(Box box, Consumer<Entity> action) {}
        @Override public <U extends Entity> void forEachIntersects(TypeFilter<Entity, U> filter, Box box, LazyIterationConsumer<U> action) {}
    }
}
