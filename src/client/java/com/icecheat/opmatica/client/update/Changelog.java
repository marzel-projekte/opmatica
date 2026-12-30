package com.icecheat.opmatica.client.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Online;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** What has changed in every version, as it is written on Modrinth. It is loaded once per start, when somebody wants to read it. */
public final class Changelog {
    public enum State { NONE, LOADING, READY, FAILED }
    public enum Kind { HEADING, BULLET, TEXT }

    public record Line(Kind kind, String text) {}
    public record Entry(String version, Instant published, List<Line> lines) {}

    private static final Logger LOGGER = LogManager.getLogger("OPMatica/Update");

    private static volatile State state = State.NONE;
    private static volatile List<Entry> entries = List.of();

    public static State state() { return state; }
    /** Newest first. */
    public static List<Entry> entries() { return entries; }
    public static boolean isAllowed() { return Online.isAllowed(Online.Service.MODRINTH); }

    /** Loads it in the background, unless that has already happened. After a failed attempt it tries again. */
    public static synchronized void load() {
        if (state == State.LOADING || state == State.READY || !isAllowed()) return;
        state = State.LOADING;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                byte[] answer = new ModrinthClient(Online.Service.MODRINTH).versions();
                entries = parse(new String(answer, StandardCharsets.UTF_8));
                state = State.READY;
            } catch (Exception e) {
                LOGGER.info("The changelog could not be loaded: {}", e.toString());
                state = State.FAILED;
            }
        });
    }

    static List<Entry> parse(String json) {
        List<Entry> result = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject version = element.getAsJsonObject();
            JsonElement text = version.get("changelog");
            result.add(new Entry(version.get("version_number").getAsString(), Instant.parse(version.get("date_published").getAsString()),
                    text == null || text.isJsonNull() ? List.of() : lines(text.getAsString())));
        }
        result.sort(Comparator.comparing(Entry::published).reversed());
        return List.copyOf(result);
    }

    /** Only headings and lists keep their look, everything else of Markdown becomes plain text. */
    private static List<Line> lines(String markdown) {
        List<Line> lines = new ArrayList<>();
        for (String raw : markdown.split("\\R")) {
            String line = raw.strip();
            Kind kind = line.matches("#{1,6} .*") ? Kind.HEADING : line.matches("[-*+] .*") ? Kind.BULLET : Kind.TEXT;
            if (kind != Kind.TEXT) line = line.substring(line.indexOf(' ') + 1);
            line = line.replaceAll("!?\\[([^\\]]*)]\\([^)]*\\)", "$1").replaceAll("\\*\\*|__|`", "").strip();
            if (!line.isEmpty()) lines.add(new Line(kind, line));
        }
        return List.copyOf(lines);
    }

    private Changelog() {}
}
