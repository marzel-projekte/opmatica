package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How the edge of a plot and the road around it look on one citybuild server. Everything repeats from plot to plot, so
 * a copy of several plots shows what belongs to the server and what a single player has built.
 */
public final class PlotEdge {
    private static final int PLOT = PlotPlan.PLOT;
    /** Layers below and above the ground that are kept. */
    private static final int BELOW = 3, ABOVE = 12;
    /** Layers above the ground that are used to find the edge. */
    private static final int LOOK_BELOW = 1, LOOK_ABOVE = 3;
    private static final double MIN_SCORE = 0.08, MAX_SECOND = 0.75;

    private final int step;
    private final int lowest, highest;
    /** By layer from {@code -BELOW}, then z, then x. The plot begins at 0, 0 and the road behind it. */
    private final BlockState[] cells;
    /** Where the edge on each side of a plot looks the way it does most of the time. */
    private final int west, east, north, south;

    private PlotEdge(int step, BlockState[] cells) {
        this.step = step;
        this.cells = cells;
        int low = 0, high = 0;
        for (int z = 0; z < step; z++) {
            for (int x = 0; x < step; x++) {
                if (x < PLOT && z < PLOT) continue;
                int top = ABOVE;
                while (top > -BELOW && get(x, top, z) == null) top--;
                low = Math.min(low, top);
                high = Math.max(high, top);
            }
        }
        lowest = low;
        highest = high;
        west = usualSpot(-1, true);
        east = usualSpot(PLOT, true);
        north = usualSpot(-1, false);
        south = usualSpot(PLOT, false);
    }

    /** Lowest and highest layer that can be seen, where 0 is the ground of the plot. */
    public int lowest() { return lowest; }
    public int highest() { return highest; }

    /** Position on the straight edge beside a plot, away from single decorations. The direction leads out of the plot. */
    int[] straight(int directionX, int directionZ) {
        if (directionX != 0) return directionX < 0 ? new int[]{-1, west} : new int[]{PLOT, east};
        return directionZ < 0 ? new int[]{north, -1} : new int[]{south, PLOT};
    }

    private int usualSpot(int line, boolean alongZ) {
        Map<List<BlockState>, Integer> counts = new HashMap<>();
        int best = 0, most = 0;
        for (int i = 0; i < PLOT; i++) {
            List<BlockState> column = new ArrayList<>();
            for (int layer = -BELOW; layer <= ABOVE; layer++) column.add(alongZ ? get(line, layer, i) : get(i, layer, line));
            int count = counts.merge(column, 1, Integer::sum);
            if (count > most) {
                most = count;
                best = i;
            }
        }
        return best;
    }

    /** The block, or null where there is none. The position is on the board and may lie outside of it. */
    public BlockState get(int blockX, int layer, int blockZ) {
        if (layer < -BELOW || layer > ABOVE) return null;
        return cells[((layer + BELOW) * step + Math.floorMod(blockZ, step)) * step + Math.floorMod(blockX, step)];
    }

    // ---- Recognising -----------------------------------------------------------------------------------------

    /**
     * Finds the plots in a copy of the world. It needs no hint where they are, only the width of the road.
     *
     * @return null when no regular edge can be found
     */
    static PlotEdge find(BlockGrid world, int roadWidth) {
        int step = PLOT + roadWidth;
        if (world.width < step || world.length < step) return null;
        int[] tops = new int[world.width * world.length], heights = new int[world.height];
        for (int z = 0; z < world.length; z++) {
            for (int x = 0; x < world.width; x++) {
                int top = world.height - 1;
                while (top >= 0 && world.index(x, top, z) == 0) top--;
                // An empty column has not been loaded.
                tops[z * world.width + x] = top;
                if (top >= 0) heights[top]++;
            }
        }
        int[] usual = new int[step * step * world.height];
        int[] samples = new int[(world.width / step + 1) * (world.length / step + 1)];
        for (int z = 0; z < step; z++) {
            for (int x = 0; x < step; x++) {
                for (int y = 0; y < world.height; y++) {
                    int count = 0;
                    for (int wz = z; wz < world.length; wz += step) {
                        for (int wx = x; wx < world.width; wx += step) {
                            if (tops[wz * world.width + wx] >= 0) samples[count++] = world.index(wx, y, wz);
                        }
                    }
                    if (count == 0) return null;
                    usual[(y * step + z) * step + x] = mostFrequent(samples, count);
                }
            }
        }
        int ground = indexOfMost(heights);
        int left = findEdge(usual, step, ground, world.height, true), front = findEdge(usual, step, ground, world.height, false);
        if (left < 0 || front < 0) return null;

        // Roads can lie higher than plots, so the ground is measured again on the plot alone.
        Arrays.fill(heights, 0);
        for (int z = 0; z < PLOT; z++) {
            for (int x = 0; x < PLOT; x++) {
                int column = (front + z) % step * step + (left + x) % step, top = world.height - 1;
                while (top > 0 && usual[top * step * step + column] == 0) top--;
                heights[top]++;
            }
        }
        ground = indexOfMost(heights);
        BlockState[] cells = new BlockState[(BELOW + ABOVE + 1) * step * step];
        for (int layer = -BELOW; layer <= ABOVE; layer++) {
            int y = ground + layer;
            if (y < 0 || y >= world.height) continue;
            for (int z = 0; z < step; z++) {
                for (int x = 0; x < step; x++) {
                    int block = usual[(y * step + (front + z) % step) * step + (left + x) % step];
                    cells[((layer + BELOW) * step + z) * step + x] = world.palette().get(block);
                }
            }
        }
        return new PlotEdge(step, cells);
    }

    /**
     * Where the plot begins on one axis. The blocks change there and once more 32 blocks later, and the lines just
     * outside look the same over their whole length.
     */
    private static int findEdge(int[] usual, int step, int ground, int height, boolean alongX) {
        double[] same = new double[step], changes = new double[step];
        int[][] columns = new int[step][step];
        for (int line = 0; line < step; line++) {
            for (int i = 0; i < step; i++) {
                int column = alongX ? i * step + line : line * step + i, hash = 1;
                for (int y = Math.max(0, ground - LOOK_BELOW); y <= Math.min(height - 1, ground + LOOK_ABOVE); y++) {
                    hash = hash * 65599 + usual[y * step * step + column];
                }
                columns[line][i] = hash;
            }
        }
        for (int line = 0; line < step; line++) {
            Map<Integer, Integer> counts = new HashMap<>();
            int before = Math.floorMod(line - 1, step);
            for (int i = 0; i < step; i++) {
                counts.merge(columns[line][i], 1, Integer::sum);
                if (columns[line][i] != columns[before][i]) changes[line]++;
            }
            same[line] = counts.values().stream().mapToInt(count -> count).max().orElse(0) / (double) step;
            changes[line] /= step;
        }
        int best = -1;
        double bestScore = 0, second = 0;
        for (int line = 0; line < step; line++) {
            int end = (line + PLOT) % step;
            double score = Math.min(changes[line], changes[end]) * same[Math.floorMod(line - 1, step)] * same[end];
            if (score > bestScore) {
                second = bestScore;
                bestScore = score;
                best = line;
            } else second = Math.max(second, score);
        }
        return bestScore < MIN_SCORE || second > bestScore * MAX_SECOND ? -1 : best;
    }

    private static int mostFrequent(int[] values, int count) {
        int best = values[0], most = 0;
        for (int i = 0; i < count && most <= count / 2; i++) {
            int same = 0;
            for (int j = i; j < count; j++) if (values[j] == values[i]) same++;
            if (same > most) {
                most = same;
                best = values[i];
            }
        }
        return best;
    }

    private static int indexOfMost(int[] counts) {
        int best = 0;
        for (int i = 1; i < counts.length; i++) if (counts[i] > counts[best]) best = i;
        return best;
    }
}
