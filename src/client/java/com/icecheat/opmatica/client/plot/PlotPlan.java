package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Plots seen from above, north at the top. Chosen plots beside each other are merged unless the player keeps the road
 * between them. As on the server, a crossing only belongs to the plot when all four plots around it are merged.
 */
public final class PlotPlan {
    /** Plots per side of the board. */
    public static final int SIZE = 8;
    public static final int PLOT = 32;
    /**
     * The lowest and the highest layer in which players can build. OPSUCHT tells "-63 to 320" for every plot, and
     * PlotSquared does not count the upper limit itself.
     */
    public static final int LOWEST = -63, HIGHEST = 319;
    /** Number of layers from the ground upwards. The last one stands for everything between the limits. */
    public static final List<Integer> HEIGHTS = List.of(16, 32, 64, 128, HIGHEST - LOWEST + 1);

    /** What lies in the lowest layer. */
    public enum Floor {
        GRASS(Blocks.GRASS_BLOCK), STONE(Blocks.STONE), CONCRETE(Blocks.WHITE_CONCRETE),
        /** Only the edge of the plot. */
        OUTLINE(Blocks.WHITE_CONCRETE);

        final Block block;

        Floor(Block block) { this.block = block; }
    }

    /** What the schematic shows around the chosen plots. */
    public enum Surroundings { NONE, EDGE, ROAD }

    /** Part of the board in plots or in blocks. */
    public record Area(int x, int z, int width, int length) {}

    public Floor floor = Floor.GRASS;
    public Surroundings surroundings = Surroundings.EDGE;
    /** Index in {@link #HEIGHTS}. */
    public int height = 1;
    private int ground = 64;
    private Citybuild citybuild = Citybuild.CB1;
    private Citybuild found;
    private boolean[][] plots = new boolean[SIZE][SIZE];
    /** Roads that stay although the plots on both sides are chosen: east and south of a plot. */
    private boolean[][] keptEast = new boolean[SIZE][SIZE], keptSouth = new boolean[SIZE][SIZE];

    /** Begins with a single plot in the middle. */
    public PlotPlan() { set(SIZE / 2 - 1, SIZE / 2 - 1, true); }

    // ---- Server ----------------------------------------------------------------------------------------------

    public Citybuild citybuild() { return citybuild; }
    public void setCitybuild(Citybuild citybuild) { this.citybuild = citybuild; }

    /** Changes to the server of the player. What the player chooses afterwards stays until they are on another server. */
    public void follow(Citybuild current) {
        if (current == null || current == found) return;
        found = current;
        citybuild = current;
    }

    // ---- Height ----------------------------------------------------------------------------------------------

    /** World height of the blocks that the player stands on. */
    public int ground() { return ground; }
    public void setGround(int y) { ground = Math.clamp(y, LOWEST, HIGHEST); }

    /** Whether the schematic reaches from the lowest to the highest layer. */
    public boolean isWhole() { return height == HEIGHTS.size() - 1; }

    /** World height of the lowest layer of the schematic. */
    public int bottom(PlotEdge edge) {
        return isWhole() ? LOWEST : Math.max(LOWEST, border(edge) == 0 ? ground : ground + edge.lowest());
    }

    /** World height of the highest layer of the schematic. */
    public int top() { return isWhole() ? HIGHEST : Math.min(HIGHEST, ground + HEIGHTS.get(height) - 1); }

    // ---- Shape -----------------------------------------------------------------------------------------------

    public boolean has(int x, int z) { return x >= 0 && z >= 0 && x < SIZE && z < SIZE && plots[x][z]; }

    public void set(int x, int z, boolean chosen) {
        if (plots[x][z] == chosen) return;
        plots[x][z] = chosen;
        // A plot that comes back is merged again.
        keptEast[x][z] = keptSouth[x][z] = false;
        if (x > 0) keptEast[x - 1][z] = false;
        if (z > 0) keptSouth[x][z - 1] = false;
    }

    /** Whether there are chosen plots on both sides of the road. */
    public boolean isRoadBetween(int x, int z, boolean east) { return has(x, z) && (east ? has(x + 1, z) : has(x, z + 1)); }

    public boolean isMerged(int x, int z, boolean east) {
        return isRoadBetween(x, z, east) && !(east ? keptEast : keptSouth)[x][z];
    }

    public void toggleRoad(int x, int z, boolean east) {
        boolean[][] kept = east ? keptEast : keptSouth;
        if (isRoadBetween(x, z, east)) kept[x][z] = !kept[x][z];
    }

    /** Whether the crossing south east of a plot belongs to the merged plot. */
    public boolean isCrossingMerged(int x, int z) {
        return isMerged(x, z, true) && isMerged(x, z, false) && isMerged(x, z + 1, true) && isMerged(x + 1, z, false);
    }

    public void clear() {
        plots = new boolean[SIZE][SIZE];
        keptEast = new boolean[SIZE][SIZE];
        keptSouth = new boolean[SIZE][SIZE];
    }

    /** Turns everything clockwise by 90 degrees. */
    public void rotate() {
        Area old = plotArea();
        if (old == null) return;
        boolean[][] oldPlots = plots, oldEast = keptEast, oldSouth = keptSouth;
        int left = Math.clamp(old.x() + (old.width() - old.length()) / 2, 0, SIZE - old.length());
        int top = Math.clamp(old.z() + (old.length() - old.width()) / 2, 0, SIZE - old.width());
        clear();
        for (int z = 0; z < old.length(); z++) {
            for (int x = 0; x < old.width(); x++) {
                int newX = left + old.length() - 1 - z, newZ = top + x;
                plots[newX][newZ] = oldPlots[old.x() + x][old.z() + z];
                if (oldEast[old.x() + x][old.z() + z]) keptSouth[newX][newZ] = true;
                if (oldSouth[old.x() + x][old.z() + z]) keptEast[newX - 1][newZ] = true;
            }
        }
    }

    /** The chosen plots in plots, or null when there are none. */
    private Area plotArea() {
        int minX = SIZE, minZ = SIZE, maxX = -1, maxZ = -1;
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                if (!plots[x][z]) continue;
                minX = Math.min(minX, x);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxZ = Math.max(maxZ, z);
            }
        }
        return maxX < 0 ? null : new Area(minX, minZ, maxX - minX + 1, maxZ - minZ + 1);
    }

    // ---- Blocks ----------------------------------------------------------------------------------------------

    /** Distance from one plot to the next in blocks. */
    public int step() { return PLOT + citybuild.roadWidth; }

    /** Length of the whole board in blocks. */
    public int boardLength() { return SIZE * step() - citybuild.roadWidth; }

    /** The chosen plots in blocks of the board, or null when there are none. */
    public Area area() {
        Area area = plotArea();
        if (area == null) return null;
        int road = citybuild.roadWidth;
        return new Area(area.x() * step(), area.z() * step(), area.width() * step() - road, area.length() * step() - road);
    }

    /** Whether the player can build on this block of the board. */
    public boolean contains(int blockX, int blockZ) {
        if (blockX < 0 || blockZ < 0 || blockX >= boardLength() || blockZ >= boardLength()) return false;
        int x = blockX / step(), z = blockZ / step();
        boolean roadX = blockX % step() >= PLOT, roadZ = blockZ % step() >= PLOT;
        if (roadX && roadZ) return isCrossingMerged(x, z);
        return roadX || roadZ ? isMerged(x, z, roadX) : has(x, z);
    }

    /** Number of blocks to build on in one layer. */
    public int surface() {
        int road = citybuild.roadWidth, sum = 0;
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                if (has(x, z)) sum += PLOT * PLOT;
                if (isMerged(x, z, true)) sum += PLOT * road;
                if (isMerged(x, z, false)) sum += PLOT * road;
                if (isCrossingMerged(x, z)) sum += road * road;
            }
        }
        return sum;
    }

    /**
     * The schematic with the floor and what lies around it. At least one plot has to be chosen. Its origin is one block
     * above the ground in the north west corner, so that everything meets the real plot when the player stands there.
     *
     * @param edge what the server looks like, or null when it is unknown
     */
    public SchematicDocument create(String author, PlotEdge edge) {
        int bottom = bottom(edge), border = border(edge);
        return new SchematicDocument(build(edge, bottom, top()), new BlockPos(-border, bottom - ground - 1, -border),
                new HashMap<>(), new ArrayList<>(), author, "");
    }

    /** The same blocks without the empty space above them. */
    public BlockGrid preview(PlotEdge edge) {
        return build(edge, edge == null ? ground : ground + edge.lowest(), ground + (edge == null ? 0 : edge.highest()));
    }

    /** Changes whenever {@link #preview} would look different. */
    public Object look(PlotEdge edge) {
        return Arrays.asList(citybuild, floor, surroundings, edge, Arrays.deepHashCode(plots), Arrays.deepHashCode(keptEast), Arrays.deepHashCode(keptSouth));
    }

    /** Blocks around the chosen plots that belong to the schematic. */
    private int border(PlotEdge edge) {
        return edge == null || surroundings == Surroundings.NONE ? 0 : surroundings == Surroundings.EDGE ? 1 : citybuild.roadWidth;
    }

    private BlockGrid build(PlotEdge edge, int bottom, int top) {
        Area area = area();
        int border = border(edge);
        BlockGrid grid = new BlockGrid(area.width() + 2 * border, top - bottom + 1, area.length() + 2 * border);
        BlockState block = floor.block.getDefaultState();
        int[][] sums = border == 0 ? null : sums(area, 2 * border);
        for (int z = 0; z < grid.length; z++) {
            for (int x = 0; x < grid.width; x++) {
                int boardX = area.x() - border + x, boardZ = area.z() - border + z;
                if (contains(boardX, boardZ)) {
                    if (floor != Floor.OUTLINE || isEdge(boardX, boardZ)) grid.set(x, ground - bottom, z, block);
                } else if (border > 0 && isRoad(boardX, boardZ) && isNear(sums, x + border, z + border, border)) {
                    int[] source = isNear(sums, x + border, z + border, 1) ? edgeSource(edge, boardX, boardZ) : new int[]{boardX, boardZ};
                    for (int layer = edge.lowest(); layer <= edge.highest(); layer++) {
                        int y = ground + layer - bottom;
                        if (y >= 0 && y < grid.height) grid.set(x, y, z, edge.get(source[0], layer, source[1]));
                    }
                }
            }
        }
        return grid;
    }

    private boolean isRoad(int blockX, int blockZ) {
        return Math.floorMod(blockX, step()) >= PLOT || Math.floorMod(blockZ, step()) >= PLOT;
    }

    /**
     * Which block of an unmerged plot looks like this one beside the chosen plots. Where plots are merged, the edge runs
     * straight on over the crossing, although there was no edge before.
     */
    private int[] edgeSource(PlotEdge edge, int blockX, int blockZ) {
        if (Math.floorMod(blockX, step()) < PLOT || Math.floorMod(blockZ, step()) < PLOT) return new int[]{blockX, blockZ};
        if (contains(blockX + 1, blockZ)) return edge.straight(-1, 0);
        if (contains(blockX - 1, blockZ)) return edge.straight(1, 0);
        if (contains(blockX, blockZ + 1)) return edge.straight(0, -1);
        if (contains(blockX, blockZ - 1)) return edge.straight(0, 1);
        // A corner stays a corner, but it can belong to another plot than before.
        return new int[]{contains(blockX + 1, blockZ + 1) || contains(blockX + 1, blockZ - 1) ? -1 : PLOT,
                contains(blockX + 1, blockZ + 1) || contains(blockX - 1, blockZ + 1) ? -1 : PLOT};
    }

    /** Number of chosen blocks in every rectangle that begins in the corner, with some space around the area. */
    private int[][] sums(Area area, int space) {
        int width = area.width() + 2 * space, length = area.length() + 2 * space;
        int[][] sums = new int[width + 1][length + 1];
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < length; z++) {
                int here = contains(area.x() - space + x, area.z() - space + z) ? 1 : 0;
                sums[x + 1][z + 1] = here + sums[x][z + 1] + sums[x + 1][z] - sums[x][z];
            }
        }
        return sums;
    }

    private static boolean isNear(int[][] sums, int x, int z, int distance) {
        int x0 = Math.max(0, x - distance), z0 = Math.max(0, z - distance);
        int x1 = Math.min(sums.length - 1, x + distance + 1), z1 = Math.min(sums[0].length - 1, z + distance + 1);
        return sums[x1][z1] - sums[x0][z1] - sums[x1][z0] + sums[x0][z0] > 0;
    }

    private boolean isEdge(int blockX, int blockZ) {
        for (int i = 0; i < 9; i++) {
            if (!contains(blockX + i % 3 - 1, blockZ + i / 3 - 1)) return true;
        }
        return false;
    }
}
