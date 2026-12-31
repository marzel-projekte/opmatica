package com.icecheat.opmatica.client.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.session.Session;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** MIP 1.0 in-game session authentication for the OPMatica Mapart Market. */
public final class MarketAuth {
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    /** Everything that needs the account. */
    private static final Online.Service[] USERS = {Online.Service.MARKET, Online.Service.ORDERS, Online.Service.TOGETHER, Online.Service.REPORTS, Online.Service.PLAYERS};

    private static final Object LOGIN_LOCK = new Object();
    private static final long LOGIN_RETRY_DELAY_MS = 15_000;
    private static final long DISCOVERY_FRESH_MS = 7 * 24 * 60 * 60_000L;
    private static long nextLoginAttemptMillis;

    private static volatile String apiBase = "https://opmatica-mapart-market.icecheat.workers.dev";
    private static volatile String sessionToken;
    private static volatile long expiresAtMillis;
    private static volatile String username;
    private static volatile String uuid;
    private static volatile String lastError;

    public static void setApiBase(String value) { apiBase = checkedAddress(value); }

    /** Only encrypted addresses, or a server on this computer. */
    public static String checkedAddress(String value) {
        String normalized = value == null ? "" : value.trim().replaceAll("/+$", "");
        URI uri = URI.create(normalized);
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new IllegalArgumentException("Market API must be a full URL.");
        }
        if (!(uri.getScheme().equals("https") ||
                (uri.getScheme().equals("http") && (uri.getHost().equals("127.0.0.1") || uri.getHost().equals("localhost"))))) {
            throw new IllegalArgumentException("Market API must use HTTPS (HTTP is allowed only for localhost).");
        }
        return normalized;
    }

    public static String getApiBase() { return apiBase; }
    public static boolean isBusy() { return BUSY.get(); }
    public static boolean isLoggedIn() { return sessionToken != null && System.currentTimeMillis() < expiresAtMillis && !isOtherAccount(); }

    /** Launchers and other mods can change the account while the game runs. The old session would act for the wrong player. */
    private static boolean isOtherAccount() {
        String owner = uuid;
        UUID player = MinecraftClient.getInstance().getSession().getUuidOrNull();
        return owner != null && player != null && !owner.equalsIgnoreCase(player.toString());
    }

    public static String getUsername() { return username; }
    public static String getUuid() { return uuid; }
    public static String getLastError() { return lastError; }

    /** Drops the session, unless another thread has already replaced the rejected token. */
    public static void expireSession(String rejectedToken) {
        if (java.util.Objects.equals(rejectedToken, sessionToken)) expireSession();
    }

    /** Forgets the session on this computer. The server is not told, because it may not be asked any more. */
    public static void forget() { expireSession(); }

    private static void expireSession() {
        sessionToken = null;
        expiresAtMillis = 0;
        username = null;
        uuid = null;
        lastError = null;
    }

    /** Signs in on a worker thread. Does nothing while a session is still valid. */
    public static void login(MinecraftClient client) {
        if (isLoggedIn() || BUSY.get()) return;
        Session session = client.getSession();
        com.icecheat.opmatica.client.OPMaticaClient.getNetworkExecutor().execute(() -> signIn(session));
    }

    /** Returns a valid token and signs in again if needed. Blocks, so call it from worker threads only. */
    public static String requireSessionToken(MinecraftClient client) {
        String token = getSessionToken();
        if (token != null) return token;
        signIn(client.getSession());
        return getSessionToken();
    }

    private static void signIn(Session session) {
        synchronized (LOGIN_LOCK) {
            if (isLoggedIn() || System.currentTimeMillis() < nextLoginAttemptMillis) return;
            UUID accountUuid = session.getUuidOrNull();
            if (accountUuid == null || session.getAccessToken() == null || session.getAccessToken().isBlank()) {
                lastError = t("no_session");
                return;
            }
            BUSY.set(true);
            lastError = null;
            try {
                JsonObject discovery = discovery();
                require(discovery.get("mip_version").getAsString().equals("1.0"));
                URI challengeUri = endpoint(discovery, "session_challenge_endpoint");
                URI verifyUri = endpoint(discovery, "session_verify_endpoint");

                JsonObject challenge = postJson(challengeUri, new JsonObject());
                String serverId = challenge.get("server_id").getAsString();
                String attemptId = challenge.get("attempt_id").getAsString();
                int expiresIn = challenge.get("expires_in").getAsInt();
                require(serverId.matches("[a-f0-9]{16}"));
                require(expiresIn > 0 && expiresIn <= 120);

                JsonObject join = new JsonObject();
                join.addProperty("accessToken", session.getAccessToken());
                join.addProperty("selectedProfile", accountUuid.toString().replace("-", ""));
                join.addProperty("serverId", serverId);
                HttpRequest joinRequest = HttpRequest.newBuilder()
                        .uri(URI.create("https://sessionserver.mojang.com/session/minecraft/join"))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(join.toString()))
                        .build();
                HttpResponse<String> joinResponse = Http.send(joinRequest, HttpResponse.BodyHandlers.ofString(), USERS);
                if (joinResponse.statusCode() == 204) {
                    // Mojang accepted the one-time session proof.
                } else if (joinResponse.statusCode() == 403 || joinResponse.statusCode() == 401) {
                    throw new IllegalStateException(describeJoinFailure(joinResponse));
                } else {
                    throw new IllegalStateException(t("mojang_status", joinResponse.statusCode()));
                }

                JsonObject verification = new JsonObject();
                verification.addProperty("username", session.getUsername());
                verification.addProperty("server_id", serverId);
                verification.addProperty("attempt_id", attemptId);
                JsonObject result = postJson(verifyUri, verification);
                require(result.has("session_token") && "bearer".equals(result.get("token_type").getAsString()));
                JsonObject principal = result.getAsJsonObject("principal");
                require(principal != null && accountUuid.toString().equalsIgnoreCase(principal.get("sub").getAsString()));
                require("session".equals(principal.getAsJsonObject("verification").get("method").getAsString()));
                long lifetime = result.get("expires_in").getAsLong();
                require(lifetime > 0 && lifetime <= 3600);

                sessionToken = result.get("session_token").getAsString();
                expiresAtMillis = System.currentTimeMillis() + lifetime * 1000L;
                username = principal.get("preferred_username").getAsString();
                MarketAuth.uuid = UUID.fromString(principal.get("sub").getAsString()).toString();
                lastError = null;
            } catch (Exception e) {
                sessionToken = null;
                expiresAtMillis = 0;
                lastError = safeMessage(e);
                // The next attempt asks for the endpoints again, in case they have changed.
                String discoveryKey = discoveryUrl();
                MapartMarketCache.markStale(discoveryKey::equals);
                nextLoginAttemptMillis = System.currentTimeMillis() + LOGIN_RETRY_DELAY_MS;
            } finally {
                BUSY.set(false);
            }
        }
    }

    public static void logout(MinecraftClient client) {
        if (BUSY.get()) {
            return;
        }
        String token = sessionToken;
        sessionToken = null;
        expiresAtMillis = 0;
        username = null;
        uuid = null;
        if (token == null) {
            return;
        }
        com.icecheat.opmatica.client.OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                JsonObject discovery = discovery();
                if (!discovery.has("session_revoke_endpoint")) return;
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(endpoint(discovery, "session_revoke_endpoint"))
                        .timeout(Duration.ofSeconds(8))
                        .header("Authorization", "Bearer " + token)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build();
                Http.send(request, HttpResponse.BodyHandlers.discarding(), USERS);
            } catch (Exception ignored) {
                // The local token is discarded even when the network is unavailable.
            }
        });
    }

    public static String getSessionToken() {
        if (sessionToken != null && !isLoggedIn()) expireSession();
        return isLoggedIn() ? sessionToken : null;
    }

    private static String discoveryUrl() { return apiBase + "/.well-known/minecraft-identity-protocol"; }

    /** The sign-in endpoints of the server. They practically never change, so they are read once a week. */
    private static JsonObject discovery() throws Exception {
        String url = discoveryUrl();
        JsonObject known = MapartMarketCache.getFresh(url, DISCOVERY_FRESH_MS);
        if (known != null) return known;
        JsonObject answer = getJson(URI.create(url));
        MapartMarketCache.put(url, answer);
        return answer;
    }

    private static URI endpoint(JsonObject discovery, String name) {
        URI endpoint = URI.create(discovery.get(name).getAsString());
        URI base = URI.create(apiBase);
        require("https".equals(endpoint.getScheme()) ||
                        ("http".equals(endpoint.getScheme()) && ("127.0.0.1".equals(endpoint.getHost()) || "localhost".equals(endpoint.getHost()))));
        require(endpoint.getHost().equalsIgnoreCase(base.getHost()));
        return endpoint;
    }

    private static JsonObject getJson(URI uri) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).GET().build();
        return parseResponse(Http.send(request, HttpResponse.BodyHandlers.ofString(), USERS));
    }

    private static JsonObject postJson(URI uri, JsonObject body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return parseResponse(Http.send(request, HttpResponse.BodyHandlers.ofString(), USERS));
    }

    private static JsonObject parseResponse(HttpResponse<String> response) {
        JsonObject body;
        try {
            body = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException(t("unexpected"));
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(switch (MarketOffer.text(body, "error")) {
                case "invalid_challenge" -> t("challenge");
                case "identity_provider_gateway_error", "upstream_unavailable" -> t("mojang_down");
                case "verification_failed" -> t("rejected");
                case "rate_limited" -> t("rate_limited");
                default -> t("status", response.statusCode());
            });
        }
        return body;
    }

    private static String describeJoinFailure(HttpResponse<String> response) {
        String error = "";
        String errorMessage = "";
        try {
            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            if (body.has("error")) error = body.get("error").getAsString();
            if (body.has("errorMessage")) errorMessage = body.get("errorMessage").getAsString();
        } catch (Exception ignored) {
            // Mojang may return an empty or non-JSON error body.
        }
        if ("InsufficientPrivilegesException".equals(error)) {
            return t("no_multiplayer");
        }
        if ("UserBannedException".equals(error)) {
            return t("banned");
        }
        if ("Forbidden".equals(error)) {
            return t("rejected");
        }
        if (!errorMessage.isBlank()) {
            return t("rejected_reason", errorMessage);
        }
        return t("rejected");
    }

    /** Stops the sign-in when an answer is not what the protocol demands. */
    private static void require(boolean condition) {
        if (!condition) throw new IllegalStateException(t("unexpected"));
    }

    private static String t(String key, Object... args) { return Ui.t("market.auth." + key, args); }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? t("network") : message;
    }

    private MarketAuth() {}
}
