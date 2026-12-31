package com.icecheat.opmatica.client.view3d;

import net.minecraft.block.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Editable blocks in memory. Palette index 0 stands for "no block". Pictures may be drawn from another thread
 * while blocks change, which at worst shows a single frame with a mixture of old and new blocks.
 */
public final class BlockGrid {
    public static final long MAX_VOLUME = 48L << 20;
    private static final int MAX_PALETTE = 65535;

    public final int width, height, length;
    final char[] cells;
    /** Number of blocks per brick of 8 x 8 x 8, so that rays can cross empty space quickly. */
    final int[] bricks;
    final int brickWidth, brickLength;
    private final List<BlockState> palette = new ArrayList<>();
    private final Map<BlockState, Integer> indices = new HashMap<>();
    private volatile int version;
    /** How often every palette entry is used. May be shorter than the palette. */
    private int[] counts = new int[16];
    /** Copies this grid at the moment, otherwise null. */
    private Copying copying;

    public BlockGrid(int width, int height, int length) {
        if (width <= 0 || height <= 0 || length <= 0 || (long) width * height * length > MAX_VOLUME) {
            throw new IllegalArgumentException("Unusable size " + width + "x" + height + "x" + length);
        }
        this.width = width;
        this.height = height;
        this.length = length;
        cells = new char[width * height * length];
        brickWidth = (width + 7) >> 3;
        brickLength = (length + 7) >> 3;
        bricks = new int[brickWidth * ((height + 7) >> 3) * brickLength];
        palette.add(null);
    }

    public boolean contains(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < width && y < height && z < length;
    }

    int cell(int x, int y, int z) { return (y * length + z) * width + x; }
    int brick(int x, int y, int z) { return ((y >> 3) * brickLength + (z >> 3)) * brickWidth + (x >> 3); }

    public int index(int x, int y, int z) { return cells[cell(x, y, z)]; }

    /** The block, or null where there is none. */
    public BlockState get(int x, int y, int z) { return contains(x, y, z) ? palette.get(index(x, y, z)) : null; }

    public void set(int x, int y, int z, BlockState state) { setIndex(x, y, z, indexOf(state)); }

    public void setIndex(int x, int y, int z, int index) {
        int cell = cell(x, y, z);
        int old = cells[cell];
        if (old == index) return;
        cells[cell] = (char) index;
        if (index >= counts.length) counts = Arrays.copyOf(counts, palette.size() * 2);
        counts[old]--;
        counts[index]++;
        if (copying != null) copying.changed(cell, index);
        if (old == 0) bricks[brick(x, y, z)]++;
        else if (index == 0) bricks[brick(x, y, z)]--;
        version++;
    }

    /** Palette index of a block. Unknown blocks are added. */
    public int indexOf(BlockState state) {
        if (state == null || state.isAir()) return 0;
        return indices.computeIfAbsent(state, key -> {
            if (palette.size() > MAX_PALETTE) throw new IllegalStateException("Too many different blocks");
            palette.add(key);
            return palette.size() - 1;
        });
    }

    public List<BlockState> palette() { return palette; }

    /** Changes with every edit. */
    public int version() { return version; }

    /** How often every palette entry is used, by palette index. */
    public int[] count() {
        int[] result = Arrays.copyOf(counts, palette.size());
        result[0] = 0;
        return result;
    }

    /**
     * Makes this grid a bit more like another one of the same size, beginning with the lowest layer.
     *
     * @param indices the palette entries of the other grid as they are called here
     * @param from    where to go on, 0 in the beginning
     * @param places  looks at no more places than this
     * @param changes changes no more blocks than this
     * @return where to go on, and how many blocks have changed
     */
    public int[] approach(BlockGrid goal, int[] indices, int from, int places, int changes) {
        int cell = from, changed = 0;
        for (int end = Math.min(cells.length, from + places); cell < end; cell++) {
            int next = indices[goal.cells[cell]];
            if (cells[cell] == next) continue;
            if (changed == changes) break;
            int layer = cell / width;
            setIndex(cell % width, layer / length, layer % length, next);
            changed++;
        }
        return new int[]{cell, changed};
    }

    public int volume() { return cells.length; }

    /** Copies a part of the blocks. The part may reach beyond this grid, which adds empty space. */
    public BlockGrid part(int x0, int y0, int z0, int width, int height, int length) {
        BlockGrid part = new BlockGrid(width, height, length);
        part.palette.clear();
        part.palette.addAll(palette);
        part.indices.putAll(indices);
        part.counts = new int[palette.size()];
        int from = Math.max(0, x0), to = Math.min(this.width, x0 + width);
        for (int y = Math.max(0, y0); y < Math.min(this.height, y0 + height); y++) {
            for (int z = Math.max(0, z0); z < Math.min(this.length, z0 + length); z++) {
                int source = cell(from, y, z), target = part.cell(from - x0, y - y0, z - z0);
                for (int i = 0; i < to - from; i++) {
                    char index = cells[source + i];
                    if (index == 0) continue;
                    part.cells[target + i] = index;
                    part.counts[index]++;
                    part.bricks[part.brick(from - x0 + i, y - y0, z - z0)]++;
                }
            }
        }
        return part;
    }

    /** Tells about a place where two grids differ. Null stands for "no block". */
    public interface Difference {
        void at(int x, int y, int z, BlockState now);
    }

    /**
     * Compares this grid with an older one, block by block and also where only one of them has a place.
     *
     * @param dx where the first block of the old grid lies in this one, the same goes for {@code dy} and {@code dz}
     */
    public void compare(BlockGrid old, int dx, int dy, int dz, Difference difference) {
        int[] same = new int[palette.size()];
        for (int i = 1; i < same.length; i++) same[i] = old.indices.getOrDefault(palette.get(i), -1);
        int x0 = Math.min(0, dx), x1 = Math.max(width, dx + old.width);
        for (int y = Math.min(0, dy); y < Math.max(height, dy + old.height); y++) {
            for (int z = Math.min(0, dz); z < Math.max(length, dz + old.length); z++) {
                boolean here = y >= 0 && y < height && z >= 0 && z < length;
                boolean there = y >= dy && y < dy + old.height && z >= dz && z < dz + old.length;
                if (!here && !there) continue;
                int row = here ? cell(0, y, z) : 0, oldRow = there ? old.cell(-dx, y - dy, z - dz) : 0;
                for (int x = x0; x < x1; x++) {
                    int now = here && x >= 0 && x < width ? cells[row + x] : 0;
                    int before = there && x >= dx && x < dx + old.width ? old.cells[oldRow + x] : 0;
                    if (same[now] != before) difference.at(x, y, z, palette.get(now));
                }
            }
        }
    }

    /**
     * Copies this grid a little at a time, so that not even a big one holds up the game. Blocks may change in the
     * meantime: the finished copy is as the grid is in the moment when it is finished. Same thread as the changes.
     *
     * @param empty a new grid of the same size, which can be made on another thread
     */
    public Copying copyInto(BlockGrid empty) {
        if (empty.width != width || empty.height != height || empty.length != length) throw new IllegalArgumentException("Another size");
        return copying = new Copying(empty);
    }

    /** A second copy would stop the first one. */
    public boolean isCopying() { return copying != null; }

    /** See {@link #copyInto}. */
    public final class Copying {
        private final BlockGrid target;
        private int done;

        private Copying(BlockGrid target) { this.target = target; }

        private void changed(int cell, int index) {
            if (cell < done) target.cells[cell] = (char) index;
        }

        /** Copies some more blocks. Returns the copy as soon as it is finished, until then null. */
        public BlockGrid proceed(int blocks) {
            int count = Math.min(blocks, cells.length - done);
            System.arraycopy(cells, done, target.cells, done, count);
            done += count;
            if (done < cells.length) return null;
            stop();
            target.takeRest(BlockGrid.this);
            return target;
        }

        /** Whether another copy has begun before this one was finished. */
        public boolean isStopped() { return copying != this; }

        public void stop() {
            if (copying == this) copying = null;
        }
    }

    /** Everything except for the blocks themselves. */
    private void takeRest(BlockGrid other) {
        System.arraycopy(other.bricks, 0, bricks, 0, bricks.length);
        counts = other.counts.clone();
        palette.clear();
        palette.addAll(other.palette);
        indices.putAll(other.indices);
    }

    public BlockGrid copy() {
        BlockGrid copy = new BlockGrid(width, height, length);
        System.arraycopy(cells, 0, copy.cells, 0, cells.length);
        copy.takeRest(this);
        return copy;
    }
}
