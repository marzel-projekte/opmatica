package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.EmptyBlockView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Lets water and lava flow with Minecraft's rules, but only for the eye: what flows is not part of the schematic, and it
 * only fills empty places, so it never washes anything away. Minecraft's own code for this needs a world on a server.
 * All positions are positions in the world.
 */
final class FluidFlow {
    /** How far it flows out of the schematic, to the sides and downwards. */
    private static final int SIDE = 8, DEPTH = 16;
    private static final int MAX_FLOWING = 200_000, STEPS_PER_TICK = 4000;
    /** Much water at once flows more slowly instead of slowing down the game. */
    private static final long NANOS_PER_TICK = 4_000_000;
    private static final BlockState AIR = Blocks.AIR.getDefaultState();
    private static final FluidState NOTHING = Fluids.EMPTY.getDefaultState();
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /** One kind of fluid with the places that are looked at again after its delay. */
    private static final class Kind {
        private final FlowableFluid still;
        private final int delay, loss, slope;
        private final LongArrayFIFOQueue places = new LongArrayFIFOQueue(), times = new LongArrayFIFOQueue();
        private final LongSet waiting = new LongOpenHashSet();

        /** The numbers are those of the overworld. */
        Kind(FlowableFluid still, int delay, int loss, int slope) {
            this.still = still;
            this.delay = delay;
            this.loss = loss;
            this.slope = slope;
        }

        boolean is(FluidState fluid) { return still.matchesType(fluid.getFluid()); }

        void clear() {
            places.clear();
            times.clear();
            waiting.clear();
        }
    }

    private static final class Changed {
        private final LongIterator blocks;
        private final BlockPos origin;

        Changed(LongSet blocks, BlockPos origin) {
            this.blocks = blocks.iterator();
            this.origin = origin;
        }
    }

    private final Function<BlockPos, BlockState> saved;
    private final Supplier<BlockGrid> grid;
    private final Supplier<BlockPos> origin;
    private final BiConsumer<BlockPos, BlockState> show;
    private final int bottom;
    private final Kind[] kinds = {new Kind(Fluids.WATER, 5, 1, 4), new Kind(Fluids.LAVA, 30, 2, 2)};
    /** What flows, by chunk and by position. */
    private final Long2ObjectMap<Long2ObjectMap<BlockState>> flowing = new Long2ObjectOpenHashMap<>();
    /** Big changes with the place of their first block. The water around them is looked for little by little. */
    private final Deque<Changed> changed = new ArrayDeque<>();
    private int size;
    private long time;
    private boolean enabled;

    /**
     * @param saved  the block of the schematic at a place
     * @param origin where the first block of the grid lies
     * @param show   shows a block without changing the schematic
     * @param bottom the lowest layer of the world
     */
    FluidFlow(Function<BlockPos, BlockState> saved, Supplier<BlockGrid> grid, Supplier<BlockPos> origin,
              BiConsumer<BlockPos, BlockState> show, int bottom) {
        this.saved = saved;
        this.grid = grid;
        this.origin = origin;
        this.show = show;
        this.bottom = bottom;
    }

    boolean isEnabled() { return enabled; }

    void setEnabled(boolean enabled) {
        if (this.enabled == enabled) return;
        this.enabled = enabled;
        if (enabled) start();
        else stop();
    }

    /** Looks for all water and lava in the schematic. */
    private void start() {
        BlockGrid blocks = grid.get();
        boolean[] fluids = new boolean[blocks.palette().size()];
        boolean any = false;
        for (int i = 1; i < fluids.length; i++) any |= fluids[i] = !blocks.palette().get(i).getFluidState().isEmpty();
        if (!any) return;
        BlockPos corner = origin.get();
        for (int y = 0; y < blocks.height; y++) {
            for (int z = 0; z < blocks.length; z++) {
                for (int x = 0; x < blocks.width; x++) {
                    if (fluids[blocks.index(x, y, z)] && canLeave(blocks, x, y, z)) schedule(corner.add(x, y, z));
                }
            }
        }
    }

    private static boolean canLeave(BlockGrid blocks, int x, int y, int z) {
        return blocks.get(x, y - 1, z) == null || blocks.get(x - 1, y, z) == null || blocks.get(x + 1, y, z) == null
                || blocks.get(x, y, z - 1) == null || blocks.get(x, y, z + 1) == null;
    }

    private void stop() {
        List<Long2ObjectMap<BlockState>> old = new ArrayList<>(flowing.values());
        flowing.clear();
        size = 0;
        changed.clear();
        for (Kind kind : kinds) kind.clear();
        old.forEach(chunk -> chunk.keySet().forEach((long pos) -> {
            BlockPos place = BlockPos.fromLong(pos);
            show.accept(place, saved.apply(place));
        }));
    }

    /** Shows what flows in a chunk that Minecraft has just received. */
    void showAgain(ChunkPos chunk) {
        Long2ObjectMap<BlockState> places = flowing.get(chunk.toLong());
        if (places == null) return;
        for (Long2ObjectMap.Entry<BlockState> place : Long2ObjectMaps.fastIterable(places)) show.accept(BlockPos.fromLong(place.getLongKey()), place.getValue());
    }

    /** What has to be shown where the schematic has this block. */
    BlockState over(BlockPos pos, BlockState block) {
        BlockState flow = size > 0 && block.isAir() ? flow(pos) : null;
        return flow == null ? block : flow;
    }

    /**
     * Blocks of the schematic have changed.
     *
     * @param blocks does not change any more
     * @param origin where the position 0, 0, 0 of the changes lies in the world
     */
    void changed(LongSet blocks, BlockPos origin) {
        if (!enabled || size == 0 && grid.get().palette().stream().noneMatch(state -> state != null && !state.getFluidState().isEmpty())) return;
        if (size > 0) {
            blocks.forEach((long block) -> {
                BlockPos pos = BlockPos.fromLong(block).add(origin);
                if (!saved.apply(pos).isAir()) remove(pos);
            });
        }
        changed.add(new Changed(blocks, origin));
        if (changed.size() == 1 && blocks.size() <= STEPS_PER_TICK) lookAround(Long.MAX_VALUE);
    }

    private void lookAround(long nanos) {
        long begin = System.nanoTime();
        for (int i = 1; !changed.isEmpty(); i++) {
            Changed first = changed.peek();
            if (!first.blocks.hasNext()) changed.remove();
            else scheduleAround(BlockPos.fromLong(first.blocks.nextLong()).add(first.origin));
            if (i % 64 == 0 && System.nanoTime() - begin > nanos) return;
        }
    }

    void tick() {
        time++;
        lookAround(NANOS_PER_TICK);
        int steps = STEPS_PER_TICK;
        long begin = System.nanoTime();
        for (Kind kind : kinds) {
            while (steps > 0 && !kind.places.isEmpty() && kind.times.firstLong() <= time) {
                kind.times.dequeueLong();
                long place = kind.places.dequeueLong();
                kind.waiting.remove(place);
                BlockPos pos = BlockPos.fromLong(place);
                if (kind.is(fluid(pos))) update(kind, pos);
                if (--steps % 16 == 0 && System.nanoTime() - begin > NANOS_PER_TICK) return;
            }
        }
    }

    // ---- Rules -----------------------------------------------------------------------------------------------

    private void update(Kind kind, BlockPos pos) {
        FluidState state = saved.apply(pos).getFluidState();
        if (state.isEmpty()) {
            state = fluid(pos);
            FluidState next = next(kind, pos);
            if (next.isEmpty()) {
                remove(pos);
                show.accept(pos, AIR);
                scheduleAround(pos);
                return;
            }
            if (next != state) put(pos, next);
            state = next;
        }
        BlockPos below = pos.down();
        boolean falls = isOpen(pos, Direction.DOWN);
        if (falls && canFill(below)) {
            put(below, next(kind, below));
            if (sources(kind, pos) >= 3) spread(kind, pos, state);
        } else if (state.isStill() || !(falls && (isOutside(below) || kind.is(fluid(below))))) {
            spread(kind, pos, state);
        }
    }

    private void spread(Kind kind, BlockPos pos, FluidState state) {
        int level = state.contains(FlowableFluid.FALLING) && state.get(FlowableFluid.FALLING) ? 7 : state.getLevel() - kind.loss;
        if (level <= 0) return;
        int shortest = Integer.MAX_VALUE;
        List<BlockPos> targets = new ArrayList<>();
        for (Direction side : SIDES) {
            BlockPos next = pos.offset(side);
            if (!canPass(kind, pos, side)) continue;
            int distance = isHole(kind, next) ? 0 : distanceToHole(kind, next, 1, side.getOpposite());
            if (distance < shortest) targets.clear();
            if (distance > shortest) continue;
            shortest = distance;
            targets.add(next);
        }
        for (BlockPos target : targets) if (canFill(target)) put(target, next(kind, target));
    }

    /** Water prefers the way to the nearest edge. */
    private int distanceToHole(Kind kind, BlockPos pos, int distance, Direction back) {
        int shortest = 1000;
        for (Direction side : SIDES) {
            if (side == back || !canPass(kind, pos, side)) continue;
            BlockPos next = pos.offset(side);
            if (isHole(kind, next)) return distance;
            if (distance < kind.slope) shortest = Math.min(shortest, distanceToHole(kind, next, distance + 1, side.getOpposite()));
        }
        return shortest;
    }

    /** What the blocks around a place make of it. */
    private FluidState next(Kind kind, BlockPos pos) {
        int highest = 0;
        for (Direction side : SIDES) {
            FluidState beside = fluid(pos.offset(side));
            if (kind.is(beside) && isOpen(pos, side)) highest = Math.max(highest, beside.getLevel());
        }
        // Two sources make a new one, but only real ones count. Otherwise it would stay without them.
        if (kind.still == Fluids.WATER && sources(kind, pos) >= 2) {
            BlockState ground = saved.apply(pos.down());
            if (ground.isSolid() || kind.is(ground.getFluidState()) && ground.getFluidState().isStill()) return kind.still.getStill(false);
        }
        if (kind.is(fluid(pos.up())) && isOpen(pos, Direction.UP)) return kind.still.getFlowing(8, true);
        int level = highest - kind.loss;
        return level <= 0 ? NOTHING : kind.still.getFlowing(level, false);
    }

    private int sources(Kind kind, BlockPos pos) {
        int count = 0;
        for (Direction side : SIDES) {
            FluidState beside = saved.apply(pos.offset(side)).getFluidState();
            if (kind.is(beside) && beside.isStill() && isOpen(pos, side)) count++;
        }
        return count;
    }

    private boolean isHole(Kind kind, BlockPos pos) {
        BlockPos below = pos.down();
        return isOpen(pos, Direction.DOWN) && (isOutside(below) || canFill(below) || kind.is(fluid(below)));
    }

    private boolean canPass(Kind kind, BlockPos pos, Direction side) {
        BlockPos next = pos.offset(side);
        FluidState there = fluid(next);
        return (canFill(next) || kind.is(there) && !there.isStill() && saved.apply(next).isAir()) && isOpen(pos, side);
    }

    /** Only empty places are filled. Minecraft would wash away carpets, flowers and so on. */
    private boolean canFill(BlockPos pos) {
        return size < MAX_FLOWING && !isOutside(pos) && saved.apply(pos).isAir() && flow(pos) == null;
    }

    private boolean isOutside(BlockPos pos) {
        BlockPos from = origin.get();
        BlockGrid blocks = grid.get();
        return pos.getX() < from.getX() - SIDE || pos.getX() >= from.getX() + blocks.width + SIDE
                || pos.getZ() < from.getZ() - SIDE || pos.getZ() >= from.getZ() + blocks.length + SIDE
                || pos.getY() < Math.max(bottom, from.getY() - DEPTH);
    }

    /** Stairs, slabs and so on can close the side between two places. */
    private boolean isOpen(BlockPos pos, Direction side) {
        VoxelShape from = shape(pos), to = shape(pos.offset(side));
        if (from == VoxelShapes.fullCube() || to == VoxelShapes.fullCube()) return false;
        return from.isEmpty() && to.isEmpty() || !VoxelShapes.adjacentSidesCoverSquare(from, to, side);
    }

    private VoxelShape shape(BlockPos pos) { return saved.apply(pos).getCollisionShape(EmptyBlockView.INSTANCE, pos); }

    // ---- Places ----------------------------------------------------------------------------------------------

    private FluidState fluid(BlockPos pos) {
        FluidState real = saved.apply(pos).getFluidState();
        if (!real.isEmpty()) return real;
        BlockState flow = flow(pos);
        return flow == null ? NOTHING : flow.getFluidState();
    }

    private BlockState flow(BlockPos pos) {
        Long2ObjectMap<BlockState> chunk = flowing.get(ChunkPos.toLong(pos));
        return chunk == null ? null : chunk.get(pos.asLong());
    }

    private void put(BlockPos pos, FluidState state) {
        if (state.isEmpty()) return;
        BlockState block = state.getBlockState();
        if (flowing.computeIfAbsent(ChunkPos.toLong(pos), key -> new Long2ObjectOpenHashMap<>()).put(pos.asLong(), block) == null) size++;
        show.accept(pos, block);
        schedule(pos);
        scheduleAround(pos);
    }

    private void remove(BlockPos pos) {
        Long2ObjectMap<BlockState> chunk = flowing.get(ChunkPos.toLong(pos));
        if (chunk != null && chunk.remove(pos.asLong()) != null) size--;
    }

    private void scheduleAround(BlockPos pos) {
        schedule(pos);
        for (Direction side : Direction.values()) schedule(pos.offset(side));
    }

    private void schedule(BlockPos pos) {
        Fluid fluid = fluid(pos).getFluid();
        for (Kind kind : kinds) {
            if (!kind.still.matchesType(fluid) || !kind.waiting.add(pos.asLong())) continue;
            kind.places.enqueue(pos.asLong());
            kind.times.enqueue(time + kind.delay);
        }
    }
}
