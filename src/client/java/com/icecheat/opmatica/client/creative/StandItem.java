package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.Passengers;
import net.minecraft.component.ComponentType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.TypedEntityData;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtFloat;
import net.minecraft.nbt.NbtList;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.UUID;

/** Furniture of a server is an armor stand that wears an item with a model of its own. This is the item that puts up such a stand again. */
final class StandItem {
    private static final String POS = "Pos", ROTATION = "Rotation";
    /** Like Minecraft turns a normal one, in degrees. */
    private static final float STEP = 45;
    /** Belongs to the stand that was picked, not to the new one. */
    private static final List<String> OWN = List.of(EntityData.NUMBER, ROTATION, "Motion", "OnGround", "fall_distance", "leash", Passengers.KEY);
    /** What decides how an item looks. */
    private static final List<ComponentType<?>> LOOK = List.of(DataComponentTypes.ITEM_MODEL, DataComponentTypes.CUSTOM_MODEL_DATA,
            DataComponentTypes.DYED_COLOR, DataComponentTypes.PROFILE, DataComponentTypes.LORE);

    /** Empty for everything that Minecraft can pick by itself, also for a stand that wears nothing. */
    static ItemStack of(Entity entity) {
        if (!(entity instanceof ArmorStandEntity stand)) return ItemStack.EMPTY;
        ItemStack worn = stand.getEquippedStack(EquipmentSlot.HEAD);
        for (EquipmentSlot slot : EquipmentSlot.values()) if (worn.isEmpty()) worn = stand.getEquippedStack(slot);
        if (worn.isEmpty()) return ItemStack.EMPTY;
        NbtWriteView view = NbtWriteView.create(ErrorReporter.EMPTY, stand.getRegistryManager());
        if (!stand.saveSelfData(view)) return ItemStack.EMPTY;
        NbtCompound data = view.getNbt();
        OWN.forEach(data::remove);
        // Some stand inside of the floor, so that their item is at the right height.
        BlockPos place = stand.getBlockPos();
        for (int i = 0; i < 2 && stand.getEntityWorld().getBlockState(place).isOpaqueFullCube(); i++) place = place.up();
        data.put(POS, list(stand.getX() - place.getX(), stand.hasNoGravity() ? stand.getY() - place.getY() : 0, stand.getZ() - place.getZ()));
        ItemStack stack = new ItemStack(Items.ARMOR_STAND);
        for (ComponentType<?> type : LOOK) copy(type, worn, stack);
        stack.set(DataComponentTypes.ITEM_NAME, worn.getName());
        stack.set(DataComponentTypes.ENTITY_DATA, TypedEntityData.create(EntityType.ARMOR_STAND, data));
        return stack;
    }

    private static <T> void copy(ComponentType<T> type, ItemStack from, ItemStack to) { to.set(type, from.get(type)); }

    static boolean is(ItemStack stack) {
        TypedEntityData<EntityType<?>> data = stack.get(DataComponentTypes.ENTITY_DATA);
        return stack.isOf(Items.ARMOR_STAND) && data != null && data.getType() == EntityType.ARMOR_STAND && data.contains(POS);
    }

    /** The stand for the schematic, or null when there is no room for it. Turned to the player like a normal one. */
    static NbtCompound place(ItemPlacementContext context, BlockPos origin) {
        BlockPos pos = context.getBlockPos();
        if (!context.canPlace() || !context.getWorld().getEntitiesByClass(ArmorStandEntity.class, new Box(pos).contract(0.1), stand -> true).isEmpty()) return null;
        NbtCompound stand = context.getStack().get(DataComponentTypes.ENTITY_DATA).copyNbtWithoutId();
        NbtList inside = stand.getListOrEmpty(POS);
        BlockPos place = pos.subtract(origin);
        stand.put(POS, list(inside.getDouble(0, 0.5) + place.getX(), inside.getDouble(1, 0) + place.getY(), inside.getDouble(2, 0.5) + place.getZ()));
        stand.putString("id", EntityType.getId(EntityType.ARMOR_STAND).toString());
        return turn(stand, MathHelper.floor((MathHelper.wrapDegrees(context.getPlayerYaw() - 180) + 22.5F) / STEP) * STEP);
    }

    /** The same stand one step further, as a new one. */
    static NbtCompound turned(NbtCompound stand) { return turn(stand.copy(), stand.getListOrEmpty(ROTATION).getFloat(0, 0) + STEP); }

    private static NbtCompound turn(NbtCompound stand, float yaw) {
        NbtList rotation = new NbtList();
        rotation.add(NbtFloat.of(MathHelper.wrapDegrees(yaw)));
        rotation.add(NbtFloat.of(0));
        stand.put(ROTATION, rotation);
        stand.put(EntityData.NUMBER, Uuids.INT_STREAM_CODEC, UUID.randomUUID());
        return stand;
    }

    private static NbtList list(double... values) {
        NbtList list = new NbtList();
        for (double value : values) list.add(NbtDouble.of(value));
        return list;
    }

    private StandItem() {}
}
