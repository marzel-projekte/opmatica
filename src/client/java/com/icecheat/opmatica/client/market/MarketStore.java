package com.icecheat.opmatica.client.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Offers and shops of the map market as the interface shows them. Only used on the game thread. Reading the offers takes
 * long because of their maps, so that happens on another one.
 */
public final class MarketStore {
    public static final String ALL = "all";
    /** The categories known to the server. */
    public static final List<String> CATEGORIES = List.of("landscape", "pixel_art", "building", "other");
    public static final int[] DURATIONS = {7, 14, 30};
    public static final int MAX_QUANTITY = 1_000_000;
    public static final long MAX_PRICE = 1_000_000_000_000_000L;
    private static final long USAGE_RETRY_MS = 30_000;

    /** What the market needs from the running game. */
    public interface Game {
        void execute(Runnable task);
        /** Id of the player's account, or an empty text. */
        String playerId();
        /** Returns an empty stack when the data cannot be read. */
        ItemStack decode(String data);
        /** Decoded items belong to this and must not be used with another one. Null when there is none. */
        default Object registries() { return null; }
        String encode(ItemStack map) throws Exception;
        /** The different filled maps in the inventory. */
        List<ItemStack> maps();
        /** Why offers cannot be uploaded right now, or null. */
        String uploadProblem();
    }

    /** Uploads used and allowed: without a shop per week, with a shop per month. */
    public record Usage(int own, int ownLimit, int shop, int shopLimit) {
        public int ownLeft() { return Math.max(0, ownLimit - own); }
        public int shopLeft() { return Math.max(0, shopLimit - shop); }
    }

    /** @param shop null for an offer without a shop */
    public record Draft(String title, List<ItemStack> maps, MapLayout layout, String category, int days, long price, boolean perMap, int quantity,
                        MarketShop shop, String swarp, String plotOwner) {}

    /** The offers of a category or a shop. Pages are added while the player scrolls. */
    public static final class OfferList {
        private final String filter;
        private List<MarketOffer> offers = new ArrayList<>();
        private int pages;
        private boolean started;
        private boolean loading;
        private boolean more;
        private String notice;
        private String problem;
        private int generation;

        private OfferList(String filter) { this.filter = filter; }

        public List<MarketOffer> offers() { return offers; }
        public boolean isLoading() { return loading; }
        public boolean hasMore() { return more; }
        /** Says that the offers may be out of date, or null. */
        public String notice() { return notice; }
        public String problem() { return problem; }
    }

    private static final long PICTURE_CHECK_MS = 3_000;
    /** How many pictures were sent for an own offer since the game started, by its id. */
    private static final Map<String, Long> SENT_PICTURES = new HashMap<>();

    /** An offer together with the answer it was read from. */
    private record Decoded(JsonObject source, Object registries, MarketOffer offer) {}

    private static final int KEPT_OFFERS = 1000;
    /** Unpacking the maps of an offer takes long, so it only happens once as long as the offer stays the same. */
    private static final Map<String, Decoded> DECODED = Collections.synchronizedMap(OrderStore.cache(KEPT_OFFERS));

    private final Game game;
    private long nextPictureCheck;
    /** Every offer seen so far, for the search. */
    private final Map<String, MarketOffer> known = new LinkedHashMap<>();
    private boolean knownLoaded;
    /** Counts how often everything known was replaced. */
    private int knownVersion;
    private boolean complete;
    private boolean refreshing;
    private String category = ALL;
    private OfferList browsed = new OfferList(MapartMarketApi.categoryFilter(ALL));
    private OfferList shopOffers;

    private List<MarketShop> shops = List.of();
    private boolean shopsStarted;
    private boolean shopsLoading;
    private String shopsProblem;

    private Usage usage;
    private boolean usageRequested;
    private long nextUsageRequest;

    public MarketStore(Game game) { this.game = game; }

    public Game game() { return game; }
    public boolean isOwn(MarketOffer offer) { return offer.sellerId().equalsIgnoreCase(game.playerId()); }

    // ---- Offers ----------------------------------------------------------------------------------------------

    public String category() { return category; }

    public void setCategory(String value) {
        if (value.equals(category)) return;
        category = value;
        browsed = new OfferList(MapartMarketApi.categoryFilter(value));
    }

    /** The offers of the chosen category. Starts loading them when needed. */
    public OfferList browse() {
        addPictures();
        return started(browsed);
    }

    public OfferList offersOf(MarketShop shop) {
        String filter = MapartMarketApi.shopFilter(shop.id());
        if (shopOffers == null || !shopOffers.filter.equals(filter)) shopOffers = new OfferList(filter);
        return started(shopOffers);
    }

    private OfferList started(OfferList list) {
        if (!list.started) load(list, 0, false);
        return list;
    }

    public void loadMore(OfferList list) {
        if (!list.loading && list.more) load(list, list.pages, false);
    }

    /** Asks the server again, even when the known offers are still fresh. */
    public void reload(OfferList list) {
        if (!list.loading) load(list, 0, true);
    }

    private void load(OfferList list, int page, boolean force) {
        loadKnown();
        int generation = ++list.generation;
        // Offers of a shop are shown even when their maps cannot be read.
        boolean onlyReadable = list != shopOffers;
        list.started = true;
        list.loading = true;
        list.problem = null;
        if (page == 0 && list.offers.isEmpty()) {
            // Something to look at until the answer arrives. A broken entry is replaced by it.
            inBackground(() -> read(MapartMarketApi.cachedListings(list.filter, 0)), cached -> {
                if (generation != list.generation || !list.loading || !list.offers.isEmpty()) return;
                list.offers = accept(cached, onlyReadable);
            });
        }
        MapartMarketApi.listings(list.filter, page, force).thenApply(result -> new Answer(result, read(result))).whenComplete((answer, failure) -> game.execute(() -> {
            if (generation != list.generation) return;
            list.loading = false;
            if (failure != null) {
                list.problem = describe(failure);
                return;
            }
            List<MarketOffer> found = accept(answer.offers(), onlyReadable);
            Map<String, MarketOffer> merged = new LinkedHashMap<>();
            if (page > 0) list.offers.forEach(offer -> merged.put(offer.id(), offer));
            found.forEach(offer -> merged.put(offer.id(), offer));
            list.offers = new ArrayList<>(merged.values());
            list.pages = page + 1;
            list.more = hasMore(answer.source());
            list.notice = MapartMarketApi.takeFallbackNotice(list.filter, page);
        }));
    }

    /** An answer of the server together with the offers in it. */
    private record Answer(JsonObject source, List<MarketOffer> offers) {}

    /** Does the work on another thread and hands the result over on the game thread. */
    private <T> void inBackground(Supplier<T> work, Consumer<T> done) {
        try {
            CompletableFuture.supplyAsync(work, OPMaticaClient.getExecutor()).thenAccept(result -> game.execute(() -> done.accept(result)));
        } catch (RejectedExecutionException shuttingDown) {
            // Nobody looks at the market any more.
        }
    }

    /** Remembers offers for the search and returns the ones that can be shown. */
    private List<MarketOffer> accept(List<MarketOffer> offers, boolean onlyReadable) {
        List<MarketOffer> shown = new ArrayList<>();
        for (MarketOffer offer : offers) {
            if (!offer.maps().isEmpty()) known.put(offer.id(), offer);
            if (!onlyReadable || !offer.maps().isEmpty()) shown.add(offer);
        }
        return shown;
    }

    /** The offers of an answer. Works on any thread. */
    private List<MarketOffer> read(JsonObject response) {
        List<MarketOffer> offers = new ArrayList<>();
        if (response == null || !response.has("listings") || !response.get("listings").isJsonArray()) return offers;
        for (JsonElement value : response.getAsJsonArray("listings")) {
            try {
                MarketOffer offer = value.isJsonObject() ? decode(value.getAsJsonObject()) : null;
                if (offer != null && !offer.isExpired()) offers.add(offer);
            } catch (RuntimeException unreadable) {
                // Skip only this offer. The others stay available.
            }
        }
        return offers;
    }

    private MarketOffer decode(JsonObject json) {
        String id = MarketOffer.text(json, "id");
        Object registries = game.registries();
        Decoded known = DECODED.get(id);
        if (known != null && known.registries() == registries && known.source().equals(json)) return known.offer();
        // Every offer from before a change of the server would keep all data of the old one alive.
        if (known != null && registries != null && known.registries() != registries) DECODED.clear();
        MarketOffer offer = MarketOffer.read(json, game::decode);
        if (offer != null && registries != null && !offer.maps().isEmpty()) DECODED.put(id, new Decoded(json, registries, offer));
        return offer;
    }

    private static boolean hasMore(JsonObject response) {
        return MarketOffer.hasValue(response, "has_more") && response.get("has_more").getAsBoolean();
    }

    /** The current state of an offer, or null once it was deleted. */
    public MarketOffer find(MarketOffer offer) {
        addPictures();
        MarketOffer newest = known.get(offer.id());
        return newest != null || !offer.maps().isEmpty() ? newest : offer;
    }

    // ---- Search ----------------------------------------------------------------------------------------------

    private void loadKnown() {
        if (knownLoaded) return;
        knownLoaded = true;
        int version = knownVersion;
        inBackground(this::readKnown, offers -> {
            // What has arrived from the server in the meantime is newer.
            if (version == knownVersion) offers.stream().filter(offer -> !offer.maps().isEmpty()).forEach(offer -> known.putIfAbsent(offer.id(), offer));
        });
    }

    private List<MarketOffer> readKnown() {
        return MapartMarketApi.cachedPages(ALL).stream().flatMap(page -> read(page).stream()).toList();
    }

    /** Offers of the chosen category whose name, seller or maps contain the text. Covers what was loaded before. */
    public List<MarketOffer> search(String input) {
        loadKnown();
        String text = input.strip().toLowerCase(Locale.ROOT);
        String query = text.startsWith("@") ? text.substring(1) : text;
        return known.values().stream().filter(offer -> (category.equals(ALL) || category.equals(offer.category()))
                && offer.searchText().contains(query)).toList();
    }

    /** True when the search covers every offer of the market. */
    public boolean isComplete() { return complete; }
    public boolean isRefreshing() { return refreshing; }

    /** Loads every offer of the market again. */
    public void refreshAll(Consumer<String> done) {
        if (refreshing) return;
        refreshing = true;
        MapartMarketApi.refreshAllListings(ALL).thenApply(ignored -> {
            fillCategoryCache();
            return readKnown();
        }).whenComplete((offers, failure) -> game.execute(() -> {
            refreshing = false;
            if (failure == null) {
                known.clear();
                knownVersion++;
                knownLoaded = true;
                accept(offers, true);
                complete = true;
                // Everything is here, so the list needs no request of its own.
                browsed.generation++;
                browsed.started = true;
                browsed.loading = browsed.more = false;
                browsed.notice = browsed.problem = null;
                browsed.offers = new ArrayList<>(search(""));
            }
            done.accept(failure == null ? null : describe(failure));
        }));
    }

    /** The categories are parts of the complete list, so they need no requests of their own. */
    private static void fillCategoryCache() {
        Map<String, JsonArray> sorted = new LinkedHashMap<>();
        CATEGORIES.forEach(category -> sorted.put(category, new JsonArray()));
        for (JsonObject page : MapartMarketApi.cachedPages(ALL)) {
            if (!page.has("listings") || !page.get("listings").isJsonArray()) continue;
            for (JsonElement value : page.getAsJsonArray("listings")) {
                if (!value.isJsonObject()) continue;
                JsonArray target = sorted.get(MarketOffer.text(value.getAsJsonObject(), "category"));
                if (target != null) target.add(value);
            }
        }
        sorted.forEach((category, offers) -> {
            for (int page = 0; page == 0 || page * MapartMarketApi.PAGE_SIZE < offers.size(); page++) {
                int from = page * MapartMarketApi.PAGE_SIZE, to = Math.min(offers.size(), from + MapartMarketApi.PAGE_SIZE);
                JsonArray part = new JsonArray();
                for (int i = from; i < to; i++) part.add(offers.get(i));
                JsonObject data = new JsonObject();
                data.addProperty("page", page);
                data.addProperty("has_more", to < offers.size());
                data.add("listings", part);
                MapartMarketApi.cachePage(category, page, data);
            }
        });
    }

    // ---- Changing offers -------------------------------------------------------------------------------------

    /** Every method below reports null, or what went wrong. */
    public void create(Draft draft, Consumer<String> done) {
        JsonObject body = new JsonObject();
        JsonArray maps;
        try {
            maps = encode(draft.maps(), draft.layout());
        } catch (Exception e) {
            done.accept(describe(e));
            return;
        }
        JsonObject first = maps.get(0).getAsJsonObject();
        body.addProperty("title", draft.title());
        body.addProperty("description", "");
        body.addProperty("item_id", first.get("item_id").getAsString());
        body.addProperty("item_data", first.get("item_data").getAsString());
        body.add("bundle_items", maps);
        body.addProperty("category", draft.category());
        body.addProperty("swarp", draft.shop() == null ? draft.swarp() : draft.shop().swarp());
        body.addProperty("price_mode", draft.perMap() ? "per_map" : "bundle");
        body.addProperty("location_type", draft.plotOwner().isEmpty() ? "plot_id" : "player_plot");
        body.addProperty("location_value", draft.shop() == null ? draft.plotOwner() : draft.shop().id());
        body.addProperty("quantity", draft.quantity());
        body.addProperty("price", draft.price());
        body.addProperty("duration_days", draft.days());
        if (draft.shop() != null) body.addProperty("shop_id", draft.shop().id());
        finish(MapartMarketApi.createListing(body), done, result -> {
            usageRequested = false;
            complete = false;
            setCategory(draft.category());
            loadAgain();
        });
    }

    /** Whether other players only see a small preview of this offer and the game cannot help. */
    public boolean lacksPictures(MarketOffer offer) {
        return offer.maps().stream().anyMatch(map -> MapPixels.isMissing(map) && MapPixels.of(map) == null);
    }

    /** Adds the pictures to own offers from older versions of the mod as soon as the game knows them. */
    private void addPictures() {
        long now = System.currentTimeMillis();
        if (now < nextPictureCheck) return;
        nextPictureCheck = now + PICTURE_CHECK_MS;
        if (game.uploadProblem() != null) return;
        for (MarketOffer offer : List.copyOf(known.values())) {
            if (!isOwn(offer) || offer.isExpired()) continue;
            if (offer.maps().stream().noneMatch(map -> MapPixels.isMissing(map) && MapPixels.of(map) != null)) continue;
            // Pictures that were sent before have to be part of the next request as well.
            long found = offer.maps().stream().filter(map -> MapPixels.of(map) != null).count();
            if (found <= SENT_PICTURES.getOrDefault(offer.id(), 0L)) continue;
            SENT_PICTURES.put(offer.id(), found);
            JsonArray maps = new JsonArray();
            try {
                for (ItemStack map : offer.maps()) {
                    JsonObject item = new JsonObject();
                    item.addProperty("item_id", MapartItemData.itemId(map));
                    item.addProperty("item_data", MapPixels.withPicture(map));
                    maps.add(item);
                }
            } catch (IOException | RuntimeException unreadable) {
                continue;
            }
            // Nobody has asked for this, so a failure stays silent. The preview is still there.
            finish(MapartMarketApi.replaceMaps(offer.id(), maps), problem -> {}, result -> offer.maps().forEach(MapPixels::markStored));
        }
    }

    private JsonArray encode(List<ItemStack> maps, MapLayout layout) throws Exception {
        JsonArray result = new JsonArray();
        for (ItemStack map : maps) {
            JsonObject item = new JsonObject();
            item.addProperty("item_id", MapartItemData.itemId(map));
            String data = game.encode(map);
            // The server compares the first map with other offers, so the places go into the last one.
            if (maps.size() > 1 && result.size() == maps.size() - 1) data = layout.writeTo(data);
            item.addProperty("item_data", data);
            result.add(item);
        }
        return result;
    }

    public void update(MarketOffer offer, long price, int quantity, Consumer<String> done) {
        finish(MapartMarketApi.updateListing(offer.id(), price, quantity), done, result -> {
            known.computeIfPresent(offer.id(), (id, old) -> old.withStock(price, quantity));
            for (OfferList list : lists()) {
                list.offers.replaceAll(old -> old.id().equals(offer.id()) ? old.withStock(price, quantity) : old);
            }
        });
    }

    public void delete(MarketOffer offer, Consumer<String> done) {
        finish(MapartMarketApi.deleteListing(offer.id()), done, result -> {
            known.remove(offer.id());
            for (OfferList list : lists()) list.offers.removeIf(old -> old.id().equals(offer.id()));
            // The following pages have moved up by one place.
            loadAgain();
        });
    }

    private List<OfferList> lists() { return shopOffers == null ? List.of(browsed) : List.of(browsed, shopOffers); }

    private void loadAgain() {
        for (OfferList list : lists()) {
            list.started = false;
            list.generation++;
        }
    }

    private void finish(CompletableFuture<JsonObject> request, Consumer<String> done, Consumer<JsonObject> success) {
        request.whenComplete((result, failure) -> game.execute(() -> {
            if (failure == null) success.accept(result);
            done.accept(failure == null ? null : describe(failure));
        }));
    }

    // ---- Shops -----------------------------------------------------------------------------------------------

    /** The player's shops. Starts loading them when needed. */
    public List<MarketShop> shops() {
        if (!shopsStarted) {
            JsonObject cached = MapartMarketApi.getCachedShops();
            if (cached != null) shops = decodeShops(cached);
            loadShops(false);
        }
        return shops;
    }

    public List<MarketShop> searchShops(String input) {
        String query = input.strip().toLowerCase(Locale.ROOT).replaceFirst("^/?sw(\\s+|$)", "");
        return shops().stream().filter(shop -> shop.matches(query)).toList();
    }

    public boolean areShopsLoading() { return shopsLoading; }
    public String shopsProblem() { return shopsProblem; }

    public void reloadShops() { loadShops(true); }

    private void loadShops(boolean force) {
        if (shopsLoading) return;
        shopsStarted = true;
        shopsLoading = true;
        shopsProblem = null;
        MapartMarketApi.shops(force).whenComplete((result, failure) -> game.execute(() -> {
            shopsLoading = false;
            if (failure != null) shopsProblem = describe(failure);
            else if (!result.has("shops") || !result.get("shops").isJsonArray()) shopsProblem = Ui.t("market.error.invalid");
            else shops = decodeShops(result);
        }));
    }

    private List<MarketShop> decodeShops(JsonObject response) {
        List<MarketShop> found = new ArrayList<>();
        if (!response.has("shops") || !response.get("shops").isJsonArray()) return found;
        for (JsonElement value : response.getAsJsonArray("shops")) {
            MarketShop shop = value.isJsonObject() ? MarketShop.read(value.getAsJsonObject(), game::decode) : null;
            if (shop != null) found.add(shop);
        }
        return List.copyOf(found);
    }

    public void createShop(String name, String swarp, String description, List<ItemStack> icons, MapLayout layout, Consumer<String> done) {
        JsonArray maps;
        try {
            maps = encode(icons, layout);
        } catch (Exception e) {
            done.accept(describe(e));
            return;
        }
        finish(MapartMarketApi.createShop(name, swarp, description, maps), done, result -> {
            MarketShop created = MarketShop.read(result, game::decode);
            if (created == null) return;
            List<MarketShop> updated = new ArrayList<>(shops);
            updated.removeIf(shop -> shop.id().equals(created.id()));
            updated.addFirst(created);
            shops = List.copyOf(updated);
        });
    }

    /** Deletes the shop together with its offers. */
    public void deleteShop(MarketShop shop, Consumer<String> done) {
        finish(MapartMarketApi.deleteShop(shop.id()), done, result -> {
            shops = shops.stream().filter(old -> !old.id().equals(shop.id())).toList();
            // The names of a player's shops are all different.
            Predicate<MarketOffer> inShop = offer -> isOwn(offer) && offer.shopName().equals(shop.name());
            known.values().removeIf(inShop);
            for (OfferList list : lists()) list.offers.removeIf(inShop);
            loadAgain();
        });
    }

    // ---- Account ---------------------------------------------------------------------------------------------

    /** Used uploads, or null while they are unknown. May be called in every frame. */
    public Usage usage() {
        if (!usageRequested && System.currentTimeMillis() >= nextUsageRequest) {
            usageRequested = true;
            MapartMarketApi.usage().whenComplete((result, failure) -> game.execute(() -> {
                try {
                    if (failure != null) throw new IllegalStateException(failure);
                    JsonObject own = result.getAsJsonObject("independent"), shop = result.getAsJsonObject("shop");
                    usage = new Usage(own.get("used").getAsInt(), own.get("limit").getAsInt(),
                            shop.get("used").getAsInt(), shop.get("limit").getAsInt());
                } catch (RuntimeException unavailable) {
                    usageRequested = false;
                    nextUsageRequest = System.currentTimeMillis() + USAGE_RETRY_MS;
                }
            }));
        }
        return usage;
    }

    static String describe(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String message = cause.getMessage();
        return message == null || message.isBlank() ? Ui.t("market.error.unavailable") : message;
    }
}
