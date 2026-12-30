package com.icecheat.opmatica.client.library;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.icecheat.opmatica.client.cache.DiskCache;
import com.icecheat.opmatica.client.image.ImageEncoder;
import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.PixelImage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Remembers what the library knows about the files, so that only new and changed ones are unpacked after a start of the
 * game. For worker threads only.
 */
final class LibraryCache {
    private static final long MAX_BYTES = 64L << 20;
    private static final long MAX_PIXELS = 1024 * 1024;

    private record Entry(String path, String title, String folder, SchematicFormat format, long modified, long fileSize,
                         int width, int height, int length, long blocks, String author) {}
    private record Index(List<Entry> entries) {}

    private final DiskCache files;
    private final String version;
    private List<SchematicInfo> stored = List.of();

    /** @param version of the mod, because another one may read or draw the files differently */
    LibraryCache(DiskCache files, String version) {
        this.files = files;
        this.version = version;
    }

    static LibraryCache create(String version) { return new LibraryCache(DiskCache.of("library", MAX_BYTES), version); }

    private String indexKey(Path base) { return "index\n" + version + "\n" + base.toAbsolutePath(); }

    private String pictureKey(SchematicInfo info) {
        return "picture\n" + version + "\n" + info.path().toAbsolutePath() + "\n" + info.modified() + "\n" + info.fileSize();
    }

    List<SchematicInfo> load(Path base) {
        List<SchematicInfo> result = new ArrayList<>();
        byte[] content = files.get(indexKey(base));
        if (content == null) return result;
        try {
            Index index = new Gson().fromJson(new String(content, StandardCharsets.UTF_8), Index.class);
            if (index == null || index.entries() == null) return result;
            for (Entry entry : index.entries()) {
                if (entry.path() == null || entry.title() == null || entry.folder() == null || entry.format() == null || entry.author() == null) continue;
                result.add(new SchematicInfo(base.resolve(entry.path()), entry.title(), entry.folder(), entry.format(), entry.modified(),
                        entry.fileSize(), entry.width(), entry.height(), entry.length(), entry.blocks(), entry.author(), false));
            }
        } catch (JsonParseException | InvalidPathException broken) {
            result.clear();
        }
        stored = List.copyOf(result);
        return result;
    }

    void save(Path base, List<SchematicInfo> infos) {
        // Whether a file is damaged is checked again, it may only have been too big for the free memory.
        List<SchematicInfo> readable = infos.stream().filter(info -> !info.damaged()).toList();
        if (readable.equals(stored)) return;
        stored = readable;
        List<Entry> entries = readable.stream().map(info -> new Entry(base.relativize(info.path()).toString(), info.title(), info.folder(),
                info.format(), info.modified(), info.fileSize(), info.width(), info.height(), info.length(), info.blocks(), info.author())).toList();
        files.put(indexKey(base), new Gson().toJson(new Index(entries)).getBytes(StandardCharsets.UTF_8));
    }

    /** Returns null when the picture has to be drawn. */
    PixelImage picture(SchematicInfo info) {
        String key = pictureKey(info);
        byte[] content = files.get(key);
        if (content == null) return null;
        try {
            PixelImage picture = ImageLoader.decode(content, MAX_PIXELS);
            files.touch(key);
            return picture;
        } catch (IOException damaged) {
            return null;
        }
    }

    void keepPicture(SchematicInfo info, PixelImage picture) {
        try {
            files.put(pictureKey(info), ImageEncoder.png(picture));
        } catch (IOException e) {
            // It is drawn again after the next start.
        }
    }
}
