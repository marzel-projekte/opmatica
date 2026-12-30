package com.icecheat.opmatica.client.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.text.Text;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Requests for build orders. Every method waits for the answer and must not be called on the game thread. */
final class OrderApi {
    static final String BASE = "/api/market/orders";
    private static final int PAGE_SIZE = 20;
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    /** For files on a slow connection. */
    private static final Duration FILE_TIMEOUT = Duration.ofSeconds(60);

    /** The server refused a request. The message is meant for the player. */
    static final class RefusedException extends IOException {
        final String code;

        RefusedException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** @param type null for all kinds */
    static JsonObject open(OrderType type, int page) throws IOException {
        return json("GET", "?type=" + (type == null ? "all" : type.id) + "&page=" + page + "&limit=" + PAGE_SIZE, null, false);
    }

    static JsonObject mine(boolean asCustomer, int page) throws IOException {
        return json("GET", "/mine?role=" + (asCustomer ? "customer" : "contractor") + "&page=" + page + "&limit=" + PAGE_SIZE, null, true);
    }

    /** @param signedIn needed for orders that are not open any more */
    static JsonObject order(String id, boolean signedIn) throws IOException { return json("GET", "/" + id, null, signedIn); }

    static byte[] file(String order, String file, boolean signedIn) throws IOException {
        return request("GET", "/" + order + "/files/" + file, null, null, signedIn, FILE_TIMEOUT);
    }

    static JsonObject create(JsonObject offer) throws IOException { return json("POST", "", offer, true); }
    static JsonObject edit(String id, JsonObject offer) throws IOException { return json("PATCH", "/" + id, offer, true); }

    static JsonObject act(String id, String action, JsonObject body) throws IOException {
        return json("POST", "/" + id + "/" + action, body, true);
    }

    static void upload(String order, String name, byte[] data) throws IOException {
        request("POST", "/" + order + "/files?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8), data, "application/octet-stream",
                true, FILE_TIMEOUT);
    }

    static void removeFile(String order, String file) throws IOException { json("DELETE", "/" + order + "/files/" + file, null, true); }

    private static JsonObject json(String method, String path, JsonObject body, boolean signedIn) throws IOException {
        byte[] answer = request(method, path, body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8), "application/json",
                signedIn, TIMEOUT);
        return answer.length == 0 ? new JsonObject() : parse(answer);
    }

    private static JsonObject parse(byte[] answer) throws IOException {
        try {
            return JsonParser.parseString(new String(answer, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException(Ui.t("market.error.invalid"));
        }
    }

    private static byte[] request(String method, String path, byte[] body, String contentType, boolean signedIn, Duration timeout)
            throws IOException {
        HttpResponse<byte[]> response;
        try {
            response = MapartMarketApi.send(method, BASE + path, body, contentType, signedIn, timeout, HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException e) {
            throw new IOException(Ui.t("market.error.timeout"));
        } catch (IOException e) {
            throw new IOException(Ui.t("market.error.offline"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(Ui.t("market.error.unavailable"));
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) return response.body();
        if (status == 401) throw new RefusedException("unauthorized", Text.translatable("opmatica.market.session_rejected").getString());
        JsonObject answer;
        try {
            answer = parse(response.body());
        } catch (IOException e) {
            throw new IOException(Ui.t(status == 429 ? "market.error.limit" : status >= 500 ? "market.error.disturbed" : "market.error.invalid"));
        }
        throw new RefusedException(MarketOffer.text(answer, "error"), MapartMarketApi.describeRefusal(answer, status));
    }

    private OrderApi() {}
}
