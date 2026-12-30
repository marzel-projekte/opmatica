package com.icecheat.opmatica.client.library;

import com.mojang.serialization.Dynamic;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.HorizontalConnectingBlock;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.datafixer.fix.BlockStateFlattening;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtOps;
import net.minecraft.state.property.BooleanProperty;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads the numeric blocks of old MCEdit files with the table that Minecraft uses for its own old worlds. */
final class LegacyBlocks {
    /** Data version whose block names the table returns. */
    private static final int TABLE_VERSION = 1450;
    private static final BooleanProperty[] SIDES = {HorizontalConnectingBlock.NORTH, HorizontalConnectingBlock.EAST,
            HorizontalConnectingBlock.SOUTH, HorizontalConnectingBlock.WEST};
    private static final int[][] STEPS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

    static VoxelModel.Region region(NbtCompound root) throws IOException {
        int width = SchematicReader.unsigned(root, "Width"), height = SchematicReader.unsigned(root, "Height");
        int length = SchematicReader.unsigned(root, "Length");
        int volume = SchematicReader.volume(width, height, length);
        byte[] ids = root.getByteArray("Blocks").orElse(new byte[0]), data = root.getByteArray("Data").orElse(new byte[0]);
        // Ids above 255 keep their upper half in an array with two entries per byte.
        byte[] upper = root.getByteArray("AddBlocks").orElse(new byte[0]);
        if (ids.length < volume || data.length < volume) throw new IOException("Incomplete block data");

        BlockState[] table = new BlockState[1 << 16];
        List<BlockState> palette = new ArrayList<>();
        Map<BlockState, Integer> known = new HashMap<>();
        int[] indices = new int[volume];
        for (int i = 0; i < volume; i++) {
            int id = ids[i] & 0xFF;
            if (i >> 1 < upper.length) id |= (upper[i >> 1] >> ((i & 1) == 0 ? 0 : 4) & 0xF) << 8;
            int key = id << 4 | data[i] & 0xF;
            if (table[key] == null) table[key] = state(key);
            indices[i] = known.computeIfAbsent(table[key], state -> add(palette, state));
        }
        // Old files leave out what follows from the neighbours: connected fences and the other half of doors.
        for (int i = 0; i < volume; i++) {
            BlockState state = palette.get(indices[i]), changed = state;
            int x = i % width, z = i / width % length;
            if (state.getBlock() instanceof HorizontalConnectingBlock) {
                for (int side = 0; side < 4; side++) {
                    int nx = x + STEPS[side][0], nz = z + STEPS[side][1];
                    if (nx < 0 || nz < 0 || nx >= width || nz >= length) continue;
                    BlockState neighbour = palette.get(indices[i + STEPS[side][0] + STEPS[side][1] * width]);
                    changed = changed.with(SIDES[side], neighbour.getBlock() instanceof HorizontalConnectingBlock || neighbour.isOpaqueFullCube());
                }
            } else if (state.getBlock() instanceof DoorBlock && i >= width * length && state.get(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                BlockState below = palette.get(indices[i - width * length]);
                if (below.getBlock() == state.getBlock()) {
                    changed = below.with(DoorBlock.HALF, DoubleBlockHalf.UPPER).with(DoorBlock.HINGE, state.get(DoorBlock.HINGE));
                }
            }
            if (changed != state) indices[i] = known.computeIfAbsent(changed, added -> add(palette, added));
        }
        return new VoxelModel.Region(0, 0, 0, width, height, length, palette.toArray(BlockState[]::new), index -> indices[(int) index]);
    }

    private static int add(List<BlockState> palette, BlockState state) {
        palette.add(state);
        return palette.size() - 1;
    }

    private static BlockState state(int key) {
        Dynamic<?> found = key < 4096 ? BlockStateFlattening.lookupState(key) : null;
        // Ids beyond the table belong to mods that are not here. They are shown as something solid.
        return found != null && found.convert(NbtOps.INSTANCE).getValue() instanceof NbtCompound tag
                ? SchematicReader.state(tag, TABLE_VERSION) : Blocks.STONE.getDefaultState();
    }

    private LegacyBlocks() {}
}
