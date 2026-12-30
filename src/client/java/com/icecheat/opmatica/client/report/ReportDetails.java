package com.icecheat.opmatica.client.report;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.update.ModUpdate;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What helps to find a problem: versions, the last crash report and the log. Only errors, warnings and lines of OPMatica
 * are taken from the log. Chat is left out completely and {@link Redactor} removes secrets, addresses and names.
 */
public final class ReportDetails {
    private static final int MAX_CRASH = 24_000, MAX_START = 10_000, MAX_LOG = 30_000, MAX_LINE = 600, MAX_KNOWN = 20_000;
    private static final long CRASH_AGE_MS = TimeUnit.DAYS.toMillis(3);
    /** Every entry begins with the time in brackets. What follows belongs to it, for example a stack trace. */
    private static final Pattern ENTRY = Pattern.compile("^\\[[^\\]]*\\d\\d:\\d\\d:\\d\\d[^\\]]*\\]");
    private static final Pattern IMPORTANT = Pattern.compile("^\\S+ ?\\[[^\\]]*/(WARN|ERROR|FATAL)\\]");

    /** Reads everything on a worker thread and gives it back on the client thread. */
    public static void collect(MinecraftClient client, Consumer<String> then) {
        String system = system(client);
        Set<String> names = new HashSet<>();
        names.add(System.getProperty("user.name", ""));
        if (client.getNetworkHandler() != null) for (PlayerListEntry entry : client.getNetworkHandler().getPlayerList()) names.add(entry.getProfile().name());
        if (client.getCurrentServerEntry() != null) names.add(client.getCurrentServerEntry().address);
        // The server knows who sends the report.
        names.add(client.getSession().getUsername());
        Path folder = FabricLoader.getInstance().getGameDir();
        OPMaticaClient.getExecutor().execute(() -> {
            String details = system + "\n" + files(folder, new Redactor(names));
            client.execute(() -> then.accept(details.strip()));
        });
    }

    private static String system(MinecraftClient client) {
        FabricLoader loader = FabricLoader.getInstance();
        String mods = loader.getAllMods().stream().filter(mod -> mod.getContainingMod().isEmpty()).map(ModContainer::getMetadata)
                .filter(mod -> !mod.getType().equals("builtin")).map(mod -> mod.getId() + " " + mod.getVersion().getFriendlyString())
                .sorted().collect(Collectors.joining(", "));
        return "OPMatica " + ModUpdate.installedLabel() + ", Minecraft " + version(loader, "minecraft") + ", Fabric Loader " + version(loader, "fabricloader")
                + "\nJava " + System.getProperty("java.version") + ", " + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + ", " + Runtime.getRuntime().maxMemory() / (1 << 20) + " MB, " + RenderSystem.getDevice().getRenderer()
                + ", " + client.getWindow().getWidth() + "x" + client.getWindow().getHeight()
                + "\nMods: " + mods + "\n";
    }

    private static String version(FabricLoader loader, String mod) {
        return loader.getModContainer(mod).map(found -> found.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    static String files(Path folder, Redactor redactor) {
        StringBuilder result = new StringBuilder();
        try {
            Path crash = newestCrash(folder.resolve("crash-reports"));
            if (crash != null) result.append("--- ").append(crash.getFileName()).append(" ---\n").append(crash(crash, redactor)).append('\n');
        } catch (IOException | RuntimeException e) {
            result.append("--- crash-reports: ").append(e.getClass().getSimpleName()).append(" ---\n");
        }
        try {
            result.append("--- latest.log ---\n").append(log(folder.resolve("logs").resolve("latest.log"), redactor));
        } catch (IOException | RuntimeException e) {
            result.append("--- latest.log: ").append(e.getClass().getSimpleName()).append(" ---\n");
        }
        return result.toString();
    }

    private static Path newestCrash(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return null;
        Path newest = null;
        long time = System.currentTimeMillis() - CRASH_AGE_MS;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                long changed = Files.getLastModifiedTime(file).toMillis();
                if (!file.toString().endsWith(".txt") || changed < time) continue;
                newest = file;
                time = changed;
            }
        }
        return newest;
    }

    private static BufferedReader open(Path file) throws IOException {
        // Unlike Files.newBufferedReader this one accepts broken characters.
        return new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8));
    }

    private static String crash(Path file, Redactor redactor) throws IOException {
        StringBuilder result = new StringBuilder();
        try (BufferedReader reader = open(file)) {
            for (String line; (line = reader.readLine()) != null && result.length() < MAX_CRASH; ) {
                result.append(line, 0, Math.min(line.length(), 2 * MAX_LINE)).append('\n');
            }
        }
        return clean(result.toString(), redactor);
    }

    private static String log(Path file, Redactor redactor) throws IOException {
        // How it began and how it ended. What is in between is left out when there is too much of it.
        StringBuilder start = new StringBuilder();
        Deque<String> end = new ArrayDeque<>();
        boolean leftOut = false;
        Set<String> known = new HashSet<>();
        StringBuilder entry = new StringBuilder();
        int length = 0;
        try (BufferedReader reader = open(file)) {
            boolean wanted = false;
            while (true) {
                String line = reader.readLine();
                if (line == null || ENTRY.matcher(line).find()) {
                    // The same error again and again would push out where it began.
                    if (!entry.isEmpty() && known.size() < MAX_KNOWN && known.add(entry.substring(Math.min(entry.length(), entry.indexOf("]") + 1)))) {
                        if (end.isEmpty() && start.length() + entry.length() <= MAX_START) start.append(entry);
                        else {
                            end.add(entry.toString());
                            length += entry.length();
                        }
                        for (; length > MAX_LOG; leftOut = true) length -= end.remove().length();
                    }
                    entry.setLength(0);
                    if (line == null) return clean(start + (leftOut ? "[…]\n" : "") + String.join("", end), redactor);
                    wanted = isWanted(line);
                }
                if (wanted && entry.length() < MAX_LOG / 4) entry.append(line, 0, Math.min(line.length(), 2 * MAX_LINE)).append('\n');
            }
        }
    }

    private static boolean isWanted(String entry) {
        String lower = entry.toLowerCase(Locale.ROOT);
        return !lower.contains("[chat]") && (IMPORTANT.matcher(entry).find() || lower.contains("opmatica"));
    }

    /** Line by line, so that no rule reaches across several of them. */
    private static String clean(String text, Redactor redactor) {
        return text.lines().map(line -> {
            String cleaned = redactor.clean(line);
            return cleaned.length() > MAX_LINE ? cleaned.substring(0, MAX_LINE) + " …" : cleaned;
        }).collect(Collectors.joining("\n", "", "\n"));
    }

    private ReportDetails() {}
}
