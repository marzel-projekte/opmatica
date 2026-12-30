package com.icecheat.opmatica.client.progress;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.ui.Placements.Pace;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * How long the player builds at a placement and how fast. It keeps five numbers per placement and nothing about single
 * blocks. Main thread only, except for the files.
 */
public final class BuildStats {
    /** Longer breaks between two blocks do not count as building. */
    private static final double LONGEST_GAP = 120;
    /** The speed goes by about the last twenty minutes of building. */
    private static final double RECENT = 1200;
    private static final int LEAST_SECONDS = 60, LEAST_BLOCKS = 20;
    /** More blocks in one tick do not come from a player who builds. */
    private static final int MOST_PER_TICK = 256;
    private static final int MOST_BUILDS = 200;
    private static final long SAVE_NANOS = 60_000_000_000L;

    private static final class Build {
        double seconds, recentSeconds, recentBlocks;
        long blocks;
        /** When the last block was placed, in milliseconds. */
        long last;
    }

    /** Null until the file was read. */
    private static volatile Map<String, Build> builds;
    private static boolean unsaved;
    private static long savedAt;

    /** Not for the main thread. */
    static void load() {
        Map<String, Build> read = null;
        try {
            if (Files.exists(file())) read = new Gson().fromJson(Files.readString(file()), new TypeToken<HashMap<String, Build>>() {}.getType());
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger("OPMatica").warn("The build times could not be read", e);
        }
        if (read == null) read = new HashMap<>();
        read.values().removeIf(build -> build == null);
        builds = read;
    }

    private static Path file() { return FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("build-stats.json"); }

    /** Blocks were placed, or removed when the number is negative. */
    static void add(String key, int blocks) { add(key, blocks, System.currentTimeMillis()); }

    static void add(String key, int blocks, long now) {
        if (builds == null || blocks == 0 || Math.abs(blocks) > MOST_PER_TICK) return;
        Build build = builds.get(key);
        if (build == null) {
            if (builds.size() >= MOST_BUILDS) builds.remove(builds.entrySet().stream().min(Comparator.comparingLong(entry -> entry.getValue().last)).orElseThrow().getKey());
            builds.put(key, build = new Build());
        }
        double gap = (now - build.last) / 1000.0;
        if (gap > 0 && gap <= LONGEST_GAP) {
            double rest = Math.exp(-gap / RECENT);
            build.seconds += gap;
            build.recentSeconds = build.recentSeconds * rest + gap;
            build.recentBlocks *= rest;
        }
        build.last = now;
        build.blocks = Math.max(0, build.blocks + blocks);
        build.recentBlocks = Math.max(0, build.recentBlocks + blocks);
        unsaved = true;
    }

    /** @return null when the player has not built there for long enough */
    static Pace pace(String key, int missing) {
        Build build = builds == null ? null : builds.get(key);
        if (build == null || build.seconds < LEAST_SECONDS || build.blocks < LEAST_BLOCKS) return null;
        double perSecond = build.recentSeconds < 1 ? 0 : build.recentBlocks / build.recentSeconds;
        int perHour = (int) Math.round(perSecond * 3600);
        return new Pace((long) build.seconds, build.blocks, perHour, perHour == 0 ? -1 : (long) (missing / perSecond));
    }

    /** Writes the numbers when it is time for that, or right away when the player leaves the world. */
    static void save(boolean now) {
        if (!unsaved || !now && System.nanoTime() - savedAt < SAVE_NANOS) return;
        unsaved = false;
        savedAt = System.nanoTime();
        String content = new Gson().toJson(builds);
        try {
            OPMaticaClient.getExecutor().execute(() -> write(content));
        } catch (RejectedExecutionException closing) {
            write(content);
        }
    }

    private static synchronized void write(String content) {
        try {
            Path temporary = file().resolveSibling("build-stats.json.tmp");
            Files.createDirectories(temporary.getParent());
            Files.writeString(temporary, content);
            Files.move(temporary, file(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LoggerFactory.getLogger("OPMatica").warn("The build times could not be saved", e);
        }
    }

    private BuildStats() {}
}
