package com.icecheat.opmatica.client.beta;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigData;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.market.MarketOffer;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Nothing of OPMatica runs before the player has a valid beta key. The server binds a key to the Minecraft account that
 * redeems it. A key that was deleted there takes effect at the next start, so nobody loses work in the middle of a game.
 */
public final class BetaKey {
    private static final long FRESH_MS = TimeUnit.DAYS.toMillis(1), OFFLINE_MS = TimeUnit.DAYS.toMillis(7);

    private static volatile boolean active;
    private static boolean checking;
    /** Why the stored key does not work, or null. */
    private static String problem;
    private static Runnable features;

    public static boolean isActive() { return active; }
    /** True while the server is asked. Client thread only, like everything below. */
    public static boolean isChecking() { return checking; }
    public static String problem() { return problem; }

    /** @param whenValid starts the mod. Runs once, now or as soon as there is a valid key. */
    public static void start(Runnable whenValid) {
        features = whenValid;
        ConfigData.BetaConfig stored = ConfigManager.getConfig().beta;
        if (stored.key.isEmpty() || !stored.account.equals(account())) return;
        long age = System.currentTimeMillis() - stored.confirmed;
        if (age >= 0 && age < FRESH_MS) {
            activate();
            return;
        }
        ask(() -> check(stored.key), answer -> {
            if (stored.account.equals(answer)) confirm(stored.key);
            else {
                stored.key = "";
                ConfigManager.save();
                problem = Ui.t("beta.invalid");
            }
        }, error -> {
            // Playing without internet stays possible for a while.
            if (age >= 0 && age < OFFLINE_MS) activate();
            else problem = Ui.t("beta.offline");
        });
    }

    /** Redeems what the player has entered. {@link #problem} says afterwards what went wrong. */
    public static void redeem(String entered) {
        if (checking || active) return;
        String plain = entered.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (!plain.matches("OPM[A-Z0-9]{12}")) {
            problem = Ui.t("beta.wrong_form");
            return;
        }
        String key = plain.replaceFirst("OPM(.{4})(.{4})(.{4})", "OPM-$1-$2-$3");
        ask(() -> redeemNow(key), BetaKey::confirm, error -> problem = error);
    }

    private static void confirm(String key) {
        ConfigData.BetaConfig stored = ConfigManager.getConfig().beta;
        stored.key = key;
        stored.account = account();
        stored.confirmed = System.currentTimeMillis();
        ConfigManager.save();
        activate();
    }

    private static void activate() {
        problem = null;
        active = true;
        features.run();
    }

    private static String account() {
        UUID uuid = MinecraftClient.getInstance().getSession().getUuidOrNull();
        return uuid == null ? "" : uuid.toString();
    }

    // ---- Questions to the server, on a worker thread ---------------------------------------------------------

    /** Its message is meant for the player. */
    private static final class RefusedException extends Exception {
        RefusedException(String message) { super(message); }
    }

    private interface Question { String ask() throws Exception; }

    private static void ask(Question question, Consumer<String> then, Consumer<String> failed) {
        MinecraftClient client = MinecraftClient.getInstance();
        checking = true;
        problem = null;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            String answer = null, error = null;
            try {
                answer = Online.forBetaKey(question::ask);
            } catch (Exception e) {
                LoggerFactory.getLogger("OPMatica").warn("Could not check the beta key: {}", e.toString());
                error = e instanceof RefusedException ? e.getMessage() : Ui.t("beta.offline");
            }
            String result = answer, reason = error;
            client.execute(() -> {
                checking = false;
                if (reason == null) then.accept(result);
                else failed.accept(reason);
            });
        });
    }

    /** The account that owns the key, or null when it is not valid. */
    private static String check(String key) throws Exception {
        HttpResponse<String> response = send(key, HttpRequest.newBuilder().GET());
        JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
        if (response.statusCode() == 200) return body.get("account").getAsString();
        if ("invalid_key".equals(MarketOffer.text(body, "error"))) return null;
        throw new IOException("HTTP " + response.statusCode());
    }

    /** The key that now belongs to the account. It is the older one when the account already had one. */
    private static String redeemNow(String key) throws Exception {
        String token = MarketAuth.requireSessionToken(MinecraftClient.getInstance());
        if (token == null) throw new RefusedException(MarketAuth.getLastError() == null ? Ui.t("beta.offline") : MarketAuth.getLastError());
        // The other online functions sign in on their own once the player has allowed them.
        MarketAuth.forget();
        JsonObject request = new JsonObject();
        request.addProperty("key", key);
        HttpResponse<String> response = send(token, HttpRequest.newBuilder().header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())));
        JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
        if (response.statusCode() == 200) return body.get("key").getAsString();
        throw new RefusedException(switch (MarketOffer.text(body, "error")) {
            case "invalid_key" -> Ui.t("beta.unknown");
            case "rate_limited" -> Ui.t("market.auth.rate_limited");
            default -> Ui.t("beta.offline");
        });
    }

    private static HttpResponse<String> send(String secret, HttpRequest.Builder request) throws Exception {
        return Http.send(request.uri(URI.create(MarketAuth.getApiBase() + "/api/beta")).timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + secret).build(), HttpResponse.BodyHandlers.ofString());
    }

    private BetaKey() {}
}
