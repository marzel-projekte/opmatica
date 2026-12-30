package com.icecheat.opmatica.client.easymarket;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The items that the market of OPSUCHT trades. The list hardly ever changes, so it is kept on disk and only read again
 * every few hours, and only when somebody needs it.
 */
public final class MarketCache {
    private static final String API_URL = "https://api.opsucht.net/market/items";
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("opmatica-market-items.json");
    private static final long FRESH_MS = 6 * 60 * 60_000L;
    private static final long RETRY_MS = 5 * 60_000L;

    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static volatile Set<String> materials = Set.of();
    private static volatile long lastFetchMs;
    private static volatile long nextAttemptMs;
    private static volatile String lastError;
    private static volatile boolean loaded;

    /** Gets the list in the background when it is missing or old. Without permission only the stored one is read. May be called in every frame. */
    public static void keepFresh() {
        long now = System.currentTimeMillis();
        if (loaded && (isFresh(now) || now < nextAttemptMs || !isAllowed()) || !BUSY.compareAndSet(false, true)) return;
        try {
            OPMaticaClient.getNetworkExecutor().execute(() -> {
                try {
                    if (!loaded) load();
                    loaded = true;
                    if (isAllowed() && !isFresh(System.currentTimeMillis())) fetch();
                } finally {
                    BUSY.set(false);
                }
            });
        } catch (RuntimeException shuttingDown) {
            BUSY.set(false);
        }
    }

    public static boolean isAllowed() { return Online.isAllowed(Online.Service.ITEMS); }

    private static boolean isFresh(long now) { return lastFetchMs > 0 && now >= lastFetchMs && now - lastFetchMs < FRESH_MS; }

    private static void load() {
        if (Files.notExists(FILE)) return;
        try {
            JsonObject stored = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
            Set<String> found = new HashSet<>();
            for (JsonElement name : stored.getAsJsonArray("items")) found.add(name.getAsString());
            long updated = stored.get("updated").getAsLong();
            if (found.isEmpty()) return;
            materials = found;
            lastFetchMs = updated;
        } catch (IOException | RuntimeException broken) {
            // The next answer replaces it.
        }
    }

    private static void fetch() {
        nextAttemptMs = System.currentTimeMillis() + RETRY_MS;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(API_URL)).timeout(Duration.ofSeconds(10))
                    .header("Accept", "application/json").GET().build();
            HttpResponse<String> response = Http.send(request, HttpResponse.BodyHandlers.ofString(), Online.Service.ITEMS);
            if (response.statusCode() != 200) {
                lastError = "HTTP " + response.statusCode();
                return;
            }
            Set<String> found = new HashSet<>();
            for (JsonElement element : JsonParser.parseString(response.body()).getAsJsonArray()) {
                if (element.isJsonObject() && element.getAsJsonObject().has("material")) {
                    found.add(element.getAsJsonObject().get("material").getAsString().toUpperCase(Locale.ROOT));
                }
            }
            materials = found;
            lastFetchMs = System.currentTimeMillis();
            lastError = null;
            if (!found.isEmpty()) save(found, lastFetchMs);
        } catch (IOException e) {
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            lastError = "Parse error: " + e.getMessage();
        }
    }

    private static void save(Set<String> found, long updated) {
        JsonArray items = new JsonArray();
        found.stream().sorted().forEach(items::add);
        JsonObject stored = new JsonObject();
        stored.addProperty("updated", updated);
        stored.add("items", items);
        Path temporary = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        try {
            Files.write(temporary, stored.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, FILE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // Then the next start asks again.
        }
    }

    public static boolean hasMaterial(String material) { return materials.contains(material.toUpperCase(Locale.ROOT)); }

    public static int getCacheSize() { return materials.size(); }
    public static long getLastFetchMs() { return lastFetchMs; }
    public static String getLastError() { return lastError; }
    public static boolean isReady() { return lastFetchMs > 0; }

    private MarketCache() {}
}
