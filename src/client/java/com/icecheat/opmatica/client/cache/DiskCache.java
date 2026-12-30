package com.icecheat.opmatica.client.cache;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * Keeps results between two starts of the game, so that they are not loaded or calculated again. Everything in here can be
 * deleted at any time. A cache that does not work is never an error, it only costs time. For worker threads only.
 */
public final class DiskCache {
    private static final String TEMPORARY = ".tmp";

    private record Stored(Path path, long size, long used) {}

    private final Path folder;
    private final long maxBytes;
    private boolean tidied;

    /** @param maxBytes the files that were not used for the longest time are deleted beyond this size */
    public DiskCache(Path folder, long maxBytes) {
        this.folder = folder;
        this.maxBytes = maxBytes;
    }

    /** A folder inside the game folder. */
    public static DiskCache of(String name, long maxBytes) { return new DiskCache(folder().resolve(name), maxBytes); }

    public static Path folder() { return FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("cache"); }

    /** Returns null when there is nothing under this name. */
    public byte[] get(String key) { return get(key, Long.MAX_VALUE); }

    /** Like {@link #get(String)}, but null for something older than the given age. Old entries stay as a fallback. */
    public byte[] get(String key, long maxAgeMillis) {
        Path file = file(key);
        try {
            if (!Files.isRegularFile(file)) return null;
            long now = System.currentTimeMillis();
            if (maxAgeMillis != Long.MAX_VALUE) {
                // Here the time says when the entry was stored, so it is left alone.
                long age = now - Files.getLastModifiedTime(file).toMillis();
                return age >= 0 && age < maxAgeMillis ? Files.readAllBytes(file) : null;
            }
            return Files.readAllBytes(file);
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    /** Marks an entry as used, so that others are deleted first. Not for entries with an age. */
    public void touch(String key) {
        try {
            Files.setLastModifiedTime(file(key), FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException | SecurityException e) {
            // It is only deleted a little earlier.
        }
    }

    public void put(String key, byte[] content) {
        Path target = file(key), temporary = null;
        try {
            Files.createDirectories(folder);
            // Two threads may store the same entry, and a crash must not leave half a file behind.
            temporary = Files.createTempFile(folder, "", TEMPORARY);
            Files.write(temporary, content);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            tidyUp();
        } catch (IOException | SecurityException e) {
            try {
                if (temporary != null) Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // The next start tidies up.
            }
        }
    }

    /** Once per start is enough, the limit does not have to be exact. */
    private synchronized void tidyUp() throws IOException {
        if (tidied) return;
        tidied = true;
        List<Stored> files = new ArrayList<>();
        long total = 0, now = System.currentTimeMillis();
        try (Stream<Path> found = Files.list(folder)) {
            for (Path path : found.toList()) {
                long size = Files.size(path), used = Files.getLastModifiedTime(path).toMillis();
                if (path.getFileName().toString().endsWith(TEMPORARY)) {
                    if (now - used > 60 * 60_000) Files.deleteIfExists(path);
                    continue;
                }
                files.add(new Stored(path, size, used));
                total += size;
            }
        }
        files.sort(Comparator.comparingLong(Stored::used));
        for (Stored file : files) {
            if (total <= maxBytes) return;
            Files.deleteIfExists(file.path());
            total -= file.size();
        }
    }

    /** Keys may come from a server, so they never become part of a path. */
    private Path file(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return folder.resolve(HexFormat.of().formatHex(hash, 0, 20));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
