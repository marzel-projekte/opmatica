package com.icecheat.opmatica.client.together;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterable;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.BlockPos;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Places of a schematic and what is there now, for the other players. Positions are relative to the origin of a placement.
 * Rows of the same block along the x axis take the space of a single one.
 *
 * @param blocks by packed position, air where nothing is left
 * @param data   the content of chests, the text of signs and so on. A block without an entry has none.
 * @param entities everything that has come together with the blocks, for example item frames
 * @param gone   numbers of entities that are not there any more
 */
record Cells(Long2ObjectMap<BlockState> blocks, Map<BlockPos, NbtCompound> data, List<NbtCompound> entities, Set<UUID> gone) {
    /** The most places in one message. */
    static final int MAX = 32_768;
    private static final long MAX_NBT_BYTES = 32L << 20;
    private static final int XZ_BITS = 26, HALF = 1 << XZ_BITS - 1, MASK = (1 << XZ_BITS) - 1, HALF_HEIGHT = 1 << 11;

    Cells(Long2ObjectMap<BlockState> blocks, Map<BlockPos, NbtCompound> data) { this(blocks, data, new ArrayList<>(), new HashSet<>()); }

    boolean hasEntities() { return !entities.isEmpty() || !gone.isEmpty(); }

    static Cells collect(LongIterable places, Function<BlockPos, BlockState> block, Function<BlockPos, NbtCompound> content) {
        Cells cells = new Cells(new Long2ObjectOpenHashMap<>(), new HashMap<>());
        places.forEach((long packed) -> {
            BlockPos pos = BlockPos.fromLong(packed);
            BlockState state = block.apply(pos);
            cells.blocks.put(packed, state == null ? Blocks.AIR.getDefaultState() : state);
            NbtCompound data = content.apply(pos);
            if (data != null) cells.data.put(pos, data);
        });
        return cells;
    }

    /** Sorted by height, then z, then x. */
    private static long key(long packed) {
        return (long) (BlockPos.unpackLongY(packed) + HALF_HEIGHT) << 2 * XZ_BITS | (long) (BlockPos.unpackLongZ(packed) + HALF) << XZ_BITS
                | BlockPos.unpackLongX(packed) + HALF;
    }

    private static long position(long key) {
        return BlockPos.asLong((int) (key & MASK) - HALF, (int) (key >>> 2 * XZ_BITS) - HALF_HEIGHT, (int) (key >>> XZ_BITS & MASK) - HALF);
    }

    byte[] write() throws IOException {
        long[] keys = blocks.keySet().toLongArray();
        for (int i = 0; i < keys.length; i++) keys[i] = key(keys[i]);
        java.util.Arrays.sort(keys);
        Map<BlockState, Integer> known = new HashMap<>();
        NbtList palette = new NbtList();
        LongArrayList starts = new LongArrayList();
        IntArrayList lengths = new IntArrayList(), kinds = new IntArrayList();
        for (long key : keys) {
            BlockState state = blocks.get(position(key));
            Integer kind = known.get(state);
            if (kind == null) {
                known.put(state, kind = palette.size());
                palette.add(NbtHelper.fromBlockState(state));
            }
            int last = starts.size() - 1;
            if (last >= 0 && kinds.getInt(last) == kind && starts.getLong(last) + lengths.getInt(last) == key) {
                lengths.set(last, lengths.getInt(last) + 1);
            } else {
                starts.add(key);
                lengths.add(1);
                kinds.add((int) kind);
            }
        }
        NbtCompound root = new NbtCompound();
        root.put("palette", palette);
        root.putLongArray("starts", starts.toLongArray());
        root.putIntArray("lengths", lengths.toIntArray());
        root.putIntArray("kinds", kinds.toIntArray());
        NbtList contents = new NbtList();
        data.forEach((pos, nbt) -> {
            NbtCompound entry = new NbtCompound();
            entry.putLong("pos", pos.asLong());
            entry.put("nbt", nbt);
            contents.add(entry);
        });
        if (!contents.isEmpty()) root.put("data", contents);
        // Older versions of the mod leave these out.
        if (!entities.isEmpty()) {
            NbtList list = new NbtList();
            list.addAll(entities);
            root.put("entities", list);
        }
        if (!gone.isEmpty()) root.put("gone", Uuids.INT_STREAM_CODEC.listOf(), List.copyOf(gone));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, bytes);
        return bytes.toByteArray();
    }

    /** Checks everything, because it comes from another computer. */
    static Cells read(byte[] bytes, int offset) throws IOException {
        NbtCompound root;
        try {
            root = NbtIo.readCompressed(new ByteArrayInputStream(bytes, offset, bytes.length - offset), NbtSizeTracker.of(MAX_NBT_BYTES));
        } catch (RuntimeException e) {
            throw new IOException("Unreadable blocks", e);
        }
        NbtList palette = root.getListOrEmpty("palette");
        BlockState[] states = new BlockState[palette.size()];
        for (int i = 0; i < states.length; i++) states[i] = NbtHelper.toBlockState(Registries.BLOCK, palette.getCompoundOrEmpty(i));
        long[] starts = root.getLongArray("starts").orElse(new long[0]);
        int[] lengths = root.getIntArray("lengths").orElse(new int[0]), kinds = root.getIntArray("kinds").orElse(new int[0]);
        if (starts.length != lengths.length || starts.length != kinds.length) throw new IOException("Incomplete blocks");
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        for (int i = 0; i < starts.length; i++) {
            if (kinds[i] < 0 || kinds[i] >= states.length || lengths[i] < 1 || lengths[i] > MAX - blocks.size()) throw new IOException("Impossible blocks");
            for (int k = 0; k < lengths[i]; k++) blocks.put(position(starts[i] + k), states[kinds[i]]);
        }
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        for (NbtElement element : root.getListOrEmpty("data")) {
            if (!(element instanceof NbtCompound entry)) continue;
            long pos = entry.getLong("pos", 0);
            BlockState state = blocks.get(pos);
            if (state != null && state.hasBlockEntity()) data.put(BlockPos.fromLong(pos), entry.getCompoundOrEmpty("nbt"));
        }
        List<NbtCompound> entities = new ArrayList<>();
        for (NbtElement element : root.getListOrEmpty("entities")) {
            if (element instanceof NbtCompound entity && entity.getListOrEmpty("Pos").size() == 3) entities.add(entity);
        }
        return new Cells(blocks, data, entities, new HashSet<>(root.get("gone", Uuids.INT_STREAM_CODEC.listOf()).orElse(List.of())));
    }
}
