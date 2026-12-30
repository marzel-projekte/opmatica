package com.icecheat.opmatica.client.library;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Takes the schematics out of a zip file. The zip can come from anywhere, so nothing of it decides where a file is
 * written, and everything has a limit.
 */
final class SchematicArchive {
    static final String EXTENSION = ".zip";
    private static final int MAX_FILES = 1000, MAX_ENTRIES = 50_000;
    private static final long MAX_BYTES = 512L << 20;

    /** @param name file name without any folders, in a form that every system accepts */
    record Unpacked(String name, Path file) {}

    static boolean isArchive(Path file) { return String.valueOf(file.getFileName()).toLowerCase(Locale.ROOT).endsWith(EXTENSION); }

    /** The name without its extension. */
    static String title(Path archive) {
        String name = clean(String.valueOf(archive.getFileName()));
        return name.substring(0, name.length() - EXTENSION.length()).strip();
    }

    /** Unpacks all schematics into a folder that only contains them. Other files in the zip are left out. */
    static List<Unpacked> unpack(Path archive, Path temporary) throws IOException {
        List<Unpacked> found = new ArrayList<>();
        try (ZipFile zip = open(archive)) {
            if (zip.size() > MAX_ENTRIES) throw new IOException("Too many files");
            long left = MAX_BYTES;
            for (ZipEntry entry : (Iterable<ZipEntry>) zip.stream().map(ZipEntry.class::cast)::iterator) {
                String name = clean(entry.getName());
                SchematicFormat format = SchematicFormat.of(name);
                // Names with a dot in front belong to the system of the one who made the zip.
                if (entry.isDirectory() || format == null || name.startsWith(".")) continue;
                if (found.size() == MAX_FILES) throw new IOException("Too many schematics");
                Path target = temporary.resolve(found.size() + format.extension);
                try (InputStream in = zip.getInputStream(entry); OutputStream out = Files.newOutputStream(target)) {
                    left -= copy(in, out, left);
                }
                found.add(new Unpacked(name, target));
            }
        }
        return found;
    }

    private static ZipFile open(Path archive) throws IOException {
        try {
            return new ZipFile(archive.toFile(), StandardCharsets.UTF_8);
        } catch (ZipException e) {
            // Old programs write names like DOS did.
            if (!Charset.isSupported("IBM437")) throw e;
            return new ZipFile(archive.toFile(), Charset.forName("IBM437"));
        }
    }

    /** The size that a zip states cannot be trusted, so the bytes are counted. */
    private static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[1 << 16];
        long total = 0;
        for (int read; (read = in.read(buffer)) >= 0; ) {
            total += read;
            if (total > limit) throw new IOException("Too big");
            out.write(buffer, 0, read);
        }
        return total;
    }

    private static String clean(String path) {
        String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\x00-\\x1F<>:\"|?*]", "_").strip();
        // Windows reserves some names for devices.
        if (name.matches("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?")) name = "_" + name;
        return name.length() > 120 ? name.substring(name.length() - 120) : name;
    }

    private SchematicArchive() {}
}
