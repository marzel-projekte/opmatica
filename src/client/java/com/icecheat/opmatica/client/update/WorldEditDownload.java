package com.icecheat.opmatica.client.update;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Online;
import net.fabricmc.loader.api.FabricLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Fetches WorldEdit from Modrinth when it is missing and the player agrees. */
public final class WorldEditDownload {
    public enum State {
        /** Nothing was done yet. */
        NONE,
        LOADING,
        /** It lies in the mods folder, the next start uses it. */
        RESTART,
        FAILED
    }

    public static final String VERSION = "7.4.2";

    private static final Logger LOGGER = LogManager.getLogger("OPMatica/Update");
    private static final String MOD_ID = "worldedit";
    private static final String TEMPORARY_FILE = "opmatica-worldedit.tmp";
    /** The version that the creative mode was tested with. Its checksum is fixed, so no other file can take its place. */
    static final ModrinthRelease RELEASE = new ModrinthRelease("worldedit-mod-7.4.2.jar",
            "https://cdn.modrinth.com/data/1u6JkXh5/versions/oY3E2pzA/worldedit-mod-7.4.2.jar",
            "79f206c283421e68972e7df2b7f4c393506ff450ea5e58b8f6baafd762092eef"
                    + "07015edcdced6a4f536904ac048d69b2a86fa2fbf74e9d159cef9d2372042a2a", 6_970_159);

    private static volatile State state = State.NONE;
    private static volatile boolean news;
    private static boolean asked;

    public static State state() { return state; }

    /** True when WorldEdit is missing, may be downloaded, and OPMatica knows the mods folder to put it into. */
    public static boolean isPossible() {
        return !FabricLoader.getInstance().isModLoaded(MOD_ID) && ModUpdate.canInstall()
                && Online.isAllowed(Online.Service.MODRINTH);
    }

    /** True a single time, so that the player is asked only once. */
    public static boolean takeOffer() {
        if (asked || state != State.NONE || !isPossible()) return false;
        asked = true;
        return ModUpdate.remember("offeredWorldEdit", VERSION);
    }

    /** True once after a download has ended, whether it worked or not. */
    public static boolean takeNews() {
        if (!news) return false;
        news = false;
        return true;
    }

    /** Downloads WorldEdit in the background. */
    public static synchronized void start() {
        if (state == State.LOADING || state == State.RESTART || !isPossible()) return;
        Path folder = ModUpdate.modsFolder();
        state = State.LOADING;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            try {
                install(new ModrinthClient(Online.Service.MODRINTH), RELEASE, folder);
                state = State.RESTART;
            } catch (Exception e) {
                LOGGER.warn("WorldEdit could not be installed", e);
                state = State.FAILED;
            }
            news = true;
        });
    }

    static void install(ModrinthClient client, ModrinthRelease release, Path folder) throws IOException, InterruptedException {
        // The player may have added it by hand since the game was started.
        if (!ModJar.findIn(folder, MOD_ID).isEmpty()) return;
        byte[] content = client.download(release);
        Path temporary = folder.resolve(TEMPORARY_FILE);
        try {
            Files.write(temporary, content);
            ModrinthClient.move(temporary, folder.resolve(release.fileName()));
        } finally {
            Files.deleteIfExists(temporary);
        }
        LOGGER.info("Installed WorldEdit {} for the next start", VERSION);
    }

    private WorldEditDownload() {}
}
