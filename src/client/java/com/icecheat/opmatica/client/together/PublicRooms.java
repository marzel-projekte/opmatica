package com.icecheat.opmatica.client.together;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The rooms that everybody may enter as a guest. Only asked for while somebody looks at the list. Main thread only. */
public final class PublicRooms {
    /** What a public room has instead of a code. */
    static final String DOOR = "public/";
    /** So long nothing is asked again, also when the player wants it. */
    private static final long FRESH_NANOS = 10_000_000_000L;
    /** So long the list is shown without asking again. */
    private static final long GOOD_NANOS = 60_000_000_000L;

    public record Entry(String id, String title, String owner, int players, int places) {
        /** For {@link Room#join}. */
        public String door() { return DOOR + id; }
    }

    private static List<Entry> rooms = List.of();
    private static boolean loading, failed;
    /** When the last answer has come, or 0. */
    private static long loaded;

    public static List<Entry> all() { return rooms; }
    public static boolean isLoading() { return loading; }
    public static boolean hasFailed() { return failed; }

    /** @param again the player wants to have it new */
    public static void load(boolean again) {
        if (loading || loaded != 0 && System.nanoTime() - loaded < (again ? FRESH_NANOS : GOOD_NANOS)) return;
        loading = true;
        MinecraftClient client = MinecraftClient.getInstance();
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            List<Entry> answer = null;
            try {
                answer = request(client);
            } catch (IOException | RuntimeException e) {
                LoggerFactory.getLogger("OPMatica").warn("The public rooms could not be loaded: {}", e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            List<Entry> result = answer;
            client.execute(() -> {
                loading = false;
                loaded = System.nanoTime();
                failed = result == null;
                rooms = result == null ? List.of() : result;
            });
        });
    }

    private static List<Entry> request(MinecraftClient client) throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = MarketAuth.requireSessionToken(client);
            if (token == null) return null;
            String version = "?v=" + Wire.VERSION + "-" + SharedConstants.getGameVersion().dataVersion().id();
            HttpRequest request = HttpRequest.newBuilder(URI.create(ConfigManager.getConfig().together.apiBase + "/public" + version))
                    .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token).GET().build();
            HttpResponse<String> response = Http.send(request, HttpResponse.BodyHandlers.ofString(), Online.Service.TOGETHER);
            if (response.statusCode() == 401) {
                MarketAuth.expireSession(token);
                continue;
            }
            if (response.statusCode() != 200) throw new IOException("Status " + response.statusCode());
            List<Entry> result = new ArrayList<>();
            for (JsonElement element : JsonParser.parseString(response.body()).getAsJsonArray()) {
                JsonObject room = element.getAsJsonObject();
                result.add(new Entry(room.get("id").getAsString(), room.get("title").getAsString(), room.get("owner").getAsString(),
                        room.get("players").getAsInt(), room.get("places").getAsInt()));
            }
            return List.copyOf(result);
        }
        return null;
    }

    private PublicRooms() {}
}
