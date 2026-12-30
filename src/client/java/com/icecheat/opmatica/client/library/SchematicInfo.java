package com.icecheat.opmatica.client.library;

import java.nio.file.Path;

/**
 * What the library knows about one file without keeping its blocks in memory.
 *
 * @param folder  folder below the schematics folder with forward slashes, empty for the folder itself
 * @param blocks  number of blocks without air, or -1 when the file does not say
 * @param damaged the file exists but could not be read
 */
public record SchematicInfo(Path path, String title, String folder, SchematicFormat format, long modified,
                            long fileSize, int width, int height, int length, long blocks, String author,
                            boolean damaged) {
    private static final int MAP_SIZE = 128;

    /** Path below the schematics folder. Identifies the file in the config. */
    public String key() {
        String name = path.getFileName().toString();
        return folder.isEmpty() ? name : folder + "/" + name;
    }

    /** True when the footprint matches whole maps, with or without the extra row that shades the first line. */
    public boolean isMapart() {
        return width > 0 && length > 1 && width % MAP_SIZE == 0
                && (length % MAP_SIZE == 0 || length % MAP_SIZE == 1);
    }

    public int mapColumns() { return width / MAP_SIZE; }
    public int mapRows() { return length / MAP_SIZE; }
}
