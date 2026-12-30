package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.Leashes;
import com.icecheat.opmatica.client.library.Passengers;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The entities of a schematic, ready to be put into a world. Those that sit in another one stay inside of it. */
final class SavedEntities {
    /** Places in the world where the schematic was made. Without them the entities look for new ones. */
    private static final List<String> OLD_PLACES = List.of("home_pos", "home_radius", "hive_pos", "flower_pos");

    private final BlockGrid grid;
    private final BlockPos origin;
    /** Every entity gets a new number, so that the same schematic can be shown more than once. */
    private final Map<UUID, UUID> numbers = new HashMap<>();
    private final Set<UUID> used = new HashSet<>();

    /**
     * @param grid   the schematic in which the entities are
     * @param origin where its first block lies in the world
     */
    SavedEntities(BlockGrid grid, List<NbtCompound> saved, BlockPos origin) {
        this.grid = grid;
        this.origin = origin;
        for (NbtCompound entity : saved) {
            Passengers.forAll(entity, part -> EntityData.number(part).ifPresent(old -> numbers.putIfAbsent(old, UUID.randomUUID())));
        }
    }

    /** The new number of every saved one. */
    Map<UUID, UUID> numbers() { return numbers; }

    /** One of them as it can be loaded. More or less than one when this version of Minecraft does not have it. */
    List<NbtCompound> ready(NbtCompound saved) {
        NbtList pos = saved.getListOrEmpty("Pos");
        if (pos.size() != 3) return List.of();
        NbtCompound entity = saved.copy();
        entity.getIntArray("block_pos").filter(block -> block.length == 3).ifPresent(block -> entity.putIntArray("block_pos",
                new int[]{block[0] + origin.getX(), block[1] + origin.getY(), block[2] + origin.getZ()}));
        double x = pos.getDouble(0, 0) + origin.getX(), y = pos.getDouble(1, 0) + origin.getY(), z = pos.getDouble(2, 0) + origin.getZ();
        Passengers.forAll(entity, part -> prepare(part, x, y, z));
        List<NbtCompound> ready = new ArrayList<>();
        addKnown(entity, ready);
        return ready;
    }

    /** What sits in an entity that this version of Minecraft does not have is still there. */
    private static void addKnown(NbtCompound entity, List<NbtCompound> ready) {
        Identifier type = Identifier.tryParse(entity.getString("id", ""));
        if (type != null && Registries.ENTITY_TYPE.containsId(type)) ready.add(entity);
        else for (NbtElement passenger : entity.getListOrEmpty(Passengers.KEY)) if (passenger instanceof NbtCompound inner) addKnown(inner, ready);
    }

    private void prepare(NbtCompound entity, double x, double y, double z) {
        NbtList pos = new NbtList();
        for (double value : new double[]{x, y, z}) pos.add(NbtDouble.of(value));
        entity.put("Pos", pos);
        if (entity.contains("sleeping_pos")) {
            entity.putIntArray("sleeping_pos", new int[]{MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)});
        }
        OLD_PLACES.forEach(entity::remove);
        // Without its fence a leash would break at once.
        Leashes.fence(entity).ifPresent(fence -> {
            if (Leashes.isFence(grid.get(fence.getX(), fence.getY(), fence.getZ()))) Leashes.moveOne(entity, place -> place.add(origin));
            else Leashes.remove(entity);
        });
        UUID number = EntityData.number(entity).map(numbers::get).filter(used::add).orElseGet(UUID::randomUUID);
        for (String key : List.copyOf(entity.getKeys())) if (!key.equals(Passengers.KEY)) entity.put(key, EntityData.renumber(entity.get(key), numbers));
        entity.put(EntityData.NUMBER, Uuids.INT_STREAM_CODEC, number);
    }
}
