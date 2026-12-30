package com.icecheat.opmatica.client.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** One of the player's own shops. The icons are up to nine maps. */
public record MarketShop(String id, String name, String swarp, String description, List<ItemStack> icons, MapLayout layout) {
    /** Returns null when the shop is incomplete. */
    static MarketShop read(JsonObject json, Function<String, ItemStack> decoder) {
        for (String key : new String[]{"id", "name", "swarp"}) if (!MarketOffer.hasValue(json, key)) return null;
        List<ItemStack> icons = new ArrayList<>();
        MapLayout layout = null;
        String bundle = MarketOffer.text(json, "icon_items");
        if (!bundle.isEmpty()) {
            try {
                JsonArray maps = JsonParser.parseString(bundle).getAsJsonArray();
                icons = MarketOffer.readMaps(maps, decoder);
                layout = MarketOffer.layout(maps, icons.size());
            } catch (RuntimeException unreadable) {
                // The shop can be used without its picture.
            }
        }
        if (icons.isEmpty()) MarketOffer.addMap(icons, MarketOffer.text(json, "icon_item_data"), decoder);
        return new MarketShop(MarketOffer.text(json, "id"), MarketOffer.text(json, "name"), MarketOffer.text(json, "swarp"),
                MarketOffer.text(json, "description"), List.copyOf(icons),
                layout != null && layout.size() == icons.size() ? layout : MapLayout.square(icons.size()));
    }

    /** Brings {@code name}, {@code sw name} and {@code /sw name} into the same form. Empty when there is no name. */
    public static String normalizeSwarp(String input) {
        String value = input.strip();
        String name = value.replaceFirst("(?i)^/?sw(\\s+|$)", "").strip();
        return name.isEmpty() ? "" : "/sw " + name;
    }

    boolean matches(String query) {
        return name.toLowerCase(Locale.ROOT).contains(query)
                || swarp.toLowerCase(Locale.ROOT).contains(query);
    }
}
