package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.living.WorldRules.Switch;
import com.icecheat.opmatica.client.living.WorldRules.Water;
import com.icecheat.opmatica.client.player.Halves;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import com.icecheat.opmatica.mixin.client.ServerEntityManagerAccessor;
import com.icecheat.opmatica.mixin.client.ServerWorldAccessor;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Falling;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.RedstoneWireBlock;
import net.minecraft.block.SpongeBlock;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.level.ServerWorldProperties;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.tick.TickPriority;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * A real world for the blocks of a schematic, in which Minecraft's own rules work. What the player has switched off does
 * not happen. Remembers which blocks have changed.
 */
public final class LivingWorld extends ServerWorld {
    private LongSet changed = new LongOpenHashSet(), changedData = new LongOpenHashSet();
    /** True while the schematic changes the world and not the other way round. */
    private boolean following;
    /** Mobs that are part of the schematic. */
    private final Set<MobEntity> own = new HashSet<>();

    LivingWorld(MinecraftServer server, Executor worker, LevelStorage.Session files, ServerWorldProperties properties, DimensionOptions dimension) {
        super(server, worker, files, properties, World.OVERWORLD, dimension, false, 0, List.of(), true, null);
        savingDisabled = true;
    }

    /** Nothing is saved. Minecraft would write everything and wait for the disk, but this only closes the files. Not for the main thread. */
    @Override
    public void close() throws IOException {
        getChunkManager().chunkLoadingManager.close();
        ((ServerEntityManagerAccessor) ((ServerWorldAccessor) (ServerWorld) this).opmatica$getEntityManager()).opmatica$getDataAccess().close();
    }

    LongSet takeChanged() {
        LongSet taken = changed;
        changed = new LongOpenHashSet();
        return taken;
    }

    LongSet takeChangedData() {
        LongSet taken = changedData;
        changedData = new LongOpenHashSet();
        return taken;
    }

    /** Whether the chunk in which somebody is has been loaded, and all around it. They also touch those while they move. */
    boolean hasChunk(Entity entity) {
        ChunkPos pos = entity.getChunkPos();
        for (int i = 0; i < 9; i++) if (getChunkManager().getWorldChunk(pos.x + i % 3 - 1, pos.z + i / 3 - 1) == null) return false;
        return true;
    }

    boolean hasChanged() { return !changed.isEmpty(); }

    /** Does something that the schematic already knows. */
    void follow(Runnable action) {
        boolean outer = following;
        following = true;
        try {
            action.run();
        } finally {
            following = outer;
        }
    }

    @Override
    public boolean setBlockState(BlockPos pos, BlockState state, int flags, int depth) {
        if (!super.setBlockState(pos, state, flags, depth)) return false;
        if (!following) changed.add(pos.asLong());
        return true;
    }

    /** The content of a chest, the text of a sign and so on is new. */
    @Override
    public void markDirty(BlockPos pos) {
        super.markDirty(pos);
        if (!following) changedData.add(pos.asLong());
    }

    // ---- What the player can switch off ----------------------------------------------------------------------

    /** Whether water and lava may fill a place with this block. */
    public boolean canWashAway(BlockState state) {
        return state.isAir() || !state.getFluidState().isEmpty() || WorldRules.water() == Water.WASHES;
    }

    /** Whether blocks can be placed where nothing holds them. */
    public boolean canFloat() { return !WorldRules.has(Switch.SUPPORT); }

    /** Whether a block hears that something next to it has changed. This is what drives redstone. */
    public boolean canReact(BlockState state, BlockPos pos) {
        Block block = state.getBlock();
        if (!WorldRules.has(Switch.REDSTONE)) return block instanceof FluidBlock || block instanceof SpongeBlock;
        // These would drop as an item when nothing holds them.
        boolean lies = block instanceof RedstoneWireBlock || block instanceof AbstractRedstoneGateBlock || block instanceof AbstractRailBlock;
        return !lies || !canFloat() || state.canPlaceAt(this, pos);
    }

    @Override
    public boolean breakBlock(BlockPos pos, boolean drop, Entity breaker, int depth) {
        // Without a breaker the block has lost its hold.
        if (breaker == null && canFloat() && !Halves.hasLostOther(this, pos, getBlockState(pos))) return false;
        return super.breakBlock(pos, drop, breaker, depth);
    }

    @Override public int getStrongRedstonePower(BlockPos pos, Direction side) { return WorldRules.has(Switch.REDSTONE) ? super.getStrongRedstonePower(pos, side) : 0; }
    @Override public int getEmittedRedstonePower(BlockPos pos, Direction side) { return WorldRules.has(Switch.REDSTONE) ? super.getEmittedRedstonePower(pos, side) : 0; }
    @Override public int getEmittedRedstonePower(BlockPos pos, Direction side, boolean gate) { return WorldRules.has(Switch.REDSTONE) ? super.getEmittedRedstonePower(pos, side, gate) : 0; }

    private boolean canWait(Block block) {
        if (block instanceof Falling) return WorldRules.has(Switch.GRAVITY);
        return !(block instanceof ObserverBlock) || WorldRules.has(Switch.REDSTONE);
    }

    @Override
    public void scheduleBlockTick(BlockPos pos, Block block, int delay) {
        if (canWait(block)) super.scheduleBlockTick(pos, block, delay);
    }

    @Override
    public void scheduleBlockTick(BlockPos pos, Block block, int delay, TickPriority priority) {
        if (canWait(block)) super.scheduleBlockTick(pos, block, delay, priority);
    }

    @Override
    public void scheduleFluidTick(BlockPos pos, Fluid fluid, int delay) {
        if (WorldRules.water() != Water.STILL) super.scheduleFluidTick(pos, fluid, delay);
    }

    @Override
    public void scheduleFluidTick(BlockPos pos, Fluid fluid, int delay, TickPriority priority) {
        if (WorldRules.water() != Water.STILL) super.scheduleFluidTick(pos, fluid, delay, priority);
    }

    @Override
    public boolean spawnEntity(Entity entity) {
        // Those of the schematic itself are always shown.
        if (entity instanceof MobEntity mob) {
            if (following) {
                own.add(mob);
                // Bats, monsters and so on would vanish as soon as the player is far away.
                mob.setPersistent();
            } else if (!canHaveMobs()) return false;
        }
        return super.spawnEntity(entity);
    }

    /** Call it once when the game starts. Other worlds are not affected. */
    public static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> !(entity.getEntityWorld() instanceof LivingWorld)
                || WorldRules.has(Switch.DAMAGE) || source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY));
    }

    static boolean canHaveMobs() { return WorldRules.has(Switch.MOBS) || WorldRules.has(Switch.SPAWNING); }

    /** Those that are not part of the schematic. */
    void removeMobs() {
        List<MobEntity> guests = new ArrayList<>();
        for (Entity entity : iterateEntities()) if (entity instanceof MobEntity mob && !own.contains(mob)) guests.add(mob);
        guests.forEach(Entity::discard);
    }
}
