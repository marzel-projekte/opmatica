package com.icecheat.opmatica.client.mapart;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Stacks the blocks so that a map shows the wanted tones. Ported from MapartCraft's {@code nbt.jsworker}
 * (https://github.com/rebane2001/mapartcraft, GPL-3.0). North is z = 0, where one additional row of blocks gives the
 * first row of the picture something to be compared with.
 */
public final class MapartBuilder {
    private final MapartConverter.Result map;
    private final List<MapartPalette.Entry> entries;
    private final int[] selection;
    private final Staircase staircase;
    private final Support support;
    /** Height of the visible block and number of blocks below it by column and row. */
    private final int[][] heights;
    private final byte[][] supports;

    private int height;
    private long supportCount;

    private MapartBuilder(MapartConverter.Result map, List<MapartPalette.Entry> entries, int[] selection, Staircase staircase, Support support) {
        this.map = map;
        this.entries = entries;
        this.selection = selection;
        this.staircase = staircase;
        this.support = support;
        heights = new int[map.width()][map.height() + 1];
        supports = new byte[map.width()][map.height() + 1];
    }

    /** Calculates all positions. Returns null when cancelled. */
    public static MapartBuilder plan(MapartConverter.Result map, List<MapartPalette.Entry> entries, int[] selection, Staircase staircase,
                                     Support support, BooleanSupplier cancelled) {
        MapartBuilder builder = new MapartBuilder(map, entries, selection, staircase, support);
        for (int x = 0; x < map.width(); x++) {
            if (cancelled.getAsBoolean()) return null;
            builder.planColumn(x);
        }
        builder.moveToGround();
        return builder;
    }

    public int width() { return map.width(); }
    public int height() { return height; }
    public int length() { return map.height() + 1; }
    /** Blocks that are not part of the picture: the row in the north and everything below other blocks. */
    public long supportCount() { return supportCount; }
    public long blockCount() { return (long) map.width() * map.height() + supportCount; }
    public boolean fits() { return (long) width() * height() * length() <= BlockGrid.MAX_VOLUME; }

    /** Returns null when cancelled. */
    public BlockGrid build(BlockState supportBlock, BooleanSupplier cancelled) {
        BlockGrid grid = new BlockGrid(width(), height(), length());
        int below = grid.indexOf(supportBlock);
        int[] blocks = new int[entries.size()];
        for (int i = 0; i < blocks.length; i++) {
            if (map.counts()[i] > 0) blocks[i] = grid.indexOf(entries.get(i).choices().get(selection[i]).state());
        }
        for (int x = 0; x < width(); x++) {
            if (cancelled.getAsBoolean()) return null;
            for (int z = 0; z < length(); z++) {
                int y = heights[x][z];
                grid.setIndex(x, y, z, z == 0 ? below : blocks[map.colors()[(z - 1) * map.width() + x]]);
                for (int i = 1; i <= supports[x][z]; i++) grid.setIndex(x, y - i, z, below);
            }
        }
        return grid;
    }

    // ---- Columns from north to south -------------------------------------------------------------------------

    private Tone tone(int x, int z) { return Tone.values()[map.tones()[(z - 1) * map.width() + x]]; }

    private boolean needsSupport(int x, int z) {
        int entry = map.colors()[(z - 1) * map.width() + x];
        return entries.get(entry).choices().get(selection[entry]).needsSupport();
    }

    private void planColumn(int x) {
        int[] y = heights[x];
        int last = map.height();
        for (int z = 1; z <= last; z++) {
            y[z] = y[z - 1] + switch (tone(x, z)) {
                case DARK -> -1;
                case NORMAL -> 0;
                case LIGHT -> 1;
            };
        }
        for (int z = 0; z <= last; z++) supports[x][z] = (byte) supportsBelow(x, z, last);
        if (staircase == Staircase.VALLEY) lowerValleys(x, last);
        if (staircase == Staircase.CLASSIC) lower(x, 0, last + 1, lowest(x, 0, last + 1));
    }

    /** Number of blocks below the visible one. They also have to carry the higher end of a step beside them. */
    private int supportsBelow(int x, int z, int last) {
        boolean own = z > 0 && needsSupport(x, z);
        switch (support) {
            case NONE: return 0;
            case NEEDED: return own ? 1 : 0;
            case ALL:
                boolean light = z > 0 && tone(x, z) == Tone.LIGHT, level = z > 0 && tone(x, z) == Tone.NORMAL;
                boolean northNeeds = z > 1 && needsSupport(x, z - 1);
                boolean southDark = z < last && tone(x, z + 1) == Tone.DARK, southLevel = z < last && tone(x, z + 1) == Tone.NORMAL;
                boolean southNeeds = z < last && needsSupport(x, z + 1);
                if (southDark && southNeeds || light && northNeeds) return 2;
                return light || southDark || own || southLevel && southNeeds || level && northNeeds ? 1 : 0;
            default:
                return z > 0 && tone(x, z) == Tone.LIGHT || z < last && tone(x, z + 1) == Tone.DARK ? 2 : 1;
        }
    }

    private int lowest(int x, int from, int to) {
        int lowest = Integer.MAX_VALUE;
        for (int z = from; z < to; z++) lowest = Math.min(lowest, heights[x][z] - supports[x][z]);
        return lowest;
    }

    private void lower(int x, int from, int to, int amount) {
        for (int z = from; z < to; z++) heights[x][z] -= amount;
    }

    /** Lowers everything between two hilltops to the ground, and the hilltops as far as both sides allow. */
    private void lowerValleys(int x, int last) {
        int[] y = heights[x];
        record Hilltop(int from, int to) {}
        List<Hilltop> hilltops = new ArrayList<>();
        hilltops.add(new Hilltop(0, 0));
        boolean ascending = false;
        int start = 0;
        for (int z = 1; z <= last; z++) {
            if (ascending && y[z] < y[z - 1]) {
                ascending = false;
                hilltops.add(new Hilltop(start, z));
            } else if (y[z] > y[z - 1]) {
                ascending = true;
                start = z;
            }
        }
        hilltops.add(new Hilltop(last + 1, last + 1));
        int before = Integer.MAX_VALUE;
        for (int i = 0; i + 1 < hilltops.size(); i++) {
            Hilltop hilltop = hilltops.get(i);
            int valleyEnd = hilltops.get(i + 1).from();
            int amount = lowest(x, hilltop.to(), valleyEnd);
            lower(x, hilltop.to(), valleyEnd, amount);
            lower(x, hilltop.from(), hilltop.to(), Math.min(before, amount));
            before = amount;
        }
    }

    private void moveToGround() {
        int lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE;
        for (int x = 0; x < width(); x++) {
            lowest = Math.min(lowest, lowest(x, 0, length()));
            for (int z = 0; z < length(); z++) {
                highest = Math.max(highest, heights[x][z]);
                supportCount += supports[x][z];
            }
        }
        supportCount += width();
        for (int x = 0; x < width(); x++) lower(x, 0, length(), lowest);
        height = highest - lowest + 1;
    }
}
