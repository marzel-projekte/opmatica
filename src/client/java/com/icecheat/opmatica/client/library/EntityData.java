package com.icecheat.opmatica.client.library;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtIntArray;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** What all saved entities of a schematic have in common: their number and their place. */
public final class EntityData {
    public static final String NUMBER = "UUID";

    public static Optional<UUID> number(NbtCompound entity) { return entity.get(NUMBER, Uuids.INT_STREAM_CODEC); }

    /** Leaves out those without a number, which nobody can tell apart. */
    public static Map<UUID, NbtCompound> byNumber(List<NbtCompound> entities) {
        Map<UUID, NbtCompound> known = new LinkedHashMap<>();
        for (NbtCompound entity : entities) number(entity).ifPresent(number -> known.put(number, entity));
        return known;
    }

    /** The block in which the entity is. */
    public static BlockPos block(NbtCompound entity) {
        NbtList pos = entity.getListOrEmpty("Pos");
        return BlockPos.ofFloored(pos.getDouble(0, 0), pos.getDouble(1, 0), pos.getDouble(2, 0));
    }

    /** A copy at another place, together with everything that sits in it and with the fence it is tied to. */
    public static NbtCompound move(NbtCompound entity, BlockPos by) {
        NbtCompound moved = entity.copy();
        NbtList old = entity.getListOrEmpty("Pos"), pos = new NbtList();
        pos.add(NbtDouble.of(old.getDouble(0, 0) + by.getX()));
        pos.add(NbtDouble.of(old.getDouble(1, 0) + by.getY()));
        pos.add(NbtDouble.of(old.getDouble(2, 0) + by.getZ()));
        moved.put("Pos", pos);
        moved.getIntArray("block_pos").filter(block -> block.length == 3).ifPresent(block ->
                moved.putIntArray("block_pos", new int[]{block[0] + by.getX(), block[1] + by.getY(), block[2] + by.getZ()}));
        Leashes.move(moved, fence -> fence.add(by));
        return moved;
    }

    /** Copies with numbers of their own, so that the same entities can be in one schematic more than once. */
    public static List<NbtCompound> renew(List<NbtCompound> entities) {
        Map<UUID, UUID> numbers = new HashMap<>();
        for (NbtCompound entity : entities) {
            Passengers.forAll(entity, part -> number(part).ifPresent(old -> numbers.putIfAbsent(old, UUID.randomUUID())));
        }
        Set<UUID> used = new HashSet<>();
        List<NbtCompound> renewed = new ArrayList<>();
        for (NbtCompound entity : entities) {
            if (entity.getListOrEmpty("Pos").size() != 3) continue;
            NbtCompound copy = entity.copy();
            renumber(copy, numbers);
            Passengers.forAll(copy, part -> {
                if (number(part).filter(used::add).isEmpty()) part.put(NUMBER, Uuids.INT_STREAM_CODEC, UUID.randomUUID());
            });
            renewed.add(copy);
        }
        return renewed;
    }

    /** Entities also know others by their number, for example the one that holds their leash. */
    public static NbtElement renumber(NbtElement data, Map<UUID, UUID> numbers) {
        switch (data) {
            case NbtIntArray numbered when numbered.size() == 4 -> {
                UUID other = numbers.get(Uuids.toUuid(numbered.getIntArray()));
                return other == null ? data : new NbtIntArray(Uuids.toIntArray(other));
            }
            case NbtCompound inner -> {
                for (String key : List.copyOf(inner.getKeys())) inner.put(key, renumber(inner.get(key), numbers));
            }
            case NbtList list -> list.replaceAll(element -> renumber(element, numbers));
            default -> {}
        }
        return data;
    }

    private EntityData() {}
}
