package com.icecheat.opmatica.client.history;

import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One kept state of a schematic. Its file is a normal litematic, and everything else that has to be known about it is part
 * of the file name, so that a list can be shown without opening the files.
 *
 * @param time     when it was kept, in milliseconds since 1970
 * @param blocks   how many blocks it has
 * @param digest   the same for the same content
 * @param fileSize in bytes
 */
public record Checkpoint(Path file, long time, Kind kind, int width, int height, int length, long blocks, String digest, long fileSize) {
    public enum Kind {
        /** As the player has found it. */
        ENTERED,
        AUTOMATIC,
        /** The player wanted it, so only the player deletes it. */
        MARKED,
        /** As it was before the player went back to another state. */
        BEFORE,
        LEFT
    }

    private static final Pattern NAME = Pattern.compile("(\\d{1,15})-([A-Z]+)-(\\d{1,8})x(\\d{1,8})x(\\d{1,8})-(\\d{1,10})-([0-9a-f]{16})\\.litematic");

    static String name(long time, Kind kind, int width, int height, int length, long blocks, String digest) {
        return time + "-" + kind + "-" + width + "x" + height + "x" + length + "-" + blocks + "-" + digest + SchematicFormat.LITEMATIC.extension;
    }

    /** Returns null for a file that is something else. */
    static Checkpoint of(Path file, long fileSize) {
        Matcher name = NAME.matcher(file.getFileName().toString());
        if (!name.matches()) return null;
        for (Kind kind : Kind.values()) {
            if (!kind.name().equals(name.group(2))) continue;
            return new Checkpoint(file, Long.parseLong(name.group(1)), kind, Integer.parseInt(name.group(3)), Integer.parseInt(name.group(4)),
                    Integer.parseInt(name.group(5)), Long.parseLong(name.group(6)), name.group(7), fileSize);
        }
        return null;
    }

    /** For the picture of it. */
    public SchematicInfo info() {
        return new SchematicInfo(file, "", "", SchematicFormat.LITEMATIC, time, fileSize, width, height, length, blocks, "", false);
    }
}
