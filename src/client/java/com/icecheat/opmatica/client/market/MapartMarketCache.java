package com.icecheat.opmatica.client.market;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.icecheat.opmatica.client.OPMaticaClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/** Small local read cache; it never stores the bearer token. */
public final class MapartMarketCache {
    private static final Gson GSON = new Gson();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("opmatica-market-cache.json");
    private static final ConcurrentHashMap<String, Cached> CACHE = new ConcurrentHashMap<>();
    private static final AtomicBoolean SAVE_QUEUED = new AtomicBoolean();
    private static final Object WRITE_LOCK = new Object();
    private static volatile boolean loaded;

    public static JsonObject get(String key) {
        try {
            load();
            Cached cached = CACHE.get(key);
            return cached == null || cached.data == null ? null : cached.data.deepCopy();
        } catch (RuntimeException corruptEntry) {
            CACHE.remove(key);
            return null;
        }
    }

    /** Like {@link #get}, but null when the entry is older than the given age. */
    public static JsonObject getFresh(String key, long maxAgeMs) {
        load();
        Cached cached = CACHE.get(key);
        if (cached == null) return null;
        long age = System.currentTimeMillis() - cached.updatedAt;
        return age >= 0 && age < maxAgeMs ? get(key) : null;
    }

    public static void put(String key, JsonObject data) {
        load();
        CACHE.put(key, new Cached(System.currentTimeMillis(), data.deepCopy()));
        save();
    }

    /** Changes the content of an existing entry without making it younger. */
    public static void replace(String key, JsonObject data) {
        load();
        if (CACHE.computeIfPresent(key, (k, cached) -> new Cached(cached.updatedAt, data.deepCopy())) != null) save();
    }

    /** The entries stay available as a fallback, but the next read asks the server again. */
    public static void markStale(Predicate<String> keys) {
        load();
        CACHE.replaceAll((key, cached) -> keys.test(key) ? new Cached(0, cached.data) : cached);
        save();
    }

    public static void updateListing(JsonObject update) {
        load();
        CACHE.replaceAll((key, cached) -> {
            if (!key.contains("/api/market/listings?") || cached.data == null) return cached;
            JsonObject data = cached.data.deepCopy();
            if (!data.has("listings")) return cached;
            var listings = data.getAsJsonArray("listings");
            for (var element : listings) {
                JsonObject listing = element.getAsJsonObject();
                if (listing.has("id") && listing.get("id").getAsString().equals(update.get("id").getAsString())) {
                    listing.add("price", update.get("price").deepCopy());
                    listing.add("quantity", update.get("quantity").deepCopy());
                }
            }
            return new Cached(cached.updatedAt, data);
        });
        save();
    }

    static void removeMatching(JsonArray entries, String field, String value) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (MarketOffer.text(entries.get(i).getAsJsonObject(), field).equals(value)) entries.remove(i);
        }
    }

    /** Removes the offers with this value, for example those of a shop. */
    static void removeListings(String field, String value) {
        load();
        CACHE.replaceAll((key, cached) -> {
            if (!key.contains("/api/market/listings?") || cached.data == null) return cached;
            JsonObject data = cached.data.deepCopy();
            if (data.has("listings")) removeMatching(data.getAsJsonArray("listings"), field, value);
            // The following offers have moved up by one place, so every page has to be read again.
            return new Cached(0, data);
        });
        save();
    }

    /** Reads the stored answers in the background, so that the interface does not wait for them. */
    public static void preload() { OPMaticaClient.getExecutor().execute(MapartMarketCache::load); }

    private static void load() {
        if (!loaded) readFile();
    }

    private static synchronized void readFile() {
        if (loaded) return;
        if (Files.exists(FILE)) read();
        loaded = true;
    }

    private static void read() {
        try (Reader reader = Files.newBufferedReader(FILE)) {
            CacheFile stored = GSON.fromJson(reader, CacheFile.class);
            if (stored != null && stored.entries != null) CACHE.putAll(stored.entries);
        } catch (Exception ignored) {
            // A broken cache is ignored; the next successful read replaces it.
        }
    }

    /** Collects bursts of changes into one write on a worker thread. */
    private static void save() {
        if (!SAVE_QUEUED.compareAndSet(false, true)) return;
        try {
            OPMaticaClient.getExecutor().schedule(MapartMarketCache::writeFile, 1, TimeUnit.SECONDS);
        } catch (RejectedExecutionException shuttingDown) {
            writeFile();
        }
    }

    private static void writeFile() {
        SAVE_QUEUED.set(false);
        // Not the lock for reading, because the game thread may need that one.
        synchronized (WRITE_LOCK) {
            write();
        }
    }

    private static void write() {
        Path temporary = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        try {
            Files.createDirectories(FILE.getParent());
            try (Writer writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(new CacheFile(CACHE), writer);
            }
            Files.move(temporary, FILE, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
            // Cache persistence is best effort and must never block the GUI.
        }
    }

    private record Cached(long updatedAt, JsonObject data) {}
    private record CacheFile(ConcurrentHashMap<String, Cached> entries) {}

    private MapartMarketCache() {}
}
