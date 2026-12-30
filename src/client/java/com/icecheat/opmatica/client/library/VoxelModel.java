package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;

import java.util.List;

/** The blocks of a schematic, moved so that its smallest corner is 0, 0, 0. Safe to read from any thread. */
public final class VoxelModel {

    /** Palette index of every block, ordered by y, then z, then x. */
    interface Indices {
        int at(long index);
    }

    static final class Region {
        final int x, y, z, width, height, length;
        final BlockState[] palette;
        private final Indices indices;

        Region(int x, int y, int z, int width, int height, int length, BlockState[] palette, Indices indices) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.width = width;
            this.height = height;
            this.length = length;
            this.palette = palette;
            this.indices = indices;
        }

        Region movedBy(int dx, int dy, int dz) {
            return new Region(x + dx, y + dy, z + dz, width, height, length, palette, indices);
        }

        boolean contains(int px, int py, int pz) {
            return px >= x && py >= y && pz >= z && px < x + width && py < y + height && pz < z + length;
        }

        /** Null when the position is outside the region or the palette index is invalid. */
        BlockState get(int px, int py, int pz) {
            if (!contains(px, py, pz)) return null;
            int index = indices.at(((long) (py - y) * length + (pz - z)) * width + (px - x));
            return index >= 0 && index < palette.length ? palette[index] : null;
        }
    }

    private final int width, height, length;
    /** Smallest corner before the move. */
    final int minX, minY, minZ;
    private final Region[] regions;

    VoxelModel(List<Region> source) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Region region : source) {
            minX = Math.min(minX, region.x);
            minY = Math.min(minY, region.y);
            minZ = Math.min(minZ, region.z);
            maxX = Math.max(maxX, region.x + region.width);
            maxY = Math.max(maxY, region.y + region.height);
            maxZ = Math.max(maxZ, region.z + region.length);
        }
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        width = maxX - minX;
        height = maxY - minY;
        length = maxZ - minZ;
        regions = new Region[source.size()];
        for (int i = 0; i < regions.length; i++) regions[i] = source.get(i).movedBy(-minX, -minY, -minZ);
    }

    public int width() { return width; }
    public int height() { return height; }
    public int length() { return length; }

    public boolean fitsGrid() { return (long) width * height * length <= BlockGrid.MAX_VOLUME; }

    /** Copies the blocks for viewing and editing. */
    public BlockGrid toGrid() {
        BlockGrid grid = new BlockGrid(width, height, length);
        for (int i = regions.length - 1; i >= 0; i--) {
            Region region = regions[i];
            for (int y = region.y; y < region.y + region.height; y++) {
                for (int z = region.z; z < region.z + region.length; z++) {
                    for (int x = region.x; x < region.x + region.width; x++) {
                        BlockState state = region.get(x, y, z);
                        if (state != null && !state.isAir()) grid.set(x, y, z, state);
                    }
                }
            }
        }
        return grid;
    }

    /** The block at this position, or null where the schematic has no block. */
    public BlockState get(int x, int y, int z) {
        for (Region region : regions) {
            BlockState state = region.get(x, y, z);
            if (state != null && !state.isAir()) return state;
        }
        return null;
    }
}
