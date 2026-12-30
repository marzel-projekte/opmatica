package com.icecheat.opmatica.client.update;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Online;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Looks for a new version when the game starts, tells the player about it and installs it when the player wants that. */
public final class ModUpdate {
    public enum State {
        /** Nothing was checked yet. */
        UNKNOWN,
        CHECKING, CURRENT, AVAILABLE, INSTALLING,
        /** Installed, the next start uses it. */
        RESTART,
        /** It needs other versions of other mods. */
        BLOCKED,
        /** It lies in the mods folder, but the game started an older one. */
        NOT_LOADED,
        CHECK_FAILED, INSTALL_FAILED
    }

    /**
     * @param version the new version, with the time of its build when the number stayed the same, or an empty text when there is none
     * @param mods    names of the mods that are in the way of a blocked version
     */
    public record Status(State state, String version, String mods) {}

    private static final Logger LOGGER = LogManager.getLogger("OPMatica/Update");
    /** The game does not have to be up to date to the minute, and many players start it several times a day. */
    private static final long CHECK_FRESH_MS = 60 * 60_000L;
    /** Opening all files of the mods folder would slow down the first moments of the game. */
    private static final long START_DELAY_SECONDS = 10;
    private static final Path STATE_FILE = FabricLoader.getInstance().getConfigDir().resolve("opmatica-update.json");

    private static volatile boolean checking = true;
    private static volatile boolean automatic = true;
    private static volatile Status status = new Status(State.UNKNOWN, "", "");
    private static volatile Updater updater;
    private static volatile Updater.Release found;
    private static boolean restartAnnounced;

    public static Status status() { return status; }
    public static boolean isChecking() { return checking; }
    public static void setChecking(boolean value) { checking = value; }
    public static boolean isAutomatic() { return automatic; }
    public static void setAutomatic(boolean value) { automatic = value; }
    public static String installedVersion() { return mod().getMetadata().getVersion().getFriendlyString(); }

    /** With the time of the build, because several builds can have the same version number. */
    public static String installedLabel() { return label(installedVersion(), installedBuild()); }

    private static long installedBuild() {
        CustomValue build = mod().getMetadata().getCustomValue(ModJar.BUILD);
        return build == null ? 0 : build.getAsNumber().longValue();
    }

    private static String label(String version, long build) {
        if (build == 0) return version;
        return version + " (" + DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(build)) + ")";
    }

    /** False in a development environment and wherever the running file is not in a mods folder. */
    public static boolean canInstall() {
        Updater current = updater;
        return current != null && current.canInstall();
    }

    /** Only when {@link #canInstall()} is true. */
    static Path modsFolder() { return updater.modsFolder(); }

    /** False while the player does not allow to ask for updates. */
    public static boolean isAllowed() { return Online.isAllowed(Online.Service.UPDATES); }

    public static boolean isBusy() {
        State state = status.state();
        return state == State.CHECKING || state == State.INSTALLING;
    }

    /** Called once, as soon as the game has started. */
    public static void start() {
        OPMaticaClient.getNetworkExecutor().schedule(() -> {
            try {
                updater = create();
                ModJar unused = updater.tidyUp();
                if (unused != null) {
                    List<String> unmet = unused.unmet(ModUpdate::loadedVersion);
                    String version = label(unused.version().getFriendlyString(), unused.build());
                    status = unmet.isEmpty() ? new Status(State.NOT_LOADED, version, "")
                            : new Status(State.BLOCKED, version, names(unmet));
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Could not prepare updates", e);
            }
            checkIfWanted();
        }, START_DELAY_SECONDS, TimeUnit.SECONDS);
    }

    /** Catches up on the check at the start of the game when the player has just allowed it. */
    public static void permissionGiven() {
        // Until everything is prepared, the start itself is still going to check.
        if (updater != null) OPMaticaClient.getNetworkExecutor().execute(ModUpdate::checkIfWanted);
    }

    private static void checkIfWanted() {
        if (checking && isAllowed() && status.state() == State.UNKNOWN && !wasJustCurrent()) check();
    }

    /** True when Modrinth said a short while ago that there is nothing newer than this version. */
    private static boolean wasJustCurrent() {
        String[] last = recall("currentAt").split(" ");
        if (last.length != 2 || !last[0].equals(String.valueOf(installedBuild()))) return false;
        try {
            long age = System.currentTimeMillis() - Long.parseLong(last[1]);
            if (age < 0 || age >= CHECK_FRESH_MS) return false;
        } catch (NumberFormatException damaged) {
            return false;
        }
        set(State.CURRENT, "");
        return true;
    }

    /** Looks for a new version in the background. */
    public static synchronized void check() {
        if (isBusy() || updater == null || !isAllowed()) return;
        set(State.CHECKING, "");
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                Updater.Release release = updater.check(recall("notNewerFile"), checksum -> remember("notNewerFile", checksum));
                found = release;
                if (release == null) {
                    set(State.CURRENT, "");
                    remember("currentAt", installedBuild() + " " + System.currentTimeMillis());
                } else {
                    set(State.AVAILABLE, label(release.version().getFriendlyString(), release.build()));
                    if (automatic && canInstall()) install();
                    else announceLater();
                }
            } catch (Exception e) {
                LOGGER.info("The update check failed: {}", e.toString());
                set(State.CHECK_FAILED, "");
            }
        });
    }

    /** Installs the version that was found, in the background. */
    public static synchronized void install() {
        Updater.Release release = found;
        if (isBusy() || status.state() == State.RESTART || release == null || !canInstall() || !isAllowed()) return;
        String version = label(release.version().getFriendlyString(), release.build());
        set(State.INSTALLING, version);
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                updater.install(release);
                set(State.RESTART, version);
            } catch (Updater.UnmetDependencies e) {
                LOGGER.info("The update was not installed. {}", e.getMessage());
                status = new Status(State.BLOCKED, version, names(e.mods));
            } catch (Exception e) {
                LOGGER.warn("The update could not be installed", e);
                set(State.INSTALL_FAILED, version);
            }
            announceLater();
        });
    }

    /** Shows the versions in the browser of the player. */
    public static void openPage() {
        Util.getOperatingSystem().open(URI.create(ModrinthClient.PAGE + "/versions"));
    }

    /** Called when the game ends, after everything else of OPMatica has stopped. */
    public static void finish() {
        try {
            if (updater != null) updater.finish();
        } catch (Exception e) {
            LOGGER.warn("The update could not be installed", e);
        }
    }

    /** True once for every new version, so that the interface asks only one time. */
    public static boolean takeOffer() {
        Status current = status;
        return current.state() == State.AVAILABLE && isAllowed() && remember("lastOfferedVersion", current.version());
    }

    private static void announceLater() {
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> announce(client));
    }

    /** Writes the news into the chat once the player is in a world. */
    public static void announce(MinecraftClient client) {
        if (client.player == null) return;
        Status current = status;
        String key;
        if (current.state() == State.AVAILABLE && remember("lastNotifiedVersion", current.version())) {
            key = "available";
        } else if (current.state() == State.RESTART && !restartAnnounced) {
            restartAnnounced = true;
            key = "restart";
        } else return;
        MutableText message = Text.translatable("opmatica.update.chat." + key, current.version(),
                OPMaticaClient.OPEN_KEY.getBoundKeyLocalizedText());
        client.inGameHud.getChatHud().addMessage(Text.literal("[OPMatica] ").formatted(Formatting.GOLD)
                .append(message.formatted(Formatting.YELLOW)));
    }

    private static void set(State state, String version) { status = new Status(state, version, ""); }

    private static Version loadedVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id).map(mod -> mod.getMetadata().getVersion()).orElse(null);
    }

    private static String names(List<String> ids) {
        return ids.stream().map(id -> FabricLoader.getInstance().getModContainer(id)
                .map(mod -> mod.getMetadata().getName()).orElse(id)).collect(Collectors.joining(", "));
    }

    private static ModContainer mod() {
        return FabricLoader.getInstance().getModContainer(ModJar.OPMATICA).orElseThrow();
    }

    private static Updater create() {
        FabricLoader loader = FabricLoader.getInstance();
        Version installed = mod().getMetadata().getVersion();
        Path folder = null;
        ModOrigin origin = mod().getOrigin();
        if (origin.getKind() == ModOrigin.Kind.PATH) {
            List<Path> paths = origin.getPaths();
            if (paths.size() == 1) folder = Updater.modsFolderOf(paths.getFirst(), installedBuild());
        }
        return new Updater(new ModrinthClient(Online.Service.UPDATES), Updater.PUBLIC_KEY, installed, installedBuild(),
                loadedVersion("minecraft").getFriendlyString(), ModUpdate::loadedVersion, folder,
                loader.getGameDir().resolve("opmatica").resolve("previous-version"));
    }

    private static JsonObject readState() {
        if (Files.exists(STATE_FILE)) {
            try (Reader reader = Files.newBufferedReader(STATE_FILE)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            } catch (Exception e) {
                LOGGER.debug("Could not read {}", STATE_FILE, e);
            }
        }
        return new JsonObject();
    }

    /** What was stored under the name, or an empty text. */
    private static synchronized String recall(String name) {
        JsonObject state = readState();
        return state.has(name) && state.get(name).isJsonPrimitive() ? state.get(name).getAsString() : "";
    }

    /** Stores the version under the name. Returns false when it was stored before. */
    static synchronized boolean remember(String name, String version) {
        JsonObject state = readState();
        if (state.has(name) && version.equals(state.get(name).getAsString())) return false;
        state.addProperty(name, version);
        try (Writer writer = Files.newBufferedWriter(STATE_FILE)) {
            writer.write(state.toString());
        } catch (Exception e) {
            LOGGER.debug("Could not write {}", STATE_FILE, e);
        }
        return true;
    }

    private ModUpdate() {}
}
