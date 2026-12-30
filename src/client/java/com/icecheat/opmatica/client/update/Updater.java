package com.icecheat.opmatica.client.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Asks Modrinth for a newer version and puts it into the mods folder. Works with files and the network only.
 * A higher version number is newer. With the same number, because the file on Modrinth can be replaced, and between files in
 * the mods folder it is the time of the build.
 */
final class Updater {
    private static final Logger LOGGER = LogManager.getLogger("OPMatica/Update");
    private static final String TEMPORARY_FILE = "opmatica-update.tmp";
    /** Only the owner of the matching private key can publish updates, not even somebody with access to the page on Modrinth. See build.gradle. */
    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAvzKyfXMHDkB3BEeZz+lJ+hqDgw4cbdP+qy8ARf69N04=";
    /** Base64 of an Ed25519 signature. It is the end of the file and covers everything before it. */
    private static final int SIGNATURE_LENGTH = 88;

    private static final Comparator<Release> NEWER = Comparator.comparing(Release::version, Version::compareTo).thenComparing(Release::published);

    /** The new version needs other versions of these mods. With them missing the game would not start any more. */
    static final class UnmetDependencies extends IOException {
        final transient List<String> mods;

        UnmetDependencies(List<String> mods) {
            super("Other mods are too old or missing: " + String.join(", ", mods));
            this.mods = mods;
        }
    }

    /**
     * @param build   0 when it is not known yet
     * @param content the file when it had to be downloaded to find out whether it is newer, or null
     */
    record Release(SemanticVersion version, ModrinthRelease file, Instant published, long build, byte[] content) {}

    private final ModrinthClient modrinth;
    private final String publicKey;
    private final Version installed;
    private final long installedBuild;
    private final String minecraft;
    private final Function<String, Version> loadedMods;
    private final Path modsFolder;
    private final Path previousFolder;
    /** The running file and what has to be in it for the next start, while Windows does not let go of it. */
    private Path locked;
    private byte[] replacement;

    /**
     * @param minecraft      only versions for this version of the game are used
     * @param loadedMods     version of a loaded mod by its id, or null
     * @param modsFolder     where the running file lies, or null when it cannot be replaced
     * @param previousFolder receives the replaced version
     */
    Updater(ModrinthClient modrinth, String publicKey, Version installed, long installedBuild, String minecraft,
            Function<String, Version> loadedMods, Path modsFolder, Path previousFolder) {
        this.modrinth = modrinth;
        this.publicKey = publicKey;
        this.installed = installed;
        this.installedBuild = installedBuild;
        this.minecraft = minecraft;
        this.loadedMods = loadedMods;
        this.modsFolder = modsFolder;
        this.previousFolder = previousFolder;
    }

    /**
     * The mods folder that the running file was loaded from, or null.
     * LabyMod starts a converted copy from "remapped", the file of the player lies in "mods" next to it.
     */
    static Path modsFolderOf(Path runningFile, long installedBuild) {
        if (!Files.isRegularFile(runningFile) || runningFile.toAbsolutePath().getParent() == null) return null;
        Path folder = runningFile.toAbsolutePath().getParent();
        if (folder.endsWith("remapped")) folder = folder.resolveSibling("mods");
        try {
            for (ModJar jar : ModJar.findIn(folder, ModJar.OPMATICA)) {
                if (jar.build() == installedBuild) return folder;
            }
        } catch (IOException e) {
            LOGGER.debug("Could not read the mods folder", e);
        }
        return null;
    }

    boolean canInstall() { return modsFolder != null; }
    Path modsFolder() { return modsFolder; }

    /**
     * Moves builds older than the running one out of the mods folder.
     *
     * @return a newer file that is in the folder but was not loaded, or null
     */
    ModJar tidyUp() throws IOException {
        if (modsFolder == null) return null;
        ModJar unused = null;
        for (ModJar jar : ModJar.findIn(modsFolder, ModJar.OPMATICA)) {
            if (jar.build() > installedBuild) unused = jar;
            else if (jar.build() < installedBuild) {
                try {
                    moveAway(jar.path());
                } catch (IOException e) {
                    LOGGER.debug("Could not move {}", jar.path().getFileName(), e);
                }
            }
        }
        return unused;
    }

    /**
     * The newest version on Modrinth when it is newer than the running one, otherwise null. Alpha versions are left out.
     *
     * @param known   checksum of a file with the number of the running version that is not newer, so it is not loaded again
     * @param useless receives such a checksum
     */
    Release check(String known, Consumer<String> useless) throws IOException, InterruptedException {
        try {
            Release newest = null;
            for (JsonElement element : JsonParser.parseString(new String(modrinth.versions(), StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonObject entry = element.getAsJsonObject();
                if (entry.get("version_type").getAsString().equals("alpha") || !contains(entry, "loaders", "fabric")
                        || !contains(entry, "game_versions", minecraft)) continue;
                SemanticVersion version;
                try {
                    version = SemanticVersion.parse(entry.get("version_number").getAsString());
                } catch (VersionParsingException e) {
                    continue;
                }
                Release release = new Release(version, file(entry), Instant.parse(entry.get("date_published").getAsString()), 0, null);
                if (newest == null || NEWER.compare(release, newest) > 0) newest = release;
            }
            int difference = newest == null ? -1 : newest.version().compareTo(installed);
            return difference == 0 ? replaced(newest, known, useless) : difference > 0 ? newest : null;
        } catch (RuntimeException e) {
            throw new IOException("Unexpected answer", e);
        }
    }

    /** The number is the same, so only the file itself tells whether it is newer. */
    private Release replaced(Release release, String known, Consumer<String> useless) throws IOException, InterruptedException {
        String checksum = release.file().sha512();
        if (modsFolder == null || checksum.equalsIgnoreCase(known)) return null;
        for (ModJar jar : ModJar.findIn(modsFolder, ModJar.OPMATICA)) {
            if (jar.build() == installedBuild && ModrinthClient.sha512(Files.readAllBytes(jar.path())).equalsIgnoreCase(checksum)) return null;
        }
        byte[] content = modrinth.download(release.file());
        long build = isSigned(content) ? buildOf(content) : 0;
        if (build <= installedBuild) {
            useless.accept(checksum);
            return null;
        }
        return new Release(release.version(), release.file(), release.published(), build, content);
    }

    private long buildOf(byte[] content) throws IOException {
        Path temporary = modsFolder.resolve(TEMPORARY_FILE);
        try {
            Files.write(temporary, content);
            ModJar jar = ModJar.read(temporary);
            return jar == null || !jar.id().equals(ModJar.OPMATICA) || jar.version().compareTo(installed) != 0 ? 0 : jar.build();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean contains(JsonObject entry, String list, String value) {
        return entry.getAsJsonArray(list).contains(new JsonPrimitive(value));
    }

    private static ModrinthRelease file(JsonObject entry) {
        JsonObject file = null;
        for (JsonElement element : entry.getAsJsonArray("files")) {
            if (file == null || element.getAsJsonObject().get("primary").getAsBoolean()) file = element.getAsJsonObject();
        }
        return new ModrinthRelease(file.get("filename").getAsString(), file.get("url").getAsString(),
                file.getAsJsonObject("hashes").get("sha512").getAsString(), file.get("size").getAsLong());
    }

    /** Downloads and checks the file. It is used from the next start of the game. */
    void install(Release release) throws IOException, InterruptedException {
        if (modsFolder == null) throw new IOException("The running file is not in a mods folder");
        byte[] content = release.content() != null ? release.content() : modrinth.download(release.file());
        if (!isSigned(content)) throw new IOException("The file is damaged or not from the author of OPMatica");
        Path temporary = modsFolder.resolve(TEMPORARY_FILE);
        try {
            Files.write(temporary, content);
            ModJar jar = ModJar.read(temporary);
            // An old file has a valid signature too. Nobody may bring back its faults.
            if (jar == null || !jar.id().equals(ModJar.OPMATICA) || jar.build() <= installedBuild || jar.version().compareTo(release.version()) != 0) {
                throw new IOException("The file on Modrinth is not OPMatica " + release.version().getFriendlyString());
            }
            List<String> unmet = jar.unmet(loadedMods);
            if (!unmet.isEmpty()) throw new UnmetDependencies(unmet);
            replace(temporary, modsFolder.resolve("opmatica-" + jar.version().getFriendlyString() + "-" + jar.build() + ".jar"), content);
        } finally {
            Files.deleteIfExists(temporary);
        }
        LOGGER.info("Installed OPMatica {} for the next start", release.version().getFriendlyString());
    }

    /** Never leaves two files with the same version in the folder, because Fabric could then load the old one. */
    private synchronized void replace(Path file, Path target, byte[] content) throws IOException {
        Path running = null;
        for (ModJar jar : ModJar.findIn(modsFolder, ModJar.OPMATICA)) if (jar.build() == installedBuild) running = jar.path();
        if (running == null) throw new IOException("The running file is no longer in the mods folder");
        Path previous;
        try {
            previous = moveAway(running);
        } catch (IOException inUse) {
            LOGGER.debug("{} is replaced when the game ends", running.getFileName(), inUse);
            locked = running;
            replacement = content;
            return;
        }
        try {
            ModrinthClient.move(file, target);
        } catch (IOException e) {
            Files.move(previous, running);
            throw e;
        }
    }

    /**
     * The last thing when the game ends. Windows does not move a file that is in use, but it can be written to. No class
     * can be loaded from it afterwards.
     */
    synchronized void finish() throws IOException {
        if (locked == null) return;
        Files.createDirectories(previousFolder);
        Path previous = previousFolder.resolve(locked.getFileName());
        Files.copy(locked, previous, StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.write(locked, replacement);
        } catch (IOException e) {
            Files.write(locked, Files.readAllBytes(previous));
            throw e;
        }
        locked = null;
    }

    private Path moveAway(Path file) throws IOException {
        Files.createDirectories(previousFolder);
        return Files.move(file, previousFolder.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
    }

    private boolean isSigned(byte[] content) {
        int length = content.length - SIGNATURE_LENGTH;
        if (length <= 0) return false;
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey))));
            signature.update(content, 0, length);
            return signature.verify(Base64.getDecoder().decode(new String(content, length, SIGNATURE_LENGTH, StandardCharsets.ISO_8859_1)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }
}
