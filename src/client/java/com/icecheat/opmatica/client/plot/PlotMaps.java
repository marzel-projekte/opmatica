package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.cache.DiskCache;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.market.MapPixels;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.MapIdComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.map.MapState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The pictures of the maps in the frames of a copied plot. An item only knows the number of its map. The picture comes
 * from the server, so it is kept on the disk for the world of the copy. OPSUCHT gives the same map other numbers all the time, but
 * its own id for the map stays.
 */
public final class PlotMaps {
    private static final String NUMBER = "minecraft:map_id";
    /** Not in the cache folder, because nothing can load these again. */
    private static final DiskCache FILES = new DiskCache(FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("maps"), 256L << 20);

    /** Adds the pictures of all frames that the player can see now. */
    static void see(ClientWorld world, Map<String, byte[]> pictures) {
        String server = server();
        for (Entity entity : world.getEntities()) {
            if (!(entity instanceof ItemFrameEntity frame) || !isMap(frame)) continue;
            MapState state = FilledMapItem.getMapState(frame.getHeldItemStack(), world);
            if (state == null) continue;
            String key = key(server, frame.getHeldItemStack());
            // Most of them never change, and hundreds of them are a lot to copy.
            if (!Arrays.equals(state.colors, pictures.get(key))) pictures.put(key, state.colors.clone());
        }
    }

    /** Keeps only the pictures of these frames. */
    static void forget(Collection<Entity> frames, Map<String, byte[]> pictures) {
        String server = server();
        Set<String> wanted = new HashSet<>();
        for (Entity entity : frames) if (entity instanceof ItemFrameEntity frame && isMap(frame)) wanted.add(key(server, frame.getHeldItemStack()));
        pictures.keySet().retainAll(wanted);
    }

    private static String server() {
        Citybuild here = CitybuildFinder.find(MinecraftClient.getInstance());
        return here == null ? "" : here.name();
    }

    /** Whether the server has not sent the picture of every frame around the player yet. */
    static boolean isWaiting(ClientWorld world) {
        for (Entity entity : world.getEntities()) {
            if (entity instanceof ItemFrameEntity frame && isMap(frame) && FilledMapItem.getMapState(frame.getHeldItemStack(), world) == null) return true;
        }
        return false;
    }

    static void keep(Map<String, byte[]> pictures) {
        Map<String, byte[]> now = Map.copyOf(pictures);
        if (!now.isEmpty()) OPMaticaClient.getExecutor().execute(() -> now.forEach(FILES::put));
    }

    /** Gives a map of OPSUCHT a number that no other map gets later. Two copies can then be in one schematic. */
    static void renumber(NbtCompound entity) {
        NbtCompound components = components(entity);
        String id = serverId(components);
        if (!id.isEmpty() && components.contains(NUMBER)) components.putInt(NUMBER, (id.hashCode() | 1 << 30) & Integer.MAX_VALUE);
    }

    /**
     * Gives the world of a copied plot its pictures, and tells the player when some are not known.
     *
     * @param now the world in which the player is. It may know newer pictures.
     */
    public static void show(String server, ClientWorld now, ClientWorld copy, List<NbtCompound> entities) {
        Map<Integer, String> maps = new HashMap<>();
        for (NbtCompound entity : entities) {
            NbtCompound components = components(entity);
            components.getInt(NUMBER).ifPresent(number -> maps.put(number, key(server, serverId(components), number)));
        }
        if (maps.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        // The world is made again when its rules change. The pictures are known by then, and once is enough to tell.
        boolean first = !CreativeMode.isActive();
        Map<String, byte[]> seen = new HashMap<>();
        if (first) {
            see(now, seen);
            seen.keySet().retainAll(maps.values());
            keep(seen);
        }
        OPMaticaClient.getExecutor().execute(() -> {
            Map<Integer, byte[]> pictures = new HashMap<>();
            maps.forEach((number, key) -> {
                byte[] picture = seen.containsKey(key) ? seen.get(key) : FILES.get(key);
                if (picture != null && picture.length == MapPixels.LENGTH) pictures.put(number, picture);
            });
            client.execute(() -> {
                pictures.forEach((number, picture) -> {
                    MapState state = MapState.of((byte) 0, true, copy.getRegistryKey());
                    state.colors = picture.clone();
                    copy.putClientsideMapState(new MapIdComponent(number), state);
                });
                int missing = maps.size() - pictures.size();
                if (missing > 0 && first && client.player != null && client.world == copy) client.player.sendMessage(Text.translatable("opmatica.ui.capture.maps_unknown", missing), false);
            });
        });
    }

    private static NbtCompound components(NbtCompound entity) { return entity.getCompoundOrEmpty("Item").getCompoundOrEmpty("components"); }
    private static String serverId(NbtCompound components) { return components.getCompoundOrEmpty("minecraft:custom_data").getString(MapPixels.SERVER_ID, ""); }
    private static boolean isMap(ItemFrameEntity frame) { return frame.getHeldItemStack().contains(DataComponentTypes.MAP_ID); }

    private static String key(String server, ItemStack map) {
        return key(server, map.getOrDefault(DataComponentTypes.CUSTOM_DATA, NbtComponent.DEFAULT).copyNbt().getString(MapPixels.SERVER_ID, ""), map.get(DataComponentTypes.MAP_ID).id());
    }

    private static String key(String server, String id, int number) { return id.isEmpty() ? server + "/" + number : id; }

    private PlotMaps() {}
}
