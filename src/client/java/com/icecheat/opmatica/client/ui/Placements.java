package com.icecheat.opmatica.client.ui;

import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Everything Litematica has loaded and placed in the current world. Changes happen after the current frame. */
public interface Placements {
    /** A schematic in memory. {@code file} is where it came from or null, {@code saved} is also set when it was saved later. */
    record Loaded(Object handle, String name, Path file, boolean saved, int placements) {}

    /** Where something stands. {@code lockedAxes} can't be changed, and nothing can when {@code locked} is set. */
    record Spot(BlockPos origin, BlockRotation rotation, BlockMirror mirror, boolean locked, Set<Direction.Axis> lockedAxes) {}

    record Placed(UUID id, String name, Path file, Spot spot, boolean selected, boolean enabled, boolean visible,
                  boolean ignoresEntities, boolean framed, int regions, boolean regionsChanged) {}

    /** One part of a placement. {@code spot} is given in world coordinates. */
    record Region(String name, Spot spot, boolean enabled, boolean visible, boolean ignoresEntities, boolean changed) {}

    /** Things that are either on or off. Regions only know the first three. */
    enum Option { ENABLED, VISIBLE, IGNORES_ENTITIES, LOCKED, FRAMED }

    /**
     * One item of a material list. {@code missing} still has to be placed, {@code carried} is in the inventory, and
     * {@code ignored} is what the player does not want to be reminded of.
     */
    record Material(ItemStack stack, String name, int total, int missing, int carried, boolean ignored) {
        public boolean isWanted() { return missing > 0 && !ignored; }
    }

    /** How far a placement is built, in blocks. {@code partly} is set while the player has not been near to all of it. */
    record Progress(int total, int built, int wrong, boolean partly, List<Material> materials, Pace pace) {
        public boolean done() { return built == total; }
        /** Only shows 100 when nothing is missing. */
        public int percent() { return total == 0 ? 100 : (int) (100L * built / total); }
        public float part() { return total == 0 ? 1 : built / (float) total; }
    }

    /**
     * How the player builds at a placement. {@link Progress} has none when they have hardly built there.
     *
     * @param seconds without the breaks
     * @param left    seconds until everything is built at this speed, or -1
     */
    record Pace(long seconds, long blocks, int perHour, long left) {}

    /** What can be wrong with a block, in the order of the interface. */
    enum Mistake { MISSING, WRONG_BLOCK, WRONG_STATE, EXTRA, SIMILAR_BLOCK }

    /** One side of a difference. {@code state} names what is different about the same block, otherwise it is empty. */
    record Side(ItemStack stack, String name, String state) {}

    /** The same mistake in {@code count} places. {@code marked} ones are visible in the world. */
    record Difference(Object handle, Mistake mistake, Side expected, Side found, int count, boolean marked) {}

    enum CheckState { NEW, RUNNING, PAUSED, DONE }

    /**
     * The comparison of a placement with the world.
     *
     * @param chunks   all that belong to the placement, {@code seen} of them are compared
     * @param layers   only the layers that are visible are compared
     * @param counts   number of blocks for every mistake that was made
     * @param marked   mistakes that are visible in the world everywhere
     * @param ignored  number of differences the player has ignored
     */
    record Check(CheckState state, int chunks, int seen, boolean layers, int correct, Map<Mistake, Integer> counts,
                 Set<Mistake> marked, int ignored, List<Difference> differences) {
        public float part() { return chunks == 0 ? 0 : seen / (float) chunks; }
        public boolean flawless() { return state == CheckState.DONE && differences.isEmpty(); }
    }

    List<Loaded> loaded();
    List<Placed> placed();
    List<Region> regions(UUID placement);
    /** What is built and what is missing, or null while it is being counted. */
    Progress progress(UUID placement);
    /** Leaves an item out of what is missing, or takes it back in. */
    void ignore(UUID placement, Material material);

    /** How the comparison with the world is going, or null when there is no such placement. */
    Check check(UUID placement);
    /** Starts the comparison, or goes on with it. Only what is near to the player can be compared. */
    void startCheck(UUID placement);
    void pauseCheck(UUID placement);
    /** Forgets the result. */
    void endCheck(UUID placement);
    void checkLayers(UUID placement, boolean onlyVisible);
    /** Shows a difference in the world, or hides it again. */
    void mark(UUID placement, Difference difference);
    /** Shows or hides all differences of these kinds. */
    void mark(UUID placement, Set<Mistake> mistakes, boolean marked);
    void ignore(UUID placement, Difference difference);
    /** Takes back what was ignored and compares again. */
    void forgetIgnored(UUID placement);

    /** Places a loaded schematic at the player's position. */
    void place(Loaded schematic);
    /** Reads the file again. */
    void reload(Loaded schematic);
    /** Removes the schematic from memory together with its placements. The file stays. */
    void unload(Loaded schematic);
    /** Writes a new file into the folder. Reports whether that worked. */
    void save(Loaded schematic, Path folder, String name, Consumer<Boolean> done);

    void select(UUID placement);
    void rename(UUID placement, String name);
    /** Removes the placement. The schematic stays loaded. */
    void remove(UUID placement);

    // Without a region these change the whole placement.
    void toggle(UUID placement, String region, Option option);
    void move(UUID placement, String region, BlockPos origin);
    void turn(UUID placement, String region, BlockRotation rotation, BlockMirror mirror);
    void lockAxis(UUID placement, String region, Direction.Axis axis, boolean locked);
    /** Puts one region or all of them back to where they are in the schematic. */
    void reset(UUID placement, String region);
    void enableRegions(UUID placement, boolean enabled);
}
