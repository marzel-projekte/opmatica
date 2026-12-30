package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.image.PixelImage;
import net.minecraft.nbt.NbtCompound;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The schematics folder of Litematica as a list. Files are read in the background, everything else is called
 * from and reported back to the main thread. Nothing is ever deleted for good: removed files are moved away.
 */
public final class SchematicLibrary {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_RECENT = 12;
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_PREVIEWS = 160;
    private static final int MAX_WAITING_PREVIEWS = 48;
    /** Pictures that only have to be read from the disk arrive together, so they do not wait for a frame each. */
    private static final int PREVIEWS_AT_ONCE = 12;
    /** Where plots from the plot planner are kept until the player sorts them. */
    private static final String PLOT_FOLDER = "Plots";
    /** Bigger files are listed without a picture, because unpacking them would need too much memory. */
    private static final long MAX_PREVIEW_FILE = 24L << 20;

    /** Why a file operation was refused. The name is part of the translation key. */
    public enum Problem { NAME_EMPTY, NAME_INVALID, NAME_LONG, EXISTS, FOLDER_EXISTS, MISSING, FAILED }

    /** @param empty zip files without any schematic */
    public record ImportResult(List<SchematicInfo> imported, List<String> rejected, List<String> empty) {}

    private final Supplier<Path> folder;
    private final Path removedFolder;
    private final Executor background;
    private final Executor mainThread;
    private final LibraryCache cache;
    private BiConsumer<SchematicInfo, SchematicInfo> moveListener = (before, now) -> {};

    private List<SchematicInfo> entries = List.of();
    private List<String> folders = List.of();
    /** Content of the folders, as long as the entries are the same list. */
    private final Map<String, List<SchematicInfo>> below = new HashMap<>();
    private List<SchematicInfo> belowOf;
    private final List<String> recent = new ArrayList<>();
    private boolean loading;
    private boolean refreshAgain;
    private boolean loadedOnce;

    private final Map<PreviewKey, Optional<PixelImage>> previews = new LinkedHashMap<>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<PreviewKey, Optional<PixelImage>> eldest) {
            return size() > MAX_PREVIEWS;
        }
    };
    private final Deque<SchematicInfo> waitingPreviews = new ArrayDeque<>();
    private boolean previewRunning;

    private record PreviewKey(Path path, long modified, long size) {
        static PreviewKey of(SchematicInfo info) { return new PreviewKey(info.path(), info.modified(), info.fileSize()); }
    }

    /**
     * @param folder        asked again for every scan, because the player can change it in Litematica
     * @param removedFolder where removed schematics are kept
     * @param version       of the mod
     */
    public SchematicLibrary(Supplier<Path> folder, Path removedFolder, String version, Executor background, Executor mainThread) {
        this.cache = LibraryCache.create(version);
        this.folder = folder;
        this.removedFolder = removedFolder;
        this.background = background;
        this.mainThread = mainThread;
    }

    /** @param listener gets every schematic that has another name or lies in another folder, as it was and as it is now */
    public void setMoveListener(BiConsumer<SchematicInfo, SchematicInfo> listener) { moveListener = listener; }

    // ---- List ------------------------------------------------------------------------------------------------

    public List<SchematicInfo> entries() { return entries; }

    /** All folders below the schematics folder, also empty ones, with forward slashes and in the order of their names. */
    public List<String> folders() { return folders; }

    /** The place of one of the folders. Empty text stands for the schematics folder itself. */
    public Path path(String directory) { return folder.get().resolve(directory); }

    /** True until the first scan has finished. */
    public boolean isLoading() { return !loadedOnce; }

    public Path folder() { return folder.get(); }
    public Path removedFolder() { return removedFolder; }

    /** Reads the folder again. Unchanged files are not opened a second time. */
    public void refresh() {
        if (loading) {
            refreshAgain = true;
            return;
        }
        loading = true;
        Path base = folder.get();
        Map<PreviewKey, SchematicInfo> known = new HashMap<>();
        for (SchematicInfo info : entries) known.put(PreviewKey.of(info), info);
        boolean first = !loadedOnce;
        background.execute(() -> {
            Scan found = new Scan(List.of(), List.of());
            try {
                if (first) for (SchematicInfo info : cache.load(base)) known.put(PreviewKey.of(info), info);
                found = scan(base, known);
                cache.save(base, found.entries());
            } finally {
                Scan result = found;
                mainThread.execute(() -> {
                    entries = result.entries();
                    folders = result.folders();
                    loading = false;
                    loadedOnce = true;
                    if (refreshAgain) {
                        refreshAgain = false;
                        refresh();
                    }
                });
            }
        });
    }

    private record Scan(List<SchematicInfo> entries, List<String> folders) {}

    private static Scan scan(Path base, Map<PreviewKey, SchematicInfo> known) {
        List<SchematicInfo> found = new ArrayList<>();
        List<String> directories = new ArrayList<>();
        try {
            Files.walkFileTree(base, EnumSet.of(FileVisitOption.FOLLOW_LINKS), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    if (!directory.equals(base)) directories.add(base.relativize(directory).toString().replace('\\', '/'));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (!attributes.isRegularFile() || SchematicFormat.of(file.getFileName().toString()) == null) {
                        return FileVisitResult.CONTINUE;
                    }
                    SchematicInfo same = known.get(
                            new PreviewKey(file, attributes.lastModifiedTime().toMillis(), attributes.size()));
                    try {
                        found.add(same != null ? same : SchematicReader.readInfo(base, file));
                    } catch (IOException ignored) {
                        // The file disappeared while the folder was being read.
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException e) { return FileVisitResult.CONTINUE; }
            });
        } catch (IOException ignored) {
            // An unreadable folder is shown as an empty library.
        }
        return new Scan(List.copyOf(found), sorted(directories));
    }

    private static List<String> sorted(List<String> directories) {
        return directories.stream().distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    // ---- Recently used ---------------------------------------------------------------------------------------

    /** Keys of the recently used schematics, newest first. */
    public List<String> recentKeys() { return List.copyOf(recent); }

    public void setRecentKeys(List<String> keys) {
        recent.clear();
        for (String key : keys) {
            if (key != null && !recent.contains(key) && recent.size() < MAX_RECENT) recent.add(key);
        }
    }

    public void markUsed(SchematicInfo info) {
        recent.remove(info.key());
        recent.addFirst(info.key());
        while (recent.size() > MAX_RECENT) recent.removeLast();
    }

    /** The recently used schematics that still exist, newest first. */
    public List<SchematicInfo> recentEntries() {
        List<SchematicInfo> result = new ArrayList<>();
        for (String key : recent) {
            for (SchematicInfo info : entries) {
                if (info.key().equals(key)) {
                    result.add(info);
                    break;
                }
            }
        }
        return result;
    }

    // ---- Changes ---------------------------------------------------------------------------------------------

    /** Renames the file. Returns null on success. */
    public Problem rename(SchematicInfo info, String newTitle, Consumer<SchematicInfo> done) {
        String title = newTitle.strip();
        Problem problem = checkName(title);
        if (problem != null) return problem;
        String oldName = info.path().getFileName().toString();
        String newName = title + oldName.substring(info.title().length());
        if (newName.equals(oldName)) {
            done.accept(info);
            return null;
        }
        Path target;
        try {
            target = info.path().resolveSibling(newName);
        } catch (InvalidPathException e) {
            return Problem.NAME_INVALID;
        }
        return moveFile(info, target, title, info.folder(), done);
    }

    /** Moves the file into another folder of the library, where empty text is the schematics folder. Returns null on success. */
    public Problem move(SchematicInfo info, String directory, Consumer<SchematicInfo> done) {
        if (directory.equals(info.folder())) return null;
        return moveFile(info, path(directory).resolve(info.path().getFileName()), info.title(), directory, done);
    }

    private Problem moveFile(SchematicInfo info, Path target, String title, String directory, Consumer<SchematicInfo> done) {
        try {
            if (!Files.exists(info.path()) || !Files.isDirectory(target.getParent())) return Problem.MISSING;
            // Changing only upper and lower case points to the same file on Windows.
            if (Files.exists(target) && !Files.isSameFile(info.path(), target)) return Problem.EXISTS;
            Files.move(info.path(), target);
        } catch (IOException | SecurityException e) {
            return Problem.FAILED;
        }
        done.accept(moved(info, target, title, directory));
        refresh();
        return null;
    }

    /** The file of a schematic is now somewhere else. */
    private SchematicInfo moved(SchematicInfo info, Path target, String title, String directory) {
        SchematicInfo changed = new SchematicInfo(target, title, directory, info.format(), info.modified(),
                info.fileSize(), info.width(), info.height(), info.length(), info.blocks(), info.author(), info.damaged());
        Optional<PixelImage> preview = previews.remove(PreviewKey.of(info));
        if (preview != null) previews.put(PreviewKey.of(changed), preview);
        recent.replaceAll(key -> key.equals(info.key()) ? changed.key() : key);
        replace(info, changed);
        moveListener.accept(info, changed);
        return changed;
    }

    // ---- Folders ---------------------------------------------------------------------------------------------

    /** The schematics in a folder and in everything below it. */
    public List<SchematicInfo> entriesBelow(String directory) {
        // The page of the library asks for every folder in every frame.
        if (belowOf != entries) below.clear();
        belowOf = entries;
        return below.computeIfAbsent(directory, key -> entries.stream().filter(info -> isInside(info.folder(), key)).toList());
    }

    /** True for the folder itself and for everything below it. */
    public static boolean isInside(String directory, String parent) {
        return parent.isEmpty() || directory.equals(parent) || directory.startsWith(parent + "/");
    }

    /** The folder around this one. Empty for the schematics folder. */
    public static String parent(String directory) { return directory.substring(0, Math.max(0, directory.lastIndexOf('/'))); }
    public static String name(String directory) { return directory.substring(directory.lastIndexOf('/') + 1); }
    private static String child(String parent, String name) { return parent.isEmpty() ? name : parent + "/" + name; }

    /** The folder for new plots. It is made with the first one. */
    public String plotFolder() {
        // Windows does not tell upper and lower case apart.
        return folders.stream().filter(PLOT_FOLDER::equalsIgnoreCase).findFirst().orElse(PLOT_FOLDER);
    }

    /** Whether the schematic still lies where the plot planner has put it. */
    public static boolean isUnsortedPlot(SchematicInfo info) { return PLOT_FOLDER.equalsIgnoreCase(info.folder()); }

    private static Problem checkFolderName(String name) {
        // Windows drops a dot at the end, and the folder would then have another name.
        return name.endsWith(".") ? Problem.NAME_INVALID : checkName(name);
    }

    /** Makes a new folder. Returns null on success. */
    public Problem createFolder(String parent, String newName, Consumer<String> done) {
        String name = newName.strip();
        Problem problem = checkFolderName(name);
        if (problem != null) return problem;
        try {
            Path target = path(parent).resolve(name);
            if (Files.exists(target)) return Problem.FOLDER_EXISTS;
            Files.createDirectories(target);
        } catch (InvalidPathException e) {
            return Problem.NAME_INVALID;
        } catch (IOException | SecurityException e) {
            return Problem.FAILED;
        }
        List<String> changed = new ArrayList<>(folders);
        changed.add(child(parent, name));
        folders = sorted(changed);
        done.accept(child(parent, name));
        refresh();
        return null;
    }

    /**
     * Renames a folder. Returns null on success.
     *
     * @param moved gets every schematic in it as it was and as it is now
     */
    public Problem renameFolder(String directory, String newName, BiConsumer<SchematicInfo, SchematicInfo> moved) {
        String name = newName.strip();
        Problem problem = checkFolderName(name);
        if (problem != null) return problem;
        String renamed = child(parent(directory), name);
        if (renamed.equals(directory)) return null;
        Path source = path(directory);
        try {
            Path target = source.resolveSibling(name);
            if (!Files.isDirectory(source)) return Problem.MISSING;
            if (Files.exists(target) && !Files.isSameFile(source, target)) return Problem.FOLDER_EXISTS;
            Files.move(source, target);
        } catch (InvalidPathException e) {
            return Problem.NAME_INVALID;
        } catch (IOException | SecurityException e) {
            return Problem.FAILED;
        }
        for (SchematicInfo info : entriesBelow(directory)) {
            String place = renamed + info.folder().substring(directory.length());
            moved.accept(info, moved(info, path(place).resolve(info.path().getFileName()), info.title(), place));
        }
        folders = sorted(folders.stream().map(old -> isInside(old, directory) ? renamed + old.substring(directory.length()) : old).toList());
        refresh();
        return null;
    }

    /** Moves a folder with everything in it out of the library. Returns null on success. */
    public Problem removeFolder(String directory) {
        // The schematics folder itself always stays.
        if (directory.isEmpty()) return Problem.FAILED;
        try {
            if (Files.exists(path(directory))) {
                Files.createDirectories(removedFolder);
                Files.move(path(directory), freeName(removedFolder, name(directory)));
            }
        } catch (IOException | SecurityException e) {
            return Problem.FAILED;
        }
        for (SchematicInfo info : entriesBelow(directory)) {
            recent.remove(info.key());
            replace(info, null);
        }
        folders = folders.stream().filter(old -> !isInside(old, directory)).toList();
        refresh();
        return null;
    }

    private static Problem checkName(String title) {
        if (title.isEmpty()) return Problem.NAME_EMPTY;
        if (title.length() > MAX_NAME_LENGTH) return Problem.NAME_LONG;
        // Refuse what Windows does not accept on every system, so that files can be shared.
        boolean reserved = title.toUpperCase(Locale.ROOT).matches("(CON|PRN|AUX|NUL|COM\\d|LPT\\d)(\\..*)?");
        boolean forbidden = title.chars().anyMatch(c -> c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0);
        return reserved || forbidden || title.startsWith(".") ? Problem.NAME_INVALID : null;
    }

    /** Moves the file out of the library. Returns null on success. */
    public Problem remove(SchematicInfo info) {
        try {
            if (Files.exists(info.path())) {
                Files.createDirectories(removedFolder);
                Files.move(info.path(), freeName(removedFolder, info.path().getFileName().toString()));
            }
        } catch (IOException | SecurityException e) {
            return Problem.FAILED;
        }
        recent.remove(info.key());
        replace(info, null);
        refresh();
        return null;
    }

    private void replace(SchematicInfo old, SchematicInfo replacement) {
        List<SchematicInfo> changed = new ArrayList<>(entries);
        int index = changed.indexOf(old);
        if (index >= 0) changed.remove(index);
        if (replacement != null) changed.add(Math.max(index, 0), replacement);
        entries = List.copyOf(changed);
    }

    /** Checks a name for a new litematic in a folder of the library. Returns null when it can be used. */
    public Problem checkNewName(String title, String directory) {
        Problem problem = checkName(title.strip());
        if (problem != null) return problem;
        try {
            return Files.exists(path(directory).resolve(title.strip() + SchematicFormat.LITEMATIC.extension)) ? Problem.EXISTS : null;
        } catch (InvalidPathException e) {
            return Problem.NAME_INVALID;
        }
    }

    public record OpenResult(SchematicDocument document, boolean tooBig, VersionGap gap) {}

    /** Reads the whole schematic in the background. The document is null when that is not possible. */
    public void open(SchematicInfo info, Consumer<OpenResult> done) {
        background.execute(() -> {
            OpenResult result;
            try {
                NbtCompound root = SchematicReader.readNbt(info.path());
                SchematicDocument document = SchematicReader.readDocument(root, info.format());
                result = new OpenResult(document, false, VersionGap.of(root, info.format(), document));
            } catch (SchematicReader.TooBigException | OutOfMemoryError e) {
                result = new OpenResult(null, true, VersionGap.NONE);
            } catch (Exception | StackOverflowError e) {
                result = new OpenResult(null, false, VersionGap.NONE);
            }
            OpenResult finished = result;
            mainThread.execute(() -> done.accept(finished));
        });
    }

    /**
     * Saves a document as a litematic. An existing file of that name is only replaced when it belongs to
     * {@code replaced}, and its old version is kept in the folder for removed schematics.
     *
     * @param place    the folder of the library for a new schematic, empty for the schematics folder
     * @param replaced the schematic that is being saved, or null for a new one
     */
    public void save(SchematicDocument document, String newTitle, String place, SchematicInfo replaced,
                     BiConsumer<SchematicInfo, Problem> done) {
        String title = newTitle.strip();
        Problem problem = checkName(title);
        if (problem != null) {
            done.accept(null, problem);
            return;
        }
        Path base = folder.get();
        Path directory = replaced == null ? base.resolve(place) : replaced.path().getParent();
        background.execute(() -> {
            SchematicInfo saved = null;
            Problem failure = null;
            try {
                Path target = directory.resolve(title + SchematicFormat.LITEMATIC.extension);
                boolean same = replaced != null && replaced.path().equals(target);
                if (Files.exists(target) && !same) {
                    failure = Problem.EXISTS;
                } else {
                    if (same && Files.exists(target)) {
                        Files.createDirectories(removedFolder);
                        Files.copy(target, freeName(removedFolder, target.getFileName().toString()));
                    }
                    // The folder may have been removed since the schematic was opened.
                    Files.createDirectories(directory);
                    SchematicWriter.write(document, title, target);
                    saved = SchematicReader.readInfo(base, target);
                }
            } catch (InvalidPathException e) {
                failure = Problem.NAME_INVALID;
            } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
                failure = Problem.FAILED;
            }
            SchematicInfo result = saved;
            Problem reported = failure;
            mainThread.execute(() -> {
                if (result != null) {
                    List<SchematicInfo> changed = new ArrayList<>(entries);
                    changed.removeIf(info -> info.path().equals(result.path()));
                    changed.add(result);
                    entries = List.copyOf(changed);
                    refresh();
                }
                done.accept(result, reported);
            });
        });
    }

    /** Copies readable schematics into the library and unpacks zip files. The originals stay where they are. */
    public void importFiles(List<Path> files, Consumer<ImportResult> done) { importFiles(files, "", done); }

    /** @param directory the folder of the library that gets the files */
    public void importFiles(List<Path> files, String directory, Consumer<ImportResult> done) {
        Path base = folder.get(), place = base.resolve(directory);
        List<Path> sources = List.copyOf(files);
        background.execute(() -> {
            List<SchematicInfo> imported = new ArrayList<>();
            List<String> rejected = new ArrayList<>(), empty = new ArrayList<>();
            for (Path source : sources) {
                String name = String.valueOf(source.getFileName());
                try {
                    if (SchematicArchive.isArchive(source) && Files.isRegularFile(source)) {
                        if (!importArchive(base, place, source, imported, rejected)) empty.add(name);
                        continue;
                    }
                    if (!Files.isRegularFile(source) || SchematicReader.readInfo(base, source).damaged()) {
                        rejected.add(name);
                        continue;
                    }
                    Path target = source;
                    if (!source.toAbsolutePath().normalize().startsWith(base.toAbsolutePath().normalize())) {
                        target = freeName(place, name);
                        Files.copy(source, target);
                    }
                    imported.add(SchematicReader.readInfo(base, target));
                } catch (IOException | RuntimeException e) {
                    rejected.add(name);
                }
            }
            mainThread.execute(() -> {
                refresh();
                done.accept(new ImportResult(imported, rejected, empty));
            });
        });
    }

    /** Several schematics of one zip get a folder of their own. Returns false when there is none in it. */
    private static boolean importArchive(Path base, Path directory, Path archive, List<SchematicInfo> imported,
                                         List<String> rejected) throws IOException {
        Path temporary = Files.createTempDirectory("opmatica");
        try {
            List<SchematicArchive.Unpacked> found = SchematicArchive.unpack(archive, temporary);
            List<SchematicArchive.Unpacked> readable = new ArrayList<>();
            for (SchematicArchive.Unpacked file : found) {
                if (SchematicReader.readInfo(temporary, file.file()).damaged()) rejected.add(file.name());
                else readable.add(file);
            }
            Path target = directory;
            if (readable.size() > 1) {
                String title = SchematicArchive.title(archive);
                target = freeName(directory, checkName(title) == null ? title : "Zip");
                Files.createDirectories(target);
            }
            for (SchematicArchive.Unpacked file : readable) {
                Path place = freeName(target, file.name());
                Files.move(file.file(), place);
                imported.add(SchematicReader.readInfo(base, place));
            }
            return !found.isEmpty();
        } finally {
            try (DirectoryStream<Path> rest = Files.newDirectoryStream(temporary)) {
                for (Path file : rest) Files.deleteIfExists(file);
            }
            Files.deleteIfExists(temporary);
        }
    }

    /** Appends a number when the name is already taken. */
    private static Path freeName(Path directory, String name) {
        Path target = directory.resolve(name);
        int dot = name.lastIndexOf('.');
        String title = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int number = 2; Files.exists(target); number++) {
            target = directory.resolve(title + " (" + number + ")" + extension);
        }
        return target;
    }

    // ---- Previews --------------------------------------------------------------------------------------------

    /** The picture of a schematic. Null while it is being drawn, empty when there is none. */
    public Optional<PixelImage> preview(SchematicInfo info) {
        if (info.damaged() || info.format() == SchematicFormat.LEGACY || info.fileSize() > MAX_PREVIEW_FILE) {
            return Optional.empty();
        }
        Optional<PixelImage> known = previews.get(PreviewKey.of(info));
        if (known == null && !waitingPreviews.contains(info)) {
            waitingPreviews.addFirst(info);
            // Whatever was scrolled past long ago is asked for again when it comes back into view.
            if (waitingPreviews.size() > MAX_WAITING_PREVIEWS) waitingPreviews.removeLast();
            drawNextPreview();
        }
        return known;
    }

    private void drawNextPreview() {
        if (previewRunning || waitingPreviews.isEmpty()) return;
        previewRunning = true;
        List<SchematicInfo> next = waitingPreviews.stream().limit(PREVIEWS_AT_ONCE).toList();
        background.execute(() -> {
            try {
                for (SchematicInfo info : next) {
                    PixelImage stored = stored(info);
                    Optional<PixelImage> result = Optional.ofNullable(stored != null ? stored : draw(info));
                    mainThread.execute(() -> {
                        previews.put(PreviewKey.of(info), result);
                        waitingPreviews.remove(info);
                    });
                    // Drawing takes longer, and by then the player may want to see others first.
                    if (stored == null) break;
                }
            } finally {
                mainThread.execute(() -> {
                    previewRunning = false;
                    drawNextPreview();
                });
            }
        });
    }

    /** The picture from an earlier start. Null when it has to be drawn. */
    private PixelImage stored(SchematicInfo info) {
        try {
            return cache.picture(info);
        } catch (RuntimeException damaged) {
            return null;
        }
    }

    /** Returns null when there is no picture. */
    private PixelImage draw(SchematicInfo info) {
        try {
            NbtCompound root = SchematicReader.readNbt(info.path());
            PixelImage image = SchematicReader.readStoredPreview(root);
            if (image == null) image = PreviewRenderer.render(SchematicReader.readModel(root, info.format()), info.isMapart());
            cache.keepPicture(info, image);
            return image;
        } catch (Exception | StackOverflowError | OutOfMemoryError ignored) {
            // The library shows a symbol instead.
            return null;
        }
    }
}
