package com.icecheat.opmatica.client.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * One offer of the map market.
 *
 * @param price     0 means on request
 * @param plotOwner player or alias for {@code /p h}, or empty
 * @param createdAt seconds since 1970, or 0
 * @param maps      up to nine maps in the order of the bundle. Empty when their data could not be read.
 * @param layout    where the maps lie
 */
public record MarketOffer(String id, String sellerId, String seller, String title, long price, boolean perMap, int quantity,
                          String shopName, String swarp, String plotOwner, String category, long createdAt, long expiresAt,
                          List<ItemStack> maps, MapLayout layout, String searchText) {
    public static final int MAX_MAPS = 9;

    private static final String[] REQUIRED = {"id", "seller_id", "title", "price", "seller_name", "swarp", "category",
            "duration_days", "location_type", "location_value", "quantity", "item_data"};

    /** Returns null when the offer is incomplete. */
    static MarketOffer read(JsonObject json, Function<String, ItemStack> decoder) {
        for (String key : REQUIRED) if (!hasValue(json, key)) return null;
        for (String key : new String[]{"price", "quantity", "duration_days"}) {
            if (!json.getAsJsonPrimitive(key).isNumber()) return null;
        }
        JsonArray bundle = json.has("bundle_items") && json.get("bundle_items").isJsonArray() ? json.getAsJsonArray("bundle_items") : new JsonArray();
        List<ItemStack> maps = readMaps(bundle, decoder);
        if (maps.isEmpty()) addMap(maps, text(json, "item_data"), decoder);

        StringBuilder searchText = new StringBuilder(text(json, "title")).append('\n').append(text(json, "seller_name"));
        for (ItemStack map : maps) searchText.append('\n').append(map.getName().getString());
        return new MarketOffer(text(json, "id"), text(json, "seller_id"), text(json, "seller_name"), text(json, "title"),
                json.get("price").getAsLong(), "per_map".equals(text(json, "price_mode")), json.get("quantity").getAsInt(),
                text(json, "shop_name"), text(json, "swarp"),
                "player_plot".equals(text(json, "location_type")) ? PlotName.clean(text(json, "location_value")) : "", text(json, "category"),
                hasValue(json, "created_at") ? json.get("created_at").getAsLong() : 0,
                hasValue(json, "expires_at") ? json.get("expires_at").getAsLong() : 0,
                List.copyOf(maps), layout(bundle, maps.size()), searchText.toString().toLowerCase(Locale.ROOT));
    }

    static List<ItemStack> readMaps(JsonArray values, Function<String, ItemStack> decoder) {
        List<ItemStack> maps = new ArrayList<>();
        for (int i = 0; i < values.size() && maps.size() < MAX_MAPS; i++) {
            if (values.get(i).isJsonObject()) addMap(maps, text(values.get(i).getAsJsonObject(), "item_data"), decoder);
        }
        return maps;
    }

    /** The places of the maps that were read. */
    static MapLayout layout(JsonArray bundle, int maps) {
        // When one map is missing, nobody knows which place is free.
        if (bundle.size() != maps || maps < 2) return MapLayout.square(maps);
        return MapLayout.read(text(bundle.get(maps - 1).getAsJsonObject(), "item_data"), maps);
    }

    static void addMap(List<ItemStack> maps, String data, Function<String, ItemStack> decoder) {
        if (data.isEmpty()) return;
        ItemStack stack = decoder.apply(data);
        if (stack.isOf(Items.FILLED_MAP)) maps.add(stack);
    }

    static boolean hasValue(JsonObject json, String key) { return json.has(key) && json.get(key).isJsonPrimitive(); }
    public static String text(JsonObject json, String key) { return hasValue(json, key) ? json.get(key).getAsString() : ""; }

    MarketOffer withStock(long newPrice, int newQuantity) {
        return new MarketOffer(id, sellerId, seller, title, newPrice, perMap, newQuantity, shopName, swarp, plotOwner, category,
                createdAt, expiresAt, maps, layout, searchText);
    }

    /** Price of the whole bundle. */
    public long totalPrice() { return perMap ? price * maps.size() : price; }

    public boolean isExpired() { return expiresAt > 0 && expiresAt <= Instant.now().getEpochSecond(); }

    /** Days until the offer ends. A day that has begun counts as a whole one. */
    public long daysLeft() { return (Math.max(0, expiresAt - Instant.now().getEpochSecond()) + 86_399) / 86_400; }
}
