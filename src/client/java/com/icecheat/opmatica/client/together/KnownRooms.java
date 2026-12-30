package com.icecheat.opmatica.client.together;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigData.KnownRoom;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/** The rooms in which the player has been. Only stored on this computer, so looking at them needs no request. Main thread only. */
public final class KnownRooms {
    private static final int MAX = 40;

    /** The last one comes first. */
    public static List<KnownRoom> all() { return ConfigManager.getConfig().together.rooms; }

    /** The own room that was opened with this file, or null. */
    public static KnownRoom ofFile(String file) {
        return all().stream().filter(room -> room.owned && file.equals(room.file)).findFirst().orElse(null);
    }

    static KnownRoom of(String code) { return all().stream().filter(room -> room.code.equals(code)).findFirst().orElse(null); }

    /** @param file the schematic file of the player that belongs to it, or null to keep what is known */
    static void remember(String code, String title, String owner, boolean owned, String file) {
        KnownRoom before = of(code), room = new KnownRoom();
        room.code = code;
        room.title = title;
        room.owner = owner == null && before != null ? before.owner : owner;
        room.owned = owned;
        room.file = file == null && before != null ? before.file : file;
        room.used = System.currentTimeMillis();
        all().remove(before);
        all().addFirst(room);
        while (all().size() > MAX) all().removeLast();
        ConfigManager.save();
    }

    public static void forget(String code) {
        if (all().removeIf(room -> room.code.equals(code))) ConfigManager.save();
    }

    /** Deletes an own room on the server and here. {@code done} hears on the main thread whether that has worked. */
    public static void delete(String code, Consumer<Boolean> done) {
        MinecraftClient client = MinecraftClient.getInstance();
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            boolean deleted = false;
            try {
                deleted = requestDeletion(client, code);
            } catch (IOException | RuntimeException e) {
                LoggerFactory.getLogger("OPMatica").warn("The room could not be deleted: {}", e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            boolean result = deleted;
            client.execute(() -> {
                if (result) forget(code);
                done.accept(result);
            });
        });
    }

    private static boolean requestDeletion(MinecraftClient client, String code) throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = MarketAuth.requireSessionToken(client);
            if (token == null) return false;
            HttpRequest request = HttpRequest.newBuilder(URI.create(ConfigManager.getConfig().together.apiBase + "/rooms/" + code))
                    .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token).DELETE().build();
            int status = Http.send(request, HttpResponse.BodyHandlers.discarding(), Online.Service.TOGETHER).statusCode();
            if (status != 401) return status == 200;
            MarketAuth.expireSession(token);
        }
        return false;
    }

    private KnownRooms() {}
}
