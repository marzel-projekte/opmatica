package com.icecheat.opmatica.client.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Language;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class MapartMarketApi {
    private static final ConcurrentHashMap<String, Long> NEXT_ALLOWED_REQUEST = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> FALLBACK_NOTICES = new ConcurrentHashMap<>();
    private static final long MIN_READ_INTERVAL_MS = 15_000;
    /** How long an answer is used again without asking the server. The refresh button asks earlier. */
    private static final long LISTINGS_FRESH_MS = 30 * 60_000;
    private static final long REFRESH_ALL_FRESH_MS = 60_000;
    private static final long ACCOUNT_FRESH_MS = 24 * 60 * 60_000;
    /** The server may hand out the previous offers for up to two minutes when its cache could not be cleared. */
    private static final long SERVER_CACHE_MS = 150_000;
    private static volatile long lastOwnChange;

    /** Offers per request, the most the server allows. */
    public static final int PAGE_SIZE = 20;

    static String categoryFilter(String category) { return "category=" + category; }
    static String shopFilter(String shopId) { return "shop_id=" + URLEncoder.encode(shopId, StandardCharsets.UTF_8); }

    private static String listingsPath(String filter, int page) {
        return "/api/market/listings?" + filter + "&page=" + page + "&limit=" + PAGE_SIZE;
    }

    private static String listingsKey(String filter, int page) { return MarketAuth.getApiBase() + listingsPath(filter, page); }

    private static boolean isListingsKey(String key) { return key.contains("/api/market/listings?"); }

    /** One page of the offers that match the filter, see {@link #categoryFilter} and {@link #shopFilter}. */
    static CompletableFuture<JsonObject> listings(String filter, int page) { return listings(filter, page, false); }

    /** @param force asks the server even when the last answer is still fresh */
    static CompletableFuture<JsonObject> listings(String filter, int page, boolean force) {
        return freshOr(() -> force ? null : freshListings(filter, page), () -> {
            if (page == 0) {
                // The other pages belong to the old first page.
                String samePages = MarketAuth.getApiBase() + "/api/market/listings?" + filter + "&";
                boolean allowed = canRead(listingsKey(filter, page), System.currentTimeMillis());
                if (allowed) MapartMarketCache.markStale(key -> force ? isListingsKey(key) : key.startsWith(samePages));
            }
            return request("GET", listingsPath(filter, page), null, false, true);
        });
    }

    private static JsonObject freshListings(String filter, int page) {
        JsonObject known = MapartMarketCache.getFresh(listingsKey(filter, page), LISTINGS_FRESH_MS);
        return known != null ? known : fromCompleteList(filter, page);
    }

    /** Categories and shops are parts of the complete list. While all of it is fresh, they need no request of their own. */
    private static JsonObject fromCompleteList(String filter, int page) {
        int separator = filter.indexOf('=');
        String field = filter.substring(0, separator);
        String wanted = URLDecoder.decode(filter.substring(separator + 1), StandardCharsets.UTF_8);
        if (field.equals("category") && wanted.equals("all")) return null;
        JsonArray matches = new JsonArray();
        boolean more = true;
        for (int i = 0; more; i++) {
            JsonObject part = MapartMarketCache.getFresh(listingsKey(categoryFilter("all"), i), LISTINGS_FRESH_MS);
            if (part == null || !part.has("listings") || !part.get("listings").isJsonArray()) return null;
            for (JsonElement offer : part.getAsJsonArray("listings")) {
                if (offer.isJsonObject() && MarketOffer.text(offer.getAsJsonObject(), field).equals(wanted)) matches.add(offer);
            }
            more = part.has("has_more") && part.get("has_more").getAsBoolean();
        }
        int from = page * PAGE_SIZE, to = Math.min(matches.size(), from + PAGE_SIZE);
        JsonArray offers = new JsonArray();
        for (int i = from; i < to; i++) offers.add(matches.get(i));
        JsonObject result = new JsonObject();
        result.addProperty("page", page);
        result.addProperty("has_more", to < matches.size());
        result.add("listings", offers);
        return result;
    }

    /** Looks for a usable answer on a worker thread and sends the request only when there is none. */
    private static CompletableFuture<JsonObject> freshOr(Supplier<JsonObject> known, Supplier<CompletableFuture<JsonObject>> request) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return known.get();
                } catch (RuntimeException brokenEntry) {
                    return null;
                }
            }, com.icecheat.opmatica.client.OPMaticaClient.getExecutor())
                    .thenCompose(answer -> answer != null ? CompletableFuture.completedFuture(answer) : request.get());
        } catch (RuntimeException schedulingFailure) {
            return CompletableFuture.failedFuture(new IllegalStateException(t("error.unavailable")));
        }
    }

    /** The last answer for this page, or null. */
    static JsonObject cachedListings(String filter, int page) { return MapartMarketCache.get(listingsKey(filter, page)); }

    /** Explicit refresh path: walks every page and persists each response for offline search/fallback. */
    static CompletableFuture<Void> refreshAllListings(String category) { return refreshListingsPage(category, 0); }

    private static CompletableFuture<Void> refreshListingsPage(String category, int page) {
        String filter = categoryFilter(category);
        return freshOr(() -> MapartMarketCache.getFresh(listingsKey(filter, page), REFRESH_ALL_FRESH_MS),
                () -> request("GET", listingsPath(filter, page), null, false).thenApply(result -> {
                    MapartMarketCache.put(listingsKey(filter, page), result);
                    return result;
                })).thenCompose(result -> {
            boolean more = result.has("has_more") && result.get("has_more").getAsBoolean();
            if (!more || page >= 999) return CompletableFuture.completedFuture(null);
            return refreshListingsPage(category, page + 1);
        });
    }

    static List<JsonObject> cachedPages(String category) {
        List<JsonObject> pages = new ArrayList<>();
        for (int page = 0; page < 1000; page++) {
            JsonObject data = cachedListings(categoryFilter(category), page);
            if (data == null) break;
            pages.add(data);
            if (!data.has("has_more") || !data.get("has_more").getAsBoolean()) break;
        }
        return pages;
    }

    static void cachePage(String category, int page, JsonObject data) {
        MapartMarketCache.put(listingsKey(categoryFilter(category), page), data);
    }

    /** The used uploads of the account. Signs in only when they are not known yet. */
    static CompletableFuture<JsonObject> usage() {
        return freshOr(MapartMarketApi::freshUsage, () -> request("GET", "/api/market/usage", null, true).thenApply(result -> {
            String key = accountCacheKey("/api/market/usage");
            if (key != null) MapartMarketCache.put(key, result);
            return result;
        }));
    }

    private static JsonObject freshUsage() {
        String key = accountCacheKey("/api/market/usage");
        JsonObject known = key == null ? null : MapartMarketCache.getFresh(key, ACCOUNT_FRESH_MS);
        if (known == null) return null;
        long now = System.currentTimeMillis() / 1000;
        for (String part : List.of("independent", "shop")) {
            if (known.getAsJsonObject(part).get("resets_at").getAsLong() <= now) return null;
        }
        return known;
    }

    /** Counts an upload in the known numbers, so they need not be read again. */
    private static void countUpload(boolean withShop) {
        String key = accountCacheKey("/api/market/usage");
        JsonObject known = key == null ? null : MapartMarketCache.get(key);
        if (known == null) return;
        try {
            JsonObject part = known.getAsJsonObject(withShop ? "shop" : "independent");
            part.addProperty("used", part.get("used").getAsInt() + 1);
            part.addProperty("remaining", Math.max(0, part.get("remaining").getAsInt() - 1));
            MapartMarketCache.replace(key, known);
        } catch (RuntimeException brokenEntry) {
            forgetUsage();
        }
    }

    private static void forgetUsage() {
        String key = accountCacheKey("/api/market/usage");
        if (key != null) MapartMarketCache.markStale(key::equals);
    }

    static CompletableFuture<JsonObject> shops() { return shops(false); }

    /** @param force asks the server even when the last answer is still fresh */
    static CompletableFuture<JsonObject> shops(boolean force) {
        return freshOr(() -> {
            String key = force ? null : accountCacheKey("/api/market/shops");
            return key == null ? null : MapartMarketCache.getFresh(key, ACCOUNT_FRESH_MS);
        }, () -> request("GET", "/api/market/shops", null, true).thenApply(result -> {
            cacheShops(result);
            return result;
        }));
    }

    static CompletableFuture<JsonObject> createShop(String name, String swarp, String description, JsonArray icons) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("swarp", swarp);
        body.addProperty("description", description);
        if (!icons.isEmpty()) {
            JsonObject first = icons.get(0).getAsJsonObject();
            body.add("icon_items", icons);
            body.addProperty("icon_item_id", first.get("item_id").getAsString());
            body.addProperty("icon_item_data", first.get("item_data").getAsString());
        }
        return request("POST", "/api/market/shops", body, true).thenApply(created -> {
            JsonObject cached = getCachedShops();
            // Without a known list the new shop alone would look like the complete one.
            if (cached != null && cached.has("shops") && cached.get("shops").isJsonArray()) {
                cached.getAsJsonArray("shops").add(created.deepCopy());
                MapartMarketCache.replace(accountCacheKey("/api/market/shops"), cached);
            }
            return created;
        });
    }

    /** The server deletes the offers of the shop as well. */
    static CompletableFuture<JsonObject> deleteShop(String id) {
        return request("DELETE", "/api/market/shops/" + id, null, true).thenApply(result -> {
            JsonObject cached = getCachedShops();
            if (cached != null && cached.has("shops") && cached.get("shops").isJsonArray()) {
                MapartMarketCache.removeMatching(cached.getAsJsonArray("shops"), "id", id);
                MapartMarketCache.replace(accountCacheKey("/api/market/shops"), cached);
            }
            MapartMarketCache.removeListings("shop_id", id);
            listingsChanged();
            return result;
        });
    }

    static JsonObject getCachedShops() {
        String key = accountCacheKey("/api/market/shops");
        return key == null ? null : MapartMarketCache.get(key);
    }

    private static void cacheShops(JsonObject response) {
        String key = accountCacheKey("/api/market/shops");
        if (key != null && response != null && response.has("shops") && response.get("shops").isJsonArray()) {
            MapartMarketCache.put(key, response);
        }
    }

    private static String accountCacheKey(String path) {
        try {
            var uuid = MinecraftClient.getInstance().getSession().getUuidOrNull();
            return uuid == null ? null : MarketAuth.getApiBase() + path + "?owner=" + uuid;
        } catch (RuntimeException unavailableClient) {
            return null;
        }
    }

    static CompletableFuture<JsonObject> createListing(JsonObject body) {
        return request("POST", "/api/market/listings", body, true);
    }

    static CompletableFuture<JsonObject> deleteListing(String id) {
        return request("DELETE", "/api/market/listings/" + id, null, true).thenApply(result -> {
            MapartMarketCache.removeListings("id", id);
            return result;
        });
    }

    static CompletableFuture<JsonObject> updateListing(String id, long price, int quantity) {
        JsonObject body = new JsonObject();
        body.addProperty("price", price);
        body.addProperty("quantity", quantity);
        return request("PATCH", "/api/market/listings/" + id, body, true);
    }

    /** Replaces the data of all maps of an own offer. */
    static CompletableFuture<JsonObject> replaceMaps(String id, JsonArray maps) {
        JsonObject body = new JsonObject();
        body.add("bundle_items", maps);
        return request("PUT", "/api/market/listings/" + id + "/maps", body, true).thenApply(result -> {
            MapartMarketCache.markStale(MapartMarketApi::isListingsKey);
            return result;
        });
    }

    /** Says once why this page came from the cache, or null. */
    static String takeFallbackNotice(String filter, int page) { return FALLBACK_NOTICES.remove(listingsKey(filter, page)); }

    private static CompletableFuture<JsonObject> request(String method, String path, JsonObject body, boolean authenticated) {
        return request(method, path, body, authenticated, false);
    }

    private static CompletableFuture<JsonObject> request(String method, String path, JsonObject body, boolean authenticated, boolean limitedRead) {
        try {
            return CompletableFuture.supplyAsync(() -> {
            try {
                String cacheKey = MarketAuth.getApiBase() + path;
                if (limitedRead) {
                    JsonObject cached = MapartMarketCache.get(cacheKey);
                    long now = System.currentTimeMillis();
                    if (!allowRead(cacheKey, now)) {
                        if (cached != null) {
                            FALLBACK_NOTICES.put(cacheKey, t("notice.recent"));
                            return cached;
                        }
                        throw new IllegalStateException(t("error.wait"));
                    }
                }
                HttpResponse<String> response;
                try {
                    response = send(method, bypassServerCache(method, path), body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8),
                            "application/json", authenticated, Duration.ofSeconds(15), HttpResponse.BodyHandlers.ofString());
                } catch (java.net.http.HttpTimeoutException e) {
                    if (limitedRead) {
                        JsonObject cached = MapartMarketCache.get(cacheKey);
                        if (cached != null) {
                            FALLBACK_NOTICES.put(cacheKey, t("notice.timeout"));
                            return cached;
                        }
                    }
                    throw new IllegalStateException(t("error.timeout"));
                } catch (java.io.IOException e) {
                    if (limitedRead) {
                        JsonObject cached = MapartMarketCache.get(cacheKey);
                        if (cached != null) {
                            FALLBACK_NOTICES.put(cacheKey, t("notice.offline"));
                            return cached;
                        }
                    }
                    throw new IllegalStateException(t("error.offline"));
                }
                JsonObject result;
                try {
                    result = response.statusCode() == 204 ? new JsonObject()
                            : JsonParser.parseString(response.body()).getAsJsonObject();
                } catch (Exception e) {
                    if (response.statusCode() == 429) {
                        if (limitedRead) {
                            JsonObject cached = MapartMarketCache.get(cacheKey);
                            if (cached != null) {
                                FALLBACK_NOTICES.put(cacheKey, t("notice.limit"));
                                return cached;
                            }
                        }
                        throw new IllegalStateException(t("error.limit"));
                    }
                    if (response.statusCode() >= 500) {
                        if (limitedRead) {
                            JsonObject cached = MapartMarketCache.get(cacheKey);
                            if (cached != null) {
                                FALLBACK_NOTICES.put(cacheKey, t("notice.disturbed"));
                                return cached;
                            }
                        }
                        throw new IllegalStateException(t("error.disturbed"));
                    }
                    throw new IllegalStateException(t("error.invalid"));
                }
                boolean upload = "POST".equals(method) && path.equals("/api/market/listings");
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    if (upload && response.statusCode() == 429) forgetUsage();
                    if (response.statusCode() == 401) {
                        throw new IllegalStateException(Text.translatable("opmatica.market.session_rejected").getString());
                    }
                    if (limitedRead && (response.statusCode() == 429 || response.statusCode() >= 500)) {
                        JsonObject cached = MapartMarketCache.get(cacheKey);
                        if (cached != null) {
                            FALLBACK_NOTICES.put(cacheKey, response.statusCode() == 429
                                    ? t("notice.limit")
                                    : t("notice.disturbed"));
                            return cached;
                        }
                    }
                    if (response.statusCode() == 403) throw new IllegalStateException(t("error.forbidden"));
                    throw new IllegalStateException(describeRefusal(result, response.statusCode()));
                }
                if (limitedRead) {
                    MapartMarketCache.put(cacheKey, result);
                    FALLBACK_NOTICES.remove(cacheKey);
                }
                if ("PATCH".equals(method)) MapartMarketCache.updateListing(result);
                if (upload) {
                    MapartMarketCache.markStale(MapartMarketApi::isListingsKey);
                    countUpload(body != null && body.has("shop_id"));
                }
                if (!"GET".equals(method) && path.startsWith("/api/market/listings")) listingsChanged();
                return result;
            } catch (Exception e) {
                Throwable cause = e;
                while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                String message = cause.getMessage();
                throw new IllegalStateException(message == null || message.isBlank()
                        ? t("error.unavailable")
                        : message, e);
            }
            }, com.icecheat.opmatica.client.OPMaticaClient.getNetworkExecutor());
        } catch (RuntimeException schedulingFailure) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    t("error.unavailable")));
        }
    }

    private static String t(String key, Object... args) {
        return Ui.t("market." + key, args);
    }

    /** The server explains refusals in German or English, so the known ones get a text of the chosen language. */
    static String describeRefusal(JsonObject answer, int status) {
        String key = "opmatica.ui.market.refused." + MarketOffer.text(answer, "error");
        if (Language.getInstance().hasTranslation(key)) return Text.translatable(key).getString();
        String description = MarketOffer.text(answer, "error_description");
        if (!description.isBlank()) return description;
        return status == 429 ? t("error.limit") : t("error.status", status);
    }

    /** Sends one request. A rejected session is renewed once, so an expired hour does not need a game restart. */
    static <T> HttpResponse<T> send(String method, String path, byte[] body, String contentType, boolean authenticated,
                                    Duration timeout, HttpResponse.BodyHandler<T> handler)
            throws java.io.IOException, InterruptedException {
        Online.Service service = path.equals(ReportApi.PATH) ? Online.Service.REPORTS : path.equals(PlayerList.PATH) ? Online.Service.PLAYERS : path.startsWith(OrderApi.BASE) ? Online.Service.ORDERS : Online.Service.MARKET;
        // Checked before the sign-in as well, which the other part of the market may still be allowed to do.
        Online.require(service);
        for (int attempt = 0; ; attempt++) {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(MarketAuth.getApiBase() + path))
                    .timeout(timeout);
            String token = null;
            if (authenticated) {
                token = MarketAuth.requireSessionToken(MinecraftClient.getInstance());
                if (token == null) {
                    String authError = MarketAuth.getLastError();
                    throw new IllegalStateException(authError == null
                            ? Text.translatable("opmatica.market.signing_in").getString() : authError);
                }
                builder.header("Authorization", "Bearer " + token);
            }
            if (body != null) builder.header("Content-Type", contentType);
            builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(body));
            HttpResponse<T> response = Http.send(builder.build(), handler, service);
            if (response.statusCode() != 401 || !authenticated) return response;
            MarketAuth.expireSession(token);
            if (attempt > 0) return response;
        }
    }

    /** Right after an own change the player must see it, even when the server could not clear its cache. */
    private static String bypassServerCache(String method, String path) {
        long change = lastOwnChange;
        boolean listings = "GET".equals(method) && path.startsWith("/api/market/listings?");
        return listings && System.currentTimeMillis() - change < SERVER_CACHE_MS ? path + "&changed=" + change : path;
    }

    /** The lists changed on the server, so the next read may go out immediately. */
    private static void listingsChanged() {
        lastOwnChange = System.currentTimeMillis();
        NEXT_ALLOWED_REQUEST.keySet().removeIf(MapartMarketApi::isListingsKey);
    }

    private static synchronized boolean canRead(String key, long now) {
        Long lastRequest = NEXT_ALLOWED_REQUEST.get(key);
        return lastRequest == null || now - lastRequest >= MIN_READ_INTERVAL_MS;
    }

    private static synchronized boolean allowRead(String key, long now) {
        if (!canRead(key, now)) return false;
        NEXT_ALLOWED_REQUEST.put(key, now);
        return true;
    }

    private MapartMarketApi() {}
}
