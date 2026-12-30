package com.icecheat.opmatica.client.progress;

import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import net.minecraft.block.CarpetBlock;

import java.util.Arrays;

/**
 * The blocks below the carpets of a map, and the row beside it that only shades it. Nobody sees them on the map and any
 * block will do, so they do not count. Main thread only.
 */
final class MapFloor {
    /** Blocks along each side of a map. */
    private static final int MAP = 128;
    /** Every how many blocks a column is looked at to recognise a map. Prime, so that patterns hardly matter. */
    private static final int SAMPLE = 13;
    private static final int UNKNOWN = -1, NO_CARPET = -2;

    private final LitematicaBlockStateContainer blocks;
    private final int sizeX, sizeY, sizeZ;
    /** Height of the highest carpet in each column. Looked up when needed, because a large map would hold up the game. */
    private final int[] carpets;
    /** The row beside the map, or -1. */
    private final int rowX, rowZ;

    /** Null when the schematic is not a map made of carpets: at least one map in size, with carpets in a quarter of the columns. */
    static MapFloor of(LitematicaBlockStateContainer blocks) {
        if (blocks.getSize().getX() < MAP || blocks.getSize().getZ() < MAP) return null;
        MapFloor floor = new MapFloor(blocks);
        return floor.isMap() ? floor : null;
    }

    private MapFloor(LitematicaBlockStateContainer blocks) {
        this.blocks = blocks;
        sizeX = blocks.getSize().getX();
        sizeY = blocks.getSize().getY();
        sizeZ = blocks.getSize().getZ();
        carpets = new int[sizeX * sizeZ];
        Arrays.fill(carpets, UNKNOWN);
        rowX = sizeX % MAP != 1 ? -1 : isBare(0, 0, 0, 1) ? 0 : isBare(sizeX - 1, 0, 0, 1) ? sizeX - 1 : -1;
        rowZ = sizeZ % MAP != 1 ? -1 : isBare(0, 0, 1, 0) ? 0 : isBare(0, sizeZ - 1, 1, 0) ? sizeZ - 1 : -1;
    }

    private boolean isMap() {
        int found = 0, looked = 0;
        for (int z = 0; z < sizeZ; z += SAMPLE) {
            for (int x = 0; x < sizeX; x += SAMPLE) {
                looked++;
                if (carpet(x, z) >= 0) found++;
            }
        }
        return found * 4 >= looked;
    }

    /** Whether a whole row has no carpets. */
    private boolean isBare(int x, int z, int stepX, int stepZ) {
        for (; x < sizeX && z < sizeZ; x += stepX, z += stepZ) if (carpet(x, z) >= 0) return false;
        return true;
    }

    boolean contains(int x, int y, int z) { return x == rowX || z == rowZ || y < carpet(x, z); }

    private int carpet(int x, int z) {
        int index = z * sizeX + x;
        if (carpets[index] == UNKNOWN) {
            int y = sizeY - 1;
            while (y >= 0 && !(blocks.get(x, y, z).getBlock() instanceof CarpetBlock)) y--;
            carpets[index] = y < 0 ? NO_CARPET : y;
        }
        return carpets[index];
    }
}
