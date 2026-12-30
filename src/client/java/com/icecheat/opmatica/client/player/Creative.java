package com.icecheat.opmatica.client.player;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.FluidDrainable;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import net.minecraft.world.dimension.DimensionType;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * What a server does when somebody breaks or places blocks in creative mode, but for the opened schematic. All
 * positions are positions in the grid. Knows nothing about the running game.
 */
public final class Creative {
    /** Who builds: position of the eyes in the grid, direction of the view and whether the player sneaks. */
    public record Builder(Vec3d eyes, float yaw, float pitch, boolean sneaking) {}

    /**
     * @param changes the blocks that have changed, by their packed position before the schematic has grown
     * @param data    where the content of a chest, the text of a sign and so on is new
     */
    public record Result(Long2ObjectMap<BlockState> changes, Set<BlockPos> data, boolean tooBig) {
        private static final Result NOTHING = new Result(Long2ObjectMaps.emptyMap(), Set.of(), false);
        private static final Result TOO_BIG = new Result(Long2ObjectMaps.emptyMap(), Set.of(), true);
    }

    /** What tools have changed, but the schematic does not know it yet. */
    public record Taken(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data) {}

    private final SchematicEditor editor;
    private final BuildWorld world;
    private final PlayerEntity user;
    private final Map<BlockPos, NbtCompound> newData = new HashMap<>();
    private boolean buttonsWork;

    /**
     * @param user    whom tools ask for the other hand, or null
     * @param visitor the space that has to stay free of new blocks
     * @param bottom  the lowest layer that may be used
     */
    public Creative(SchematicEditor editor, DynamicRegistryManager registries, RegistryEntry<DimensionType> dimension,
                    PlayerEntity user, Supplier<Box> visitor, IntSupplier bottom) {
        this.editor = editor;
        this.user = user;
        Supplier<BlockGrid> grid = editor::grid;
        world = new BuildWorld(registries, dimension, grid, visitor, bottom);
    }

    /** True for everything that can be placed in a schematic. */
    public static boolean isPlaceable(Item item) {
        return item instanceof BlockItem || item == Items.WATER_BUCKET || item == Items.LAVA_BUCKET;
    }

    /** Whether something lets a pressed button come out again. Without that nobody can press one. */
    public void setButtonsWork(boolean work) { buttonsWork = work; }

    public BlockState block(BlockPos pos) { return world.getBlockState(pos); }

    public Result breakBlock(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.isAir() ? Result.NOTHING : change(pos, state.getFluidState().getBlockState());
    }

    /** The item that belongs to a block, or an empty stack. */
    public ItemStack pickBlock(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        try {
            return state.getPickStack(world, pos, true);
        } catch (RuntimeException e) {
            return new ItemStack(state.getBlock());
        }
    }

    /** Uses a block, or uses the item in the hand on it. */
    public Result useOnBlock(Builder builder, ItemStack held, BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        BlockState state = world.getBlockState(pos);
        Property<?> movable = builder.sneaking() && !held.isEmpty() ? null : movable(state);
        if (movable != null) return change(pos, state.cycle(movable));
        if (held.isEmpty()) return Result.NOTHING;
        ItemStack stack = held.copy();
        if (!(stack.getItem() instanceof BlockItem item)) return useTool(new Use(world, user, stack, hit, builder));
        Placement placement = new Placement(world, stack, hit, builder);
        try {
            if (item.place(placement).isAccepted()) return apply();
            world.takeChanges();
            return placeWithoutFloor(item, stack, placement);
        } catch (RuntimeException e) {
            // This block needs more than a schematic can offer, so it is placed without its own rules.
            world.takeChanges();
            return placement.canPlace() ? change(placement.getBlockPos(), item.getBlock().getDefaultState()) : Result.NOTHING;
        }
    }

    /** Carpets, flowers, rails and so on stay in the air here, so they can be placed there as well. */
    private Result placeWithoutFloor(BlockItem item, ItemStack stack, Placement placement) {
        BlockPos pos = placement.getBlockPos();
        if (!placement.canPlace() || world.isOutOfHeightLimit(pos) || !world.getBlockState(pos.down()).isAir()) return Result.NOTHING;
        BlockState state = item.getBlock().getPlacementState(placement);
        if (state == null || state.canPlaceAt(world, pos) || !world.canPlace(state, pos, ShapeContext.absent())) return Result.NOTHING;
        world.setBlockState(pos, state, Block.NOTIFY_ALL);
        // Places the second half of a door.
        item.getBlock().onPlaced(world, pos, state, null, stack);
        return apply();
    }

    /** Axes, shovels, bone meal and everything else that changes a block. */
    private Result useTool(Use use) {
        try {
            if (use.getStack().useOnBlock(use).isAccepted()) return apply();
        } catch (RuntimeException e) {
            // This item needs a complete world.
        }
        world.takeChanges();
        return Result.NOTHING;
    }

    /** Empties or fills a bucket where the player looks at. */
    public Result useBucket(Builder builder, ItemStack bucket, double reach) {
        boolean water = bucket.isOf(Items.WATER_BUCKET), empty = bucket.isOf(Items.BUCKET);
        if (!water && !empty && !bucket.isOf(Items.LAVA_BUCKET)) return Result.NOTHING;
        Vec3d end = builder.eyes().add(Vec3d.fromPolar(builder.pitch(), builder.yaw()).multiply(reach));
        BlockHitResult hit;
        try {
            hit = world.raycast(new RaycastContext(builder.eyes(), end, RaycastContext.ShapeType.OUTLINE,
                    empty ? RaycastContext.FluidHandling.SOURCE_ONLY : RaycastContext.FluidHandling.NONE, ShapeContext.absent()));
        } catch (RuntimeException e) {
            // Shapes of other mods may need a real world.
            return Result.NOTHING;
        }
        if (hit.getType() != HitResult.Type.BLOCK) return Result.NOTHING;
        BlockPos pos = hit.getBlockPos();
        BlockState clicked = world.getBlockState(pos);
        if (empty) {
            if (!(clicked.getBlock() instanceof FluidDrainable drainable)) return Result.NOTHING;
            return drainable.tryDrainFluid(null, world, pos, clicked).isEmpty() ? Result.NOTHING : apply();
        }
        if (water && clicked.contains(Properties.WATERLOGGED)) {
            return clicked.get(Properties.WATERLOGGED) ? Result.NOTHING : change(pos, clicked.with(Properties.WATERLOGGED, true));
        }
        Placement placement = new Placement(world, bucket.copy(), hit, builder);
        BlockState fluid = (water ? Fluids.WATER : Fluids.LAVA).getDefaultState().getBlockState();
        return placement.canPlace() ? change(placement.getBlockPos(), fluid) : Result.NOTHING;
    }

    /** Whether also somebody may use this block who may not build. */
    public static boolean isForGuests(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapdoorBlock || state.getBlock() instanceof FenceGateBlock
                || state.getBlock() instanceof ButtonBlock || state.isOf(Blocks.LEVER);
    }

    /** What changes when somebody uses this block with an empty hand, or null. */
    private Property<?> movable(BlockState state) {
        if (buttonsWork && state.getBlock() instanceof ButtonBlock) return state.get(Properties.POWERED) ? null : Properties.POWERED;
        if (state.isOf(Blocks.IRON_DOOR) || state.isOf(Blocks.IRON_TRAPDOOR) || state.isOf(Blocks.BARREL)) return null;
        if (state.contains(Properties.OPEN)) return Properties.OPEN;
        if (state.isOf(Blocks.LEVER)) return Properties.POWERED;
        if (state.isOf(Blocks.REPEATER)) return Properties.DELAY;
        if (state.isOf(Blocks.COMPARATOR)) return Properties.COMPARATOR_MODE;
        return state.isOf(Blocks.DAYLIGHT_DETECTOR) ? Properties.INVERTED : null;
    }

    private Result change(BlockPos pos, BlockState state) {
        try {
            world.setBlockState(pos, state, Block.NOTIFY_ALL);
        } catch (RuntimeException e) {
            // A neighbour could not adjust itself. The block itself still changes.
            world.takeChanges();
            world.setBlockState(pos, state, Block.FORCE_STATE);
        }
        return apply();
    }

    private Result apply() { return apply(take()); }

    // ---- For tools that change many blocks in one step -------------------------------------------------------

    /**
     * Changes a block without applying it yet. Everything is applied together by {@link #finish}.
     *
     * @param data      the content of a chest, the text of a sign and so on, or null
     * @param neighbors neighbours adjust themselves, for example fences
     * @param fit       the block itself adjusts to its neighbours
     */
    public boolean put(BlockPos pos, BlockState state, NbtCompound data, boolean neighbors, boolean fit) {
        boolean changed;
        try {
            changed = world.setBlockState(pos, fit ? Block.postProcessState(state, world, pos) : state,
                    neighbors ? Block.NOTIFY_ALL : Block.FORCE_STATE);
        } catch (RuntimeException e) {
            // A neighbour could not adjust itself. The block itself still changes.
            world.setBlockState(pos, state, Block.FORCE_STATE);
            changed = true;
        }
        if (world.isOutOfHeightLimit(pos)) return false;
        if (data != null) newData.put(pos.toImmutable(), data);
        else if (changed) newData.remove(pos);
        return changed || data != null;
    }

    /** The neighbours of a block that was {@link #put} without them adjust themselves after all. */
    public void adjustNeighbors(BlockPos pos, BlockState before) {
        try {
            world.adjustNeighbors(pos, before, world.getBlockState(pos), Block.NOTIFY_ALL, World.MAX_UPDATE_DEPTH);
        } catch (RuntimeException e) {
            // They stay as they are.
        }
    }

    /** The content of a chest, the text of a sign and so on, or null. */
    public NbtCompound data(BlockPos pos) {
        NbtCompound changed = newData.get(pos);
        if (changed != null) return changed;
        NbtCompound saved = editor.document().blockEntities().get(pos);
        BlockState before = saved == null ? null : editor.grid().get(pos.getX(), pos.getY(), pos.getZ());
        return before != null && world.getBlockState(pos).isOf(before.getBlock()) ? saved : null;
    }

    /** How many blocks have changed since the last {@link #finish}. */
    public int unfinished() { return world.changeCount(); }

    public Result finish() { return apply(); }

    /** The first half of {@link #finish}. Works on the thread on which the tool has worked. */
    public Taken take() {
        Taken taken = new Taken(world.takeChanges(), Map.copyOf(newData));
        newData.clear();
        return taken;
    }

    /** The other half of {@link #finish}. */
    public Result apply(Taken taken) {
        if (taken.changes().isEmpty() && taken.data().isEmpty()) return Result.NOTHING;
        editor.keepInside(taken.changes());
        return editor.build(taken.changes(), taken.data()) ? new Result(taken.changes(), taken.data().keySet(), false) : Result.TOO_BIG;
    }

    /** Answers the questions of an item about the player who uses it. */
    private static final class Use extends ItemUsageContext {
        private final Builder builder;

        Use(World world, PlayerEntity user, ItemStack stack, BlockHitResult hit, Builder builder) {
            super(world, user, Hand.MAIN_HAND, stack, hit);
            this.builder = builder;
        }

        @Override public float getPlayerYaw() { return builder.yaw(); }
        @Override public boolean shouldCancelInteraction() { return builder.sneaking(); }
        @Override public Direction getHorizontalPlayerFacing() { return Direction.fromHorizontalDegrees(builder.yaw()); }
    }

    /** Answers the questions of a block about the player who places it. */
    private static final class Placement extends ItemPlacementContext {
        private final float yaw, pitch;
        private final boolean sneaking;

        Placement(World world, ItemStack stack, BlockHitResult hit, Builder builder) {
            super(world, null, Hand.MAIN_HAND, stack, hit);
            yaw = builder.yaw();
            pitch = builder.pitch();
            sneaking = builder.sneaking();
        }

        @Override public float getPlayerYaw() { return yaw; }
        @Override public boolean shouldCancelInteraction() { return sneaking; }
        @Override public Direction getHorizontalPlayerFacing() { return Direction.fromHorizontalDegrees(yaw); }
        @Override public Direction getVerticalPlayerLookDirection() { return pitch < 0 ? Direction.UP : Direction.DOWN; }
        @Override public Direction getPlayerLookDirection() { return facingOrder()[0]; }

        @Override
        public Direction[] getPlacementDirections() {
            Direction[] order = facingOrder();
            if (canReplaceExisting) return order;
            // The side that was clicked comes first.
            Direction clicked = getSide().getOpposite();
            int at = 0;
            while (at < order.length && order[at] != clicked) at++;
            System.arraycopy(order, 0, order, 1, Math.min(at, order.length - 1));
            order[0] = clicked;
            return order;
        }

        /** All directions, beginning with the one the visitor looks at most. */
        private Direction[] facingOrder() {
            Vec3d look = Vec3d.fromPolar(pitch, yaw);
            Direction[] near = {look.x > 0 ? Direction.EAST : Direction.WEST, look.y > 0 ? Direction.UP : Direction.DOWN,
                    look.z > 0 ? Direction.SOUTH : Direction.NORTH};
            double[] sizes = {Math.abs(look.x), Math.abs(look.y), Math.abs(look.z)};
            for (int i = 0; i < 2; i++) {
                for (int k = 2; k > i; k--) {
                    if (sizes[k] <= sizes[k - 1]) continue;
                    double size = sizes[k];
                    sizes[k] = sizes[k - 1];
                    sizes[k - 1] = size;
                    Direction direction = near[k];
                    near[k] = near[k - 1];
                    near[k - 1] = direction;
                }
            }
            return new Direction[]{near[0], near[1], near[2], near[2].getOpposite(), near[1].getOpposite(), near[0].getOpposite()};
        }
    }
}
