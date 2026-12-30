package com.icecheat.opmatica.client.plot;

import net.minecraft.block.Block;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Merged plots in the world, found from one of them by looking at the roads around it. Plots are counted like
 * PlotSquared does. As there, a crossing only belongs to the plot when all four plots around it are merged.
 */
final class PlotShape {
    private static final int PLOT = PlotPlan.PLOT;
    /** More than fits into a schematic, so that a mistake cannot go on forever. */
    static final int MAX_PLOTS = 256;

    /** Number of a plot. */
    record Id(int x, int z) {
        Id east() { return new Id(x + 1, z); }
        Id south() { return new Id(x, z + 1); }
    }

    /** The road to the east or to the south of a plot. */
    record Road(Id plot, boolean east) {
        Id behind() { return east ? plot.east() : plot.south(); }
    }

    /** Blocks in the world, the last ones included. */
    record Area(int minX, int minZ, int maxX, int maxZ) {
        Area grow(int blocks) { return new Area(minX - blocks, minZ - blocks, maxX + blocks, maxZ + blocks); }
        Area with(Area other) {
            return new Area(Math.min(minX, other.minX), Math.min(minZ, other.minZ), Math.max(maxX, other.maxX), Math.max(maxZ, other.maxZ));
        }
    }

    /** The block that runs along a plot on the outside, and its height. Merged plots all have the same one. */
    record Edge(Block block, int y) {}

    /** Looks at the world. */
    interface Roads {
        /**
         * Whether there is a road, or null while the player has not seen all of it.
         *
         * @param own the edge of the plots that are looked for, or null when it is not known yet
         */
        Boolean isThere(Road road, Edge own);
        /** The edge beside the plot of the road or the one behind it, or null when there is none for sure. */
        Edge edge(Road road, boolean behind);
    }

    private final int roadWidth;
    private final Set<Id> plots = new HashSet<>();
    private final Set<Road> merged = new HashSet<>();
    private final List<Road> unseen = new ArrayList<>();

    /** @param known plots that belong to it for sure */
    PlotShape(int roadWidth, List<Id> known, Roads roads) {
        this.roadWidth = roadWidth;
        find(known, roads, null);
        Map<Edge, Integer> edges = new HashMap<>();
        for (Id plot : plots) {
            Edge edge = edge(plot, roads);
            if (edge != null) edges.merge(edge, 1, Integer::sum);
        }
        if (edges.isEmpty()) return;
        // Somebody may have built over a road, and then plots of others are in there as well. They have another edge.
        Edge own = Collections.max(edges.entrySet(), Map.Entry.comparingByValue()).getKey();
        plots.clear();
        merged.clear();
        unseen.clear();
        find(known, roads, own);
        merged.removeIf(road -> !plots.contains(road.plot) || !plots.contains(road.behind()));
    }

    private static List<Road> around(Id plot) {
        return List.of(new Road(plot, true), new Road(plot, false), new Road(new Id(plot.x - 1, plot.z), true), new Road(new Id(plot.x, plot.z - 1), false));
    }

    private static Edge edge(Id plot, Roads roads) {
        return around(plot).stream().map(road -> roads.edge(road, !road.plot.equals(plot))).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private void find(List<Id> known, Roads roads, Edge own) {
        Deque<Id> waiting = new ArrayDeque<>(known);
        Set<Road> looked = new HashSet<>();
        while (!waiting.isEmpty() && plots.size() < MAX_PLOTS) {
            Id plot = waiting.poll();
            if (plots.contains(plot)) continue;
            Edge edge = own == null || known.contains(plot) ? null : edge(plot, roads);
            if (edge != null && !edge.equals(own)) continue;
            plots.add(plot);
            for (Road road : around(plot)) {
                if (!looked.add(road)) continue;
                Boolean there = roads.isThere(road, own);
                if (there == null) unseen.add(road);
                else if (!there) {
                    merged.add(road);
                    waiting.add(road.plot);
                    waiting.add(road.behind());
                }
            }
        }
    }

    int size() { return plots.size(); }
    /** Whether {@link #touches} is the same everywhere. */
    boolean covers(PlotShape other) { return plots.equals(other.plots); }
    /** Roads that may be missing because the player has not seen them yet. */
    List<Road> unseen() { return unseen; }

    private static int step(int roadWidth) { return PLOT + roadWidth; }

    /** Where the first plot begins. PlotSquared puts the smaller half of the road in front of it. */
    private static int first(int roadWidth) { return roadWidth == 0 ? 0 : (roadWidth - 1) / 2 + 1; }

    /** The plot with this block, or null on a road. */
    static Id at(int roadWidth, int blockX, int blockZ) {
        int step = step(roadWidth), x = blockX - first(roadWidth), z = blockZ - first(roadWidth);
        return Math.floorMod(x, step) < PLOT && Math.floorMod(z, step) < PLOT ? new Id(Math.floorDiv(x, step) + 1, Math.floorDiv(z, step) + 1) : null;
    }

    static Area area(int roadWidth, Id plot) {
        int x = (plot.x - 1) * step(roadWidth) + first(roadWidth), z = (plot.z - 1) * step(roadWidth) + first(roadWidth);
        return new Area(x, z, x + PLOT - 1, z + PLOT - 1);
    }

    static Area area(int roadWidth, Road road) {
        Area plot = area(roadWidth, road.plot);
        return road.east ? new Area(plot.maxX + 1, plot.minZ, plot.maxX + roadWidth, plot.maxZ) : new Area(plot.minX, plot.maxZ + 1, plot.maxX, plot.maxZ + roadWidth);
    }

    boolean contains(int blockX, int blockZ) {
        int step = step(roadWidth), x = blockX - first(roadWidth), z = blockZ - first(roadWidth);
        Id plot = new Id(Math.floorDiv(x, step) + 1, Math.floorDiv(z, step) + 1);
        boolean roadX = Math.floorMod(x, step) >= PLOT, roadZ = Math.floorMod(z, step) >= PLOT;
        if (!roadX && !roadZ) return plots.contains(plot);
        Road east = new Road(plot, true), south = new Road(plot, false);
        if (roadX && roadZ) return merged.contains(east) && merged.contains(south) && merged.contains(new Road(plot.south(), true)) && merged.contains(new Road(plot.east(), false));
        return merged.contains(roadX ? east : south);
    }

    /** Whether the block belongs to the plot or to a road around it, which ends at the plots behind. */
    boolean touches(int blockX, int blockZ) {
        int step = step(roadWidth), x = blockX - first(roadWidth), z = blockZ - first(roadWidth);
        Id plot = new Id(Math.floorDiv(x, step) + 1, Math.floorDiv(z, step) + 1);
        boolean roadX = Math.floorMod(x, step) >= PLOT, roadZ = Math.floorMod(z, step) >= PLOT;
        return plots.contains(plot) || roadX && plots.contains(plot.east()) || roadZ && plots.contains(plot.south())
                || roadX && roadZ && plots.contains(plot.east().south());
    }

    /** Everything that belongs to the plot, in pieces. A crossing only touches what is in here. */
    List<Area> pieces() {
        List<Area> pieces = new ArrayList<>();
        for (Id plot : plots) pieces.add(area(roadWidth, plot));
        for (Road road : merged) pieces.add(area(roadWidth, road));
        return pieces;
    }

    /** The smallest rectangle around all of it. */
    Area bounds() { return pieces().stream().reduce(Area::with).orElseThrow(); }
}
