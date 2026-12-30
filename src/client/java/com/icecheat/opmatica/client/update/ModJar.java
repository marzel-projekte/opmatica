package com.icecheat.opmatica.client.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A mod in a mods folder.
 *
 * @param build   when OPMatica was built, in seconds since 1970, or 0 when the file does not say it
 * @param depends the versions of other mods that it needs, by mod id. One of the entries has to match.
 */
record ModJar(Path path, String id, Version version, long build, Map<String, List<VersionPredicate>> depends) {
    static final String OPMATICA = "opmatica";
    static final String BUILD = "opmatica:build";

    /** Returns null when the file is not a Fabric mod. */
    static ModJar read(Path path) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry entry = zip.getEntry("fabric.mod.json");
            if (entry == null) return null;
            try (Reader reader = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                String id = json.get("id").getAsString();
                return new ModJar(path, id, Version.parse(json.get("version").getAsString()), readBuild(json), readDepends(json));
            }
        } catch (VersionParsingException | RuntimeException e) {
            throw new IOException("Unreadable mod file " + path.getFileName(), e);
        }
    }

    private static long readBuild(JsonObject json) {
        JsonObject custom = json.getAsJsonObject("custom");
        return custom != null && custom.has(BUILD) ? custom.get(BUILD).getAsLong() : 0;
    }

    private static Map<String, List<VersionPredicate>> readDepends(JsonObject json) throws VersionParsingException {
        Map<String, List<VersionPredicate>> depends = new TreeMap<>();
        if (!json.has("depends")) return depends;
        for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("depends").entrySet()) {
            List<VersionPredicate> accepted = new ArrayList<>();
            if (entry.getValue().isJsonArray()) {
                for (JsonElement range : entry.getValue().getAsJsonArray()) accepted.add(VersionPredicate.parse(range.getAsString()));
            } else accepted.add(VersionPredicate.parse(entry.getValue().getAsString()));
            depends.put(entry.getKey(), accepted);
        }
        return depends;
    }

    /** Ids of the mods that are missing or have an unsuitable version. The function returns null for a missing mod. */
    List<String> unmet(Function<String, Version> loaded) {
        List<String> unmet = new ArrayList<>();
        depends.forEach((id, accepted) -> {
            Version present = loaded.apply(id);
            if (present == null || accepted.stream().noneMatch(range -> range.test(present))) unmet.add(id);
        });
        return unmet;
    }

    /** Every file of the mod directly inside the folder. */
    static List<ModJar> findIn(Path folder, String id) throws IOException {
        List<Path> files;
        try (Stream<Path> entries = Files.list(folder)) {
            files = entries.filter(file -> file.getFileName().toString().endsWith(".jar") && Files.isRegularFile(file)).toList();
        }
        List<ModJar> found = new ArrayList<>();
        for (Path file : files) {
            try {
                ModJar jar = read(file);
                if (jar != null && jar.id().equals(id)) found.add(jar);
            } catch (IOException ignored) {
                // A broken file of another mod is none of our business.
            }
        }
        return found;
    }
}
