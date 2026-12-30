package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.block.BlockState;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.light.ChunkLightProvider;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * Sky light and block light of one chunk of a schematic, by Minecraft's own rules. A server sends these numbers together
 * with a chunk. Works on any thread.
 */
final class ChunkLight {
    /** Light reaches no further than this. */
    static final int REACH = 15;
    private static final int SIZE = 16 + 2 * REACH;
    private static final Direction[] DIRECTIONS = Direction.values();

    private final List<BlockState> palette;
    private final char[] cells;
    private final int height;
    private final byte[] sky, block;

    /** Lowest section that has light of its own. */
    private final int firstSection, sections;

    /**
     * @param x           west edge of the chunk inside the grid
     * @param z           north edge of the chunk inside the grid
     * @param palette     all blocks of the grid without the empty one. A copy, because blocks may be added while this runs.
     * @param worldY      height in the world of the lowest layer of the grid
     * @param worldBottom lowest section that the light of the world covers
     * @param worldTop    highest section that the light of the world covers
     */
    ChunkLight(BlockGrid grid, List<BlockState> palette, int x, int z, int worldY, int worldBottom, int worldTop) {
        firstSection = Math.max(worldBottom, Math.floorDiv(worldY - REACH, 16));
        sections = Math.min(worldTop, Math.floorDiv(worldY + grid.height + REACH, 16)) - firstSection + 1;
        height = sections * 16;
        this.palette = palette;
        cells = new char[SIZE * SIZE * height];
        sky = new byte[cells.length];
        block = new byte[cells.length];
        int shift = firstSection * 16 - worldY;
        for (int cy = 0; cy < height; cy++) {
            for (int cz = 0; cz < SIZE; cz++) {
                for (int cx = 0; cx < SIZE; cx++) {
                    int gx = x + cx - REACH, gy = cy + shift, gz = z + cz - REACH;
                    if (!grid.contains(gx, gy, gz)) continue;
                    int index = grid.index(gx, gy, gz);
                    if (index <= palette.size()) cells[cell(cx, cy, cz)] = (char) index;
                }
            }
        }
        lightSky();
        lightBlocks();
    }

    private static int cell(int x, int y, int z) { return (y * SIZE + z) * SIZE + x; }

    private BlockState state(int cell) { return cells[cell] == 0 ? null : palette.get(cells[cell] - 1); }
    private static int opacity(BlockState state) { return state == null ? 0 : state.getOpacity(); }

    /** True when two neighbours close the gap between them completely, for example two stairs. */
    private static boolean closed(BlockState from, BlockState to, Direction direction) {
        if (from == null && to == null) return false;
        return VoxelShapes.unionCoversFullCube(
                from == null ? VoxelShapes.empty() : ChunkLightProvider.getOpaqueShape(from, direction),
                to == null ? VoxelShapes.empty() : ChunkLightProvider.getOpaqueShape(to, direction.getOpposite()));
    }

    private void lightSky() {
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                BlockState above = null;
                for (int y = height - 1; y >= 0; y--) {
                    int cell = cell(x, y, z);
                    BlockState here = state(cell);
                    if (opacity(here) != 0 || closed(above, here, Direction.DOWN)) break;
                    sky[cell] = REACH;
                    above = here;
                }
            }
        }
        IntArrayList start = new IntArrayList();
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int cell = cell(x, y, z);
                    if (sky[cell] != REACH) continue;
                    for (Direction direction : DIRECTIONS) {
                        int next = neighbor(x, y, z, direction);
                        if (next < 0 || sky[next] == REACH) continue;
                        start.add(cell);
                        break;
                    }
                }
            }
        }
        IntArrayList[] levels = levels();
        levels[REACH] = start;
        spread(sky, levels);
    }

    private void lightBlocks() {
        IntArrayList[] levels = levels();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] == 0) continue;
            int light = state(i).getLuminance();
            if (light == 0) continue;
            block[i] = (byte) light;
            levels[light].add(i);
        }
        spread(block, levels);
    }

    private static IntArrayList[] levels() {
        IntArrayList[] levels = new IntArrayList[REACH + 1];
        Arrays.setAll(levels, i -> new IntArrayList());
        return levels;
    }

    private int neighbor(int x, int y, int z, Direction direction) {
        int nx = x + direction.getOffsetX(), ny = y + direction.getOffsetY(), nz = z + direction.getOffsetZ();
        return nx < 0 || ny < 0 || nz < 0 || nx >= SIZE || ny >= height || nz >= SIZE ? -1 : cell(nx, ny, nz);
    }

    /** Lets the light flow on from the given cells, the brightest first. */
    private void spread(byte[] light, IntArrayList[] levels) {
        for (int level = REACH; level > 1; level--) {
            IntArrayList from = levels[level];
            for (int i = 0; i < from.size(); i++) {
                int cell = from.getInt(i);
                if (light[cell] != level) continue;
                int x = cell % SIZE, z = cell / SIZE % SIZE, y = cell / (SIZE * SIZE);
                BlockState here = state(cell);
                for (Direction direction : DIRECTIONS) {
                    int next = neighbor(x, y, z, direction);
                    if (next < 0 || light[next] >= level - 1) continue;
                    BlockState there = state(next);
                    int left = level - Math.max(1, opacity(there));
                    if (left <= light[next] || closed(here, there, direction)) continue;
                    light[next] = (byte) left;
                    levels[left].add(next);
                }
            }
        }
    }

    /** Light in the chunk itself, for x and z from 0 to 15. */
    int sky(int x, int worldY, int z) { return sky[cell(x + REACH, worldY - firstSection * 16, z + REACH)]; }
    int block(int x, int worldY, int z) { return block[cell(x + REACH, worldY - firstSection * 16, z + REACH)]; }

    /** Writes the light in the format of Minecraft's chunk packet. */
    void write(PacketByteBuf buf, int worldBottom) {
        BitSet skySections = new BitSet(), blockSections = new BitSet();
        List<byte[]> skyData = new ArrayList<>(), blockData = new ArrayList<>();
        for (int i = 0; i < sections; i++) {
            int number = firstSection + i - worldBottom;
            skySections.set(number);
            skyData.add(section(sky, i));
            byte[] blocks = section(block, i);
            boolean dark = true;
            for (byte value : blocks) dark &= value == 0;
            if (dark) continue;
            blockSections.set(number);
            blockData.add(blocks);
        }
        write(buf, skySections, blockSections, skyData, blockData);
    }

    /** For a chunk that no block can shade. */
    static void writeNone(PacketByteBuf buf) { write(buf, new BitSet(), new BitSet(), List.of(), List.of()); }

    private static void write(PacketByteBuf buf, BitSet sky, BitSet block, List<byte[]> skyData, List<byte[]> blockData) {
        buf.writeBitSet(sky);
        buf.writeBitSet(block);
        buf.writeBitSet(new BitSet());
        buf.writeBitSet(new BitSet());
        buf.writeCollection(skyData, PacketCodecs.byteArray(ChunkNibbleArray.BYTES_LENGTH));
        buf.writeCollection(blockData, PacketCodecs.byteArray(ChunkNibbleArray.BYTES_LENGTH));
    }

    private static byte[] section(byte[] light, int section) {
        ChunkNibbleArray result = new ChunkNibbleArray();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    result.set(x, y, z, light[cell(x + REACH, section * 16 + y, z + REACH)]);
                }
            }
        }
        return result.asByteArray();
    }
}
