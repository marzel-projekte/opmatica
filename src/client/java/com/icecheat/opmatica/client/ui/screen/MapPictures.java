package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.market.MapPixels;
import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.MapIdComponent;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.map.MapState;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Turns maps into pictures. Offered maps show the picture that belongs to the offer, or the small preview inside the map as
 * long as there is none.
 */
final class MapPictures {
    private static final int SIZE = 128;
    /** A map can change while it is shown. */
    private static final long CHECK_NANOS = 1_000_000_000L;

    private static final class Entry {
        PixelImage picture;
        int content;
        long checked;
    }

    private final Map<MapIdComponent, Entry> entries = new HashMap<>();
    private final Map<ItemStack, PixelImage> offered = new WeakHashMap<>();
    private final Map<ItemStack, PixelImage> previews = new WeakHashMap<>();

    PixelImage get(ItemStack map) {
        byte[] colors = MapPixels.of(map);
        if (colors != null) return offered.computeIfAbsent(map, key -> draw(colors));
        // The number in an offer can belong to a different map here, so it only counts for the own maps.
        PixelImage own = MapPixels.isOffered(map) && MapPixels.preview(map) != null ? null : known(map);
        return own != null ? own : previews.computeIfAbsent(map, MapPictures::preview);
    }

    private static PixelImage preview(ItemStack map) {
        int[] colors = MapPixels.preview(map);
        return colors == null ? null : new PixelImage(MapPixels.PREVIEW_SIZE, MapPixels.PREVIEW_SIZE, colors);
    }

    private PixelImage known(ItemStack map) {
        MapIdComponent id = map.get(DataComponentTypes.MAP_ID);
        if (id == null) return null;
        long now = System.nanoTime();
        Entry entry = entries.get(id);
        if (entry != null && now - entry.checked < CHECK_NANOS) return entry.picture;
        MapState state = FilledMapItem.getMapState(map, MinecraftClient.getInstance().world);
        if (entry == null) entries.put(id, entry = new Entry());
        entry.checked = now;
        if (state == null) return entry.picture;
        int content = Arrays.hashCode(state.colors);
        if (entry.picture == null || content != entry.content) {
            entry.picture = draw(state.colors);
            entry.content = content;
        }
        return entry.picture;
    }

    private static PixelImage draw(byte[] colors) {
        int[] pixels = new int[SIZE * SIZE];
        for (int i = 0; i < pixels.length; i++) pixels[i] = MapColor.getRenderColor(colors[i]);
        return new PixelImage(SIZE, SIZE, pixels);
    }
}
