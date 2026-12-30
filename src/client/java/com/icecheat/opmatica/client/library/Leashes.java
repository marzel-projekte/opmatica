package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;
import net.minecraft.block.FenceBlock;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The leashes of animals in a schematic. Minecraft stores the fence as a position in the world where the schematic was
 * made, and other mods leave it like that. In a {@link SchematicDocument} it is relative to the grid, like everything else.
 */
public final class Leashes {
    private static final String LEASH = "leash";
    /** A longer leash breaks. */
    private static final int MAX_LENGTH = 12;

    private record Leash(BlockPos fence, BlockPos animal) {}

    /** The fence that an animal is tied to. Empty when it is free or when something else than a fence holds it. */
    public static Optional<BlockPos> fence(NbtCompound entity) {
        return entity.getIntArray(LEASH).filter(pos -> pos.length == 3).map(pos -> new BlockPos(pos[0], pos[1], pos[2]));
    }

    public static boolean isFence(BlockState state) { return state != null && state.getBlock() instanceof FenceBlock; }

    public static void remove(NbtCompound entity) { entity.remove(LEASH); }

    /** Moves the fence of an animal together with everything else. The same goes for all that sit in it. */
    public static void move(NbtCompound entity, UnaryOperator<BlockPos> move) { Passengers.forAll(entity, part -> moveOne(part, move)); }

    public static void moveOne(NbtCompound entity, UnaryOperator<BlockPos> move) {
        fence(entity).map(move).ifPresent(pos -> entity.putIntArray(LEASH, new int[]{pos.getX(), pos.getY(), pos.getZ()}));
    }

    /**
     * Makes the fences relative to the grid. The file does not say where in the world it was made, but all leashes are off
     * by the same distance, so it is the one with which most of them end at a fence.
     */
    static void makeRelative(BlockGrid grid, List<NbtCompound> entities) {
        Set<Leash> leashes = new HashSet<>();
        Set<BlockPos> knots = new HashSet<>();
        for (NbtCompound entity : entities) {
            BlockPos place = place(entity);
            Passengers.forAll(entity, part -> fence(part).ifPresent(fence -> leashes.add(new Leash(fence, place))));
            if (entity.getString("id", "").equals("minecraft:leash_knot") && isFence(grid.get(place.getX(), place.getY(), place.getZ()))) knots.add(place);
        }
        if (leashes.isEmpty()) return;
        BlockPos shift = shift(grid, leashes, knots);
        if (!shift.equals(BlockPos.ORIGIN)) entities.forEach(entity -> move(entity, fence -> fence.add(shift)));
    }

    private static BlockPos shift(BlockGrid grid, Set<Leash> leashes, Set<BlockPos> knots) {
        // A file of OPMatica is already right.
        if (leashes.stream().allMatch(leash -> isNear(leash.fence(), leash.animal()) && isFence(at(grid, leash.fence())))) return BlockPos.ORIGIN;
        Map<BlockPos, Integer> votes = new HashMap<>();
        Map<BlockPos, Double> lengths = new HashMap<>();
        for (Leash leash : leashes) {
            for (BlockPos fence : fencesAround(grid, leash.animal(), knots)) {
                BlockPos shift = fence.subtract(leash.fence());
                votes.merge(shift, 1, Integer::sum);
                lengths.merge(shift, Math.sqrt(fence.getSquaredDistance(leash.animal())), Double::sum);
            }
        }
        BlockPos best = BlockPos.ORIGIN;
        int most = 0;
        for (Map.Entry<BlockPos, Integer> vote : votes.entrySet()) {
            int count = vote.getValue();
            if (count < most || count == most && lengths.get(vote.getKey()) >= lengths.get(best)) continue;
            best = vote.getKey();
            most = count;
        }
        return best;
    }

    /** Where an animal can be tied to. The knots of the leashes are more certain than just any fence. */
    private static List<BlockPos> fencesAround(BlockGrid grid, BlockPos animal, Set<BlockPos> knots) {
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos knot : knots) if (isNear(knot, animal)) found.add(knot);
        if (!knots.isEmpty()) return found;
        for (BlockPos pos : BlockPos.iterateOutwards(animal, MAX_LENGTH, MAX_LENGTH, MAX_LENGTH)) {
            if (isNear(pos, animal) && isFence(at(grid, pos))) found.add(pos.toImmutable());
        }
        return found;
    }

    private static BlockState at(BlockGrid grid, BlockPos pos) { return grid.get(pos.getX(), pos.getY(), pos.getZ()); }
    private static boolean isNear(BlockPos fence, BlockPos animal) { return fence.isWithinDistance(animal, MAX_LENGTH + 1); }

    private static BlockPos place(NbtCompound entity) {
        NbtList pos = entity.getListOrEmpty("Pos");
        return BlockPos.ofFloored(pos.getDouble(0, 0), pos.getDouble(1, 0), pos.getDouble(2, 0));
    }

    private Leashes() {}
}
