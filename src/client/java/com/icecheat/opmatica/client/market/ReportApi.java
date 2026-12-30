package com.icecheat.opmatica.client.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.ui.core.Ui;
import org.slf4j.LoggerFactory;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Sends the report of a problem to the admin page of OPMatica. */
public final class ReportApi {
    static final String PATH = "/api/reports";

    /** Blocks, so it belongs on a worker thread. Returns why it did not work in the words of the player, or null. */
    public static String send(String description, String details) {
        JsonObject report = new JsonObject();
        report.addProperty("description", description);
        report.addProperty("details", details);
        try {
            HttpResponse<String> response = MapartMarketApi.send("POST", PATH, report.toString().getBytes(StandardCharsets.UTF_8),
                    "application/json", true, Duration.ofSeconds(20), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 201) return null;
            if (response.statusCode() == 404) return Ui.t("report.not_ready");
            return MapartMarketApi.describeRefusal(JsonParser.parseString(response.body()).getAsJsonObject(), response.statusCode());
        } catch (IllegalStateException e) {
            // Why the sign-in failed, already in the language of the player.
            return e.getMessage();
        } catch (Exception e) {
            LoggerFactory.getLogger("OPMatica").warn("Could not send the report: {}", e.toString());
            return Ui.t("report.failed");
        }
    }

    private ReportApi() {}
}
