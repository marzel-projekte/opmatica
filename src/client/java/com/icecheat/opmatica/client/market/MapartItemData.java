package com.icecheat.opmatica.client.market;

import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryOps;
import net.minecraft.nbt.NbtOps;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

/** Registry-aware ItemStack NBT transport for registered map items. */
public final class MapartItemData {
    public static String encode(ItemStack original) throws Exception {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || original.isEmpty()) throw new IllegalStateException(Ui.t("market.error.no_map"));
        ItemStack snapshot = original.copy();
        NbtCompound data = (NbtCompound) ItemStack.CODEC.encodeStart(
                RegistryOps.of(NbtOps.INSTANCE, client.world.getRegistryManager()), snapshot
        ).getOrThrow();
        if (!MapPixels.write(original, client.world, data)) throw new IllegalStateException(Ui.t("market.error.no_picture"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.writeCompressed(data, output);
        String encoded = Base64.getEncoder().encodeToString(output.toByteArray());
        if (encoded.length() > 300_000) throw new IllegalStateException(Ui.t("market.error.map_too_big"));
        return encoded;
    }

    public static ItemStack decode(String encoded) {
        try {
            byte[] compressed = Base64.getDecoder().decode(encoded);
            if (compressed.length > 220_000) return ItemStack.EMPTY;
            NbtCompound data = NbtIo.readCompressed(new ByteArrayInputStream(compressed), NbtSizeTracker.of(1_000_000L));
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world == null) return ItemStack.EMPTY;
            // The filled map's server-side id and complete component data are part of this
            // ItemStack NBT. The actual map image belongs to MapState on the game server, and MapPixels
            // holds the copy the seller sent for players whose game does not know the map.
            // Keep the market item untouched so the connected server resolves its own map id.
            ItemStack stack = ItemStack.CODEC.parse(
                    RegistryOps.of(NbtOps.INSTANCE, client.world.getRegistryManager()), data
            ).getOrThrow();
            MapPixels.read(data, stack, encoded);
            return stack;
        } catch (Exception ignored) {
            return ItemStack.EMPTY;
        }
    }

    public static String itemId(ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem()).toString();
    }

    private MapartItemData() {}
}
