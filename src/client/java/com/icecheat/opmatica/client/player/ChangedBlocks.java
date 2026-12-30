package com.icecheat.opmatica.client.player;

import it.unimi.dsi.fastutil.longs.Long2ObjectArrayMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;

/**
 * Blocks that have changed, in cubes of 16 blocks. Tools change millions of blocks at once and look at the neighbours of
 * each one. Those mostly lie in the same cube, so this is much faster than one large table.
 */
final class ChangedBlocks {
    private static final int CELLS = 16 * 16 * 16;

    private final Long2ObjectMap<BlockState[]> cubes = new Long2ObjectOpenHashMap<>();
    /** The cube that was used last, or null when nothing has changed there. */
    private BlockState[] lastCube;
    private long lastKey = Long.MIN_VALUE;
    private int size;

    int size() { return size; }

    /** @return null when the block has not changed */
    BlockState get(BlockPos pos) {
        if (size == 0) return null;
        BlockState[] cube = cube(pos);
        return cube == null ? null : cube[cell(pos)];
    }

    void put(BlockPos pos, BlockState state) {
        BlockState[] cube = cube(pos);
        if (cube == null) {
            cube = new BlockState[CELLS];
            cubes.put(lastKey, cube);
            lastCube = cube;
        }
        int cell = cell(pos);
        if (cube[cell] == null) size++;
        cube[cell] = state;
    }

    /** All changes by packed position. Made for going through them: neighbours come together, but looking one up is slow. */
    Long2ObjectMap<BlockState> toMap() {
        long[] places = new long[size];
        Object[] states = new Object[size];
        int count = 0;
        for (Long2ObjectMap.Entry<BlockState[]> entry : cubes.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            int x = ChunkSectionPos.unpackX(key) << 4, y = ChunkSectionPos.unpackY(key) << 4, z = ChunkSectionPos.unpackZ(key) << 4;
            BlockState[] cube = entry.getValue();
            for (int cell = 0; cell < CELLS; cell++) {
                if (cube[cell] == null) continue;
                places[count] = BlockPos.asLong(x + (cell & 15), y + (cell >> 8), z + (cell >> 4 & 15));
                states[count++] = cube[cell];
            }
        }
        return new Long2ObjectArrayMap<>(places, states);
    }

    private BlockState[] cube(BlockPos pos) {
        long key = ChunkSectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if (key != lastKey) {
            lastKey = key;
            lastCube = cubes.get(key);
        }
        return lastCube;
    }

    private static int cell(BlockPos pos) { return (pos.getY() & 15) << 8 | (pos.getZ() & 15) << 4 | pos.getX() & 15; }
}
