package com.icecheat.opmatica.client.market;

import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.map.MapState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The pictures of offered maps. A game server only sends the picture of a map to players who hold it or see it on a wall, so
 * it travels inside the data of the map. Offers from older versions of the mod have none. Their pictures are looked up in the
 * world, and the mod of the seller adds them to the offer. Offers may be read on any thread, everything else belongs to the
 * game thread.
 */
public final class MapPixels {
    private static final int SIZE = 128;
    /** Map colors, one byte for each pixel. */
    public static final int LENGTH = SIZE * SIZE;
    private static final String KEY = "opmatica_picture";
    /** Width of the small preview OPSUCHT stores in the maps. */
    public static final int PREVIEW_SIZE = 32;
    /** OPSUCHT gives every player other numbers for the same maps, but this id stays the same. */
    public static final String SERVER_ID = "IWMapVirtualizerId";
    /**
     * Largest average difference between a map and its preview, for each color channel. A map that is only known by its
     * number has to fit better, because the number may belong to a different map here.
     */
    private static final int TOLERANCE = 24, STRICT_TOLERANCE = 10;
    private static final long SEARCH_NANOS = 1_000_000_000L;

    private static final class Entry {
        final String data;
        final boolean dataHasPicture;
        byte[] colors;
        /** Whether the market server has the picture. */
        boolean stored;
        long searched;

        Entry(String data, byte[] colors) {
            this.data = data;
            this.colors = colors;
            dataHasPicture = stored = colors != null;
        }
    }

    /** Item stacks are compared by identity, so an entry belongs to exactly one map of one offer. */
    private static final Map<ItemStack, Entry> OFFERED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Whether this map belongs to an offer and not to the own inventory. */
    public static boolean isOffered(ItemStack map) { return OFFERED.containsKey(map); }

    /** Whether other players cannot see the picture of this offered map. */
    static boolean isMissing(ItemStack map) {
        Entry entry = OFFERED.get(map);
        return entry != null && !entry.stored;
    }

    /** The map colors of an offered map, or null as long as nobody has sent them and the game does not know them. */
    public static byte[] of(ItemStack map) {
        Entry entry = OFFERED.get(map);
        if (entry == null) return null;
        long now = System.nanoTime();
        if (entry.colors == null && (entry.searched == 0 || now - entry.searched > SEARCH_NANOS)) {
            entry.searched = now;
            entry.colors = search(map);
        }
        return entry.colors;
    }

    /** Returns false when the game has not received the picture yet. */
    static boolean write(ItemStack map, ClientWorld world, NbtCompound data) {
        MapState state = FilledMapItem.getMapState(map, world);
        if (state == null) return false;
        data.putByteArray(KEY, state.colors.clone());
        return true;
    }

    static void read(NbtCompound data, ItemStack map, String encoded) {
        byte[] colors = data.getByteArray(KEY).orElse(null);
        OFFERED.put(map, new Entry(encoded, colors != null && colors.length == LENGTH ? colors : null));
    }

    /** The data of an offered map, together with its picture when that is known by now. */
    static String withPicture(ItemStack map) throws IOException {
        Entry entry = OFFERED.get(map);
        if (entry.dataHasPicture || entry.colors == null) return entry.data;
        NbtCompound item = NbtIo.readCompressed(new ByteArrayInputStream(Base64.getDecoder().decode(entry.data)), NbtSizeTracker.of(1_000_000L));
        item.putByteArray(KEY, entry.colors);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.writeCompressed(item, output);
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }

    static void markStored(ItemStack map) {
        Entry entry = OFFERED.get(map);
        if (entry != null && entry.colors != null) entry.stored = true;
    }

    // ---- Looking for the picture in the world ----------------------------------------------------------------

    private static byte[] search(ItemStack map) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return null;
        int[] preview = preview(map);
        String id = serverId(map);
        for (Visible other : visibleMaps(client)) {
            if (id.isEmpty() ? !ItemStack.areItemsAndComponentsEqual(map, other.map()) : !id.equals(other.id())) continue;
            byte[] colors = colors(other.map(), client.world);
            if (colors != null && (preview == null || difference(colors, preview) <= TOLERANCE)) return colors;
        }
        byte[] colors = colors(map, client.world);
        // Without a preview nobody can tell whether the number means the same map here.
        return colors != null && preview != null && difference(colors, preview) <= STRICT_TOLERANCE ? colors : null;
    }

    /** A map in the inventory or on a wall together with its id from the server. */
    private record Visible(ItemStack map, String id) {}

    /** Shared by all maps that are looked for in the same second. Weak, because it must not keep an old world alive. */
    private static WeakReference<List<Visible>> visible = new WeakReference<>(null);
    private static long visibleSince;

    private static List<Visible> visibleMaps(MinecraftClient client) {
        List<Visible> known = visible.get();
        long now = System.nanoTime();
        if (known != null && now - visibleSince < SEARCH_NANOS) return known;
        List<Visible> found = findMaps(client).stream().map(map -> new Visible(map, serverId(map))).toList();
        visible = new WeakReference<>(found);
        visibleSince = now;
        return found;
    }

    private static List<ItemStack> findMaps(MinecraftClient client) {
        List<ItemStack> maps = new ArrayList<>();
        for (int slot = 0; slot < PlayerInventory.MAIN_SIZE; slot++) maps.add(client.player.getInventory().getStack(slot));
        maps.add(client.player.getOffHandStack());
        for (Entity entity : client.world.getEntities()) if (entity instanceof ItemFrameEntity frame) maps.add(frame.getHeldItemStack());
        maps.removeIf(stack -> !stack.isOf(Items.FILLED_MAP));
        return maps;
    }

    private static String serverId(ItemStack map) {
        NbtComponent data = map.get(DataComponentTypes.CUSTOM_DATA);
        return data == null ? "" : data.copyNbt().getString(SERVER_ID).orElse("");
    }

    private static byte[] colors(ItemStack map, ClientWorld world) {
        MapState state = FilledMapItem.getMapState(map, world);
        return state == null ? null : state.colors.clone();
    }

    /** The colors of the small preview inside the map, or null. */
    public static int[] preview(ItemStack map) {
        CustomModelDataComponent model = map.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        if (model == null || model.colors().size() != PREVIEW_SIZE * PREVIEW_SIZE) return null;
        return model.colors().stream().mapToInt(color -> color | 0xFF000000).toArray();
    }

    /** The preview may contain single pixels of the map or their average. */
    private static int difference(byte[] colors, int[] preview) {
        int step = SIZE / PREVIEW_SIZE, total = 0;
        for (int cell = 0; cell < preview.length; cell++) {
            int first = cell / PREVIEW_SIZE * step * SIZE + cell % PREVIEW_SIZE * step, pixels = step * step;
            int wanted = preview[cell], closest = Integer.MAX_VALUE, red = 0, green = 0, blue = 0;
            for (int i = 0; i < pixels; i++) {
                int color = MapColor.getRenderColor(colors[first + i / step * SIZE + i % step]);
                closest = Math.min(closest, distance(wanted, color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF));
                red += color >> 16 & 0xFF;
                green += color >> 8 & 0xFF;
                blue += color & 0xFF;
            }
            total += Math.min(closest, distance(wanted, red / pixels, green / pixels, blue / pixels));
        }
        return total / (3 * preview.length);
    }

    private static int distance(int color, int red, int green, int blue) {
        return Math.abs((color >> 16 & 0xFF) - red) + Math.abs((color >> 8 & 0xFF) - green) + Math.abs((color & 0xFF) - blue);
    }

    private MapPixels() {}
}
