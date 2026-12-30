package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.cache.DiskCache;
import com.icecheat.opmatica.client.image.ImageEncoder;
import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.net.Online;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import com.mojang.authlib.properties.Property;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The faces of players, cut out of the skins that Mojang has stored for them. Called from the main thread. */
final class PlayerHeads {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static final int SIZE = 8;
    private static final int MAX_BYTES = 1 << 20;
    private static final long RETRY_NANOS = 120_000_000_000L;

    /** Players hardly ever change their skin. */
    private static final long FRESH_MILLIS = 24 * 60 * 60_000L;
    private static final DiskCache FILES = DiskCache.of("heads", 4L << 20);

    private static final class Entry {
        volatile PixelImage head;
        volatile boolean loading;
        /** Only the files were searched, because the player does not allow more. */
        boolean offline;
        long started;
    }

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Map<UUID, Entry> entries = new HashMap<>();

    PixelImage own() {
        UUID id = client.getSession().getUuidOrNull();
        return id == null ? null : get(id);
    }

    /** Returns null for something that is not the id of a player. */
    PixelImage get(String id) {
        try {
            return get(UUID.fromString(id.length() == 32 ? id.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5") : id));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Returns null until the skin has arrived. */
    private PixelImage get(UUID id) {
        Entry entry = entries.computeIfAbsent(id, key -> new Entry());
        long now = System.nanoTime();
        if (entry.head != null || entry.loading) return entry.head;
        boolean allowed = Online.isAllowed(Online.Service.SKINS);
        if (entry.started != 0 && (allowed ? !entry.offline && now - entry.started < RETRY_NANOS : entry.offline)) return null;
        entry.offline = !allowed;
        entry.started = now;
        entry.loading = true;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                entry.head = stored(id, allowed ? FRESH_MILLIS : Long.MAX_VALUE);
                if (entry.head == null && allowed) FILES.put(id.toString(), ImageEncoder.png(entry.head = load(id)));
            } catch (IOException | RuntimeException e) {
                // An old face is better than none.
                if (entry.head == null) entry.head = stored(id, Long.MAX_VALUE);
                LOGGER.warn("The skin of {} could not be loaded: {}", id, e.toString());
            } finally {
                entry.loading = false;
            }
        });
        return null;
    }

    /** The face from an earlier start, or null when it is missing or older than the given age. */
    private static PixelImage stored(UUID id, long maxAge) {
        byte[] content = FILES.get(id.toString(), maxAge);
        try {
            return content == null ? null : ImageLoader.decode(content, SIZE * SIZE);
        } catch (IOException damaged) {
            return null;
        }
    }

    private PixelImage load(UUID id) throws IOException {
        Online.require(Online.Service.SKINS);
        MinecraftSessionService sessions = client.getApiServices().sessionService();
        // The game has already asked for the profile of its own player.
        Property textures = id.equals(client.getSession().getUuidOrNull()) ? sessions.getPackedTextures(client.getGameProfile()) : null;
        if (textures == null) {
            GameProfile profile = client.getApiServices().profileResolver().getProfileById(id)
                    .orElseThrow(() -> new IOException("Mojang does not know the player or did not answer"));
            textures = sessions.getPackedTextures(profile);
        }
        MinecraftProfileTexture skin = textures == null ? null : sessions.unpackTextures(textures).skin();
        return cutOut(ImageLoader.decode(skin == null ? defaultSkin(id) : download(skin.getUrl()), 1 << 16));
    }

    /** Players without a skin of their own look the same as in the game. */
    private byte[] defaultSkin(UUID id) throws IOException {
        Identifier texture = DefaultSkinHelper.getSkinTextures(id).body().texturePath();
        try (InputStream file = client.getResourceManager().open(texture)) {
            return file.readAllBytes();
        }
    }

    private byte[] download(String address) throws IOException {
        Online.require(Online.Service.SKINS);
        URI source = URI.create(address.replaceFirst("^http:", "https:"));
        HttpURLConnection connection = (HttpURLConnection) source.toURL().openConnection(client.getNetworkProxy());
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        try (InputStream answer = connection.getInputStream()) {
            byte[] content = answer.readNBytes(MAX_BYTES + 1);
            if (content.length > MAX_BYTES) throw new IOException("The skin is too big");
            return content;
        } finally {
            connection.disconnect();
        }
    }

    /** Puts the hat layer on top of the face. */
    private static PixelImage cutOut(PixelImage skin) throws IOException {
        if (skin.width() != 64 || skin.height() != 64 && skin.height() != 32) throw new IOException("Unexpected size of the skin");
        boolean hat = skin.height() == 64 || hasTransparentHat(skin);
        int[] pixels = new int[SIZE * SIZE];
        for (int i = 0; i < pixels.length; i++) {
            int x = i % SIZE, y = i / SIZE;
            int face = skin.pixel(8 + x, 8 + y), over = hat ? skin.pixel(40 + x, 8 + y) : 0;
            pixels[i] = blend(face, over);
        }
        return new PixelImage(SIZE, SIZE, pixels);
    }

    /** Old skins often have a filled hat layer that was never meant to be seen. The game ignores it as well. */
    private static boolean hasTransparentHat(PixelImage skin) {
        for (int y = 0; y < 32; y++) {
            for (int x = 32; x < 64; x++) if (skin.pixel(x, y) >>> 24 < 128) return true;
        }
        return false;
    }

    private static int blend(int below, int above) {
        int alpha = above >>> 24, result = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int mixed = ((above >> shift & 0xFF) * alpha + (below >> shift & 0xFF) * (255 - alpha) + 127) / 255;
            result = result << 8 | mixed;
        }
        return result;
    }
}
