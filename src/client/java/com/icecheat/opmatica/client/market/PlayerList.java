package com.icecheat.opmatica.client.market;

import com.google.gson.JsonObject;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.update.ModUpdate;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.TimeUnit;

/** Tells the author of OPMatica that the player uses it, with the version. Only when the player allows it, once a day. */
public final class PlayerList {
    static final String PATH = "/api/players";
    /** The start of the game comes first. */
    private static final long DELAY_SECONDS = 15;

    /** Called on the client thread when the game has started and when the player has changed what is allowed. */
    public static void report() {
        MinecraftClient client = MinecraftClient.getInstance();
        String version = ModUpdate.installedVersion();
        String report = LocalDate.now() + " " + version + " " + client.getSession().getUuidOrNull();
        if (!Online.isAllowed(Online.Service.PLAYERS) || report.equals(ConfigManager.getConfig().online.playersReported)) return;
        OPMaticaClient.getNetworkExecutor().schedule(() -> {
            try {
                JsonObject body = new JsonObject();
                body.addProperty("version", version);
                HttpResponse<Void> response = MapartMarketApi.send("POST", PATH, body.toString().getBytes(StandardCharsets.UTF_8),
                        "application/json", true, Duration.ofSeconds(8), HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
                client.execute(() -> {
                    ConfigManager.getConfig().online.playersReported = report;
                    ConfigManager.save();
                });
            } catch (Exception e) {
                // The next start of the game tries again.
                LoggerFactory.getLogger("OPMatica").info("Could not tell the list of players: {}", e.toString());
            }
        }, DELAY_SECONDS, TimeUnit.SECONDS);
    }

    private PlayerList() {}
}
