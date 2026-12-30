package com.icecheat.opmatica.client.history;

import com.icecheat.opmatica.client.history.Checkpoint.Kind;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Keeps the states of all schematics on the disk, in one folder per schematic. For worker threads only. One thing happens
 * after the other, because two of them could be about the same schematic.
 */
final class HistoryFiles {
    private static final long HOUR = 60 * 60_000L, DAY = 24 * HOUR;
    /** So long everything stays. After that one state per hour is enough, and later one per day. */
    private static final long KEEP_ALL = 2 * HOUR, KEEP_HOURLY = DAY;
    private static final int MOST = 60;
    /** All schematics together. */
    private static final long MAX_BYTES = 512L << 20;
    private static final String TEMPORARY = ".tmp";

    static Path root() { return FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("history"); }

    /** The folder for a schematic. Its name may contain what is not allowed in a path. */
    private static Path folder(Path root, String schematic) {
        return root.resolve(HexFormat.of().formatHex(sha(schematic.getBytes(StandardCharsets.UTF_8)).digest(), 0, 16));
    }

    private static MessageDigest sha(byte[] first) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(first);
            return digest;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** All states of a schematic, the newest first. */
    static synchronized List<Checkpoint> list(Path root, String schematic) throws IOException { return list(folder(root, schematic)); }

    private static List<Checkpoint> list(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        List<Checkpoint> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.toList()) {
                Checkpoint checkpoint = Checkpoint.of(file, Files.size(file));
                if (checkpoint != null) found.add(checkpoint);
            }
        }
        found.sort(Comparator.comparingLong(Checkpoint::time).reversed());
        return List.copyOf(found);
    }

    /**
     * Keeps a state, unless it is the same as the newest one.
     *
     * @param state must not change any more
     */
    static synchronized void keep(Path root, String schematic, String title, SchematicDocument state, Kind kind, long time) throws IOException {
        Path folder = folder(root, schematic);
        List<Checkpoint> known = list(folder);
        NbtCompound content = SchematicTransfer.toNbt(state, title);
        String digest = digest(content);
        if (!known.isEmpty() && known.getFirst().digest().equals(digest)) {
            if (kind == Kind.MARKED) mark(known.getFirst());
            return;
        }
        // The list goes by the time, also after the clock has been changed.
        if (!known.isEmpty()) time = Math.max(time, known.getFirst().time() + 1);
        Files.createDirectories(folder);
        BlockGrid grid = state.grid();
        long blocks = content.getCompoundOrEmpty("Metadata").getInt("TotalBlocks", 0);
        Path temporary = Files.createTempFile(folder, "", TEMPORARY);
        try {
            NbtIo.writeCompressed(content, temporary);
            Files.move(temporary, folder.resolve(Checkpoint.name(time, kind, grid.width, grid.height, grid.length, blocks, digest)), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        for (Checkpoint old : superfluous(list(folder), time)) Files.deleteIfExists(old.file());
        tidyUp(root, MAX_BYTES, time);
    }

    private static void mark(Checkpoint known) throws IOException {
        if (known.kind() == Kind.MARKED) return;
        Files.move(known.file(), known.file().resolveSibling(Checkpoint.name(known.time(), Kind.MARKED, known.width(), known.height(), known.length(),
                known.blocks(), known.digest())));
    }

    static synchronized void delete(Checkpoint checkpoint) throws IOException { Files.deleteIfExists(checkpoint.file()); }

    /** The schematic has another name now. */
    static synchronized void move(Path root, String before, String now) throws IOException {
        Path source = folder(root, before), target = folder(root, now);
        if (!Files.isDirectory(source) || source.equals(target)) return;
        Files.createDirectories(target);
        for (Checkpoint checkpoint : list(source)) {
            Files.move(checkpoint.file(), target.resolve(checkpoint.file().getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        deleteIfEmpty(source);
    }

    private static void deleteIfEmpty(Path folder) throws IOException {
        try (Stream<Path> rest = Files.list(folder)) {
            if (rest.findAny().isPresent()) return;
        }
        Files.delete(folder);
    }

    /**
     * Which states are not needed any more. The newest one and those that the player wanted always stay.
     *
     * @param known the newest first
     */
    static List<Checkpoint> superfluous(List<Checkpoint> known, long now) {
        List<Checkpoint> result = new ArrayList<>();
        Set<Long> taken = new HashSet<>();
        int kept = 0;
        for (Checkpoint checkpoint : known) {
            if (checkpoint.kind() == Kind.MARKED) continue;
            long age = now - checkpoint.time();
            // Hours and days have different numbers, so both fit into one set.
            boolean wanted = age < KEEP_ALL || taken.add(age < KEEP_HOURLY ? checkpoint.time() / HOUR : -checkpoint.time() / DAY);
            if (kept == 0 || wanted && kept < MOST) kept++;
            else result.add(checkpoint);
        }
        return result;
    }

    /** Deletes the oldest states of all schematics when they need too much space. */
    static void tidyUp(Path root, long maxBytes, long now) throws IOException {
        List<Checkpoint> all = new ArrayList<>();
        long total = 0;
        try (Stream<Path> folders = Files.list(root)) {
            for (Path folder : folders.filter(Files::isDirectory).toList()) {
                List<Checkpoint> known = list(folder);
                for (Checkpoint checkpoint : known) total += checkpoint.fileSize();
                known.stream().skip(1).filter(checkpoint -> checkpoint.kind() != Kind.MARKED).forEach(all::add);
                deleteAbandoned(folder, now);
            }
        }
        all.sort(Comparator.comparingLong(Checkpoint::time));
        for (Checkpoint checkpoint : all) {
            if (total <= maxBytes) return;
            Files.deleteIfExists(checkpoint.file());
            total -= checkpoint.fileSize();
        }
    }

    /** Files that were not finished because the game has crashed. */
    private static void deleteAbandoned(Path folder, long now) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(TEMPORARY)).toList()) {
                if (now - Files.getLastModifiedTime(file).toMillis() > HOUR) Files.deleteIfExists(file);
            }
        }
    }

    /** Two states with the same blocks, contents and entities have the same digest, whenever they were kept. */
    private static String digest(NbtCompound litematic) {
        MessageDigest digest = sha(new byte[0]);
        NbtCompound regions = litematic.getCompoundOrEmpty("Regions");
        for (String name : regions.getKeys()) {
            NbtCompound region = regions.getCompoundOrEmpty(name);
            for (String part : List.of("Position", "Size", "BlockStatePalette")) digest.update(String.valueOf(region.get(part)).getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(8 * 1024);
            for (long blocks : region.getLongArray("BlockStates").orElseGet(() -> new long[0])) {
                buffer.putLong(blocks);
                if (buffer.hasRemaining()) continue;
                digest.update(buffer.flip());
                buffer.clear();
            }
            digest.update(buffer.flip());
            // They have no fixed order.
            for (String part : List.of("TileEntities", "Entities")) {
                NbtList entries = region.getListOrEmpty(part);
                entries.stream().map(Object::toString).sorted().forEach(entry -> digest.update(entry.getBytes(StandardCharsets.UTF_8)));
            }
        }
        return HexFormat.of().formatHex(digest.digest(), 0, 8);
    }

    private HistoryFiles() {}
}
