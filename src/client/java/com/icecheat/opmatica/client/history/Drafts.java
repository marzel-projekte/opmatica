package com.icecheat.opmatica.client.history;

import com.google.gson.Gson;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.math.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Keeps the unsaved changes of the opened schematic on the disk, so that the player can go on after the game has ended, no
 * matter how. A draft goes away as soon as its schematic is saved or the player gives up the changes. Main thread only.
 */
public final class Drafts {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static final int BLOCKS_PER_TICK = 1 << 20;
    private static final long MINUTE_NANOS = 60_000_000_000L;
    private static final String NOTE = ".json", TEMPORARY = ".tmp";

    /**
     * What is known about a draft without opening it.
     *
     * @param file  the schematic to which the changes belong
     * @param place where the player was in the Player Mode, or null for the editor
     */
    private record Note(String title, String file, long time, int[] place, int width, int height, int length) {}

    /** Changes that were not saved before the game ended. */
    public record Draft(Path litematic, String title, String file, long time, BlockPos place, SchematicInfo info) {}

    private static Workspace workspace;
    private static List<Draft> waiting = List.of();
    private static boolean offer;

    /** The schematic that is open, and the state of it that needs no draft any more. */
    private static SchematicEditor editor;
    private static int kept;
    private static long keptAt;
    /** The file for the opened schematic, or null as long as it has none. */
    private static Path current;
    /** Where the player was in the Player Mode when the last change was kept, or null. */
    private static BlockPos place;
    private static BlockGrid source;
    private static CompletableFuture<BlockGrid> empty;
    private static BlockGrid.Copying copy;

    /** Everything about the files happens one after the other. */
    private static CompletableFuture<Void> files = CompletableFuture.completedFuture(null);
    private static volatile boolean failed;
    /** A slow computer or a big schematic gets longer breaks. */
    private static volatile long pause = MINUTE_NANOS;

    /** From now on the changes in here are kept. */
    public static void watch(Workspace opened) {
        if (workspace != null) return;
        workspace = opened;
        inBackground(() -> {
            List<Draft> found = list();
            MinecraftClient.getInstance().execute(() -> {
                waiting = found;
                offer = !found.isEmpty();
            });
        });
    }

    // ---- For the interface -----------------------------------------------------------------------------------

    /** What is left from earlier starts of the game, the newest first. */
    public static List<Draft> waiting() { return waiting; }

    /** The newest draft, once after the start of the game. Null otherwise. */
    public static Draft takeOffer() {
        boolean now = offer && !waiting.isEmpty();
        offer = false;
        return now ? waiting.getFirst() : null;
    }

    /**
     * Opens a draft instead of the schematic that is open now.
     *
     * @param done hears whether it has worked
     */
    public static void open(Draft draft, Consumer<Boolean> done) {
        SchematicInfo before = workspace.info();
        inBackground(() -> {
            SchematicDocument read = null;
            try {
                read = SchematicTransfer.read(draft.litematic()).document();
            } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
                LOGGER.warn("The draft {} could not be read", draft.litematic(), e);
            }
            SchematicDocument document = read;
            MinecraftClient.getInstance().execute(() -> {
                // The player may have opened something else in the meantime.
                boolean possible = document != null && waiting.contains(draft) && workspace.info() == before && !CreativeMode.isActive();
                if (possible) {
                    workspace.openShared(document, draft.title(), draft.file());
                    follow();
                    current = draft.litematic();
                    place = draft.place();
                    forget(draft);
                }
                done.accept(possible);
            });
        });
    }

    public static void delete(Draft draft) {
        forget(draft);
        inBackground(() -> delete(draft.litematic()));
    }

    private static void forget(Draft draft) { waiting = waiting.stream().filter(other -> other != draft).toList(); }

    // ---- While something is open -----------------------------------------------------------------------------

    /** Another schematic is open, or none. Before that the player has saved the last one or given up the changes. */
    private static void follow() {
        stopCopy();
        dropCurrent();
        editor = workspace.isReady() ? workspace.editor() : null;
        if (editor != null) kept = editor.revision();
        keptAt = System.nanoTime();
        failed = false;
        place = null;
    }

    private static void dropCurrent() {
        if (current == null) return;
        Path old = current;
        current = null;
        inBackground(() -> delete(old));
    }

    /** Call it at the end of every client tick. */
    public static void tick(MinecraftClient client) {
        if (workspace == null) return;
        if (editor != (workspace.isReady() ? workspace.editor() : null)) follow();
        if (editor == null || workspace.isSaving()) return;
        if (!editor.isChanged() || isGuest()) {
            stopCopy();
            if (!editor.isChanged()) dropCurrent();
            kept = editor.revision();
            return;
        }
        if (source != null) goOnCopying();
        else if ((failed || editor.revision() != kept) && System.nanoTime() - keptAt >= pause && !editor.grid().isCopying()) beginCopy();
    }

    /** Guests keep nothing of what others build. */
    private static boolean isGuest() { return Room.current() != null && !Room.current().role().mayBuild(); }

    private static void beginCopy() {
        source = editor.grid();
        int width = source.width, height = source.height, length = source.length;
        empty = CompletableFuture.supplyAsync(() -> new BlockGrid(width, height, length), OPMaticaClient.getExecutor());
    }

    private static void goOnCopying() {
        if (source != editor.grid() || copy != null && copy.isStopped()) {
            // It has got another size, or the history needs a copy at the same moment.
            stopCopy();
            return;
        }
        if (!empty.isDone()) return;
        if (empty.isCompletedExceptionally()) {
            // Not enough memory. The next attempt comes after the usual time.
            keptAt = System.nanoTime();
            stopCopy();
            return;
        }
        if (copy == null) {
            if (source.isCopying()) return;
            copy = source.copyInto(empty.join());
        }
        BlockGrid grid = copy.proceed(BLOCKS_PER_TICK);
        if (grid == null) return;
        stopCopy();
        SchematicDocument now = editor.document();
        SchematicDocument state = new SchematicDocument(grid, now.offset(), new HashMap<>(now.blockEntities()), List.copyOf(now.entities()),
                now.author(), now.description());
        Note note = startWriting(true);
        Path file = current;
        inBackground(() -> keep(file, note, state));
    }

    private static void stopCopy() {
        if (copy != null) copy.stop();
        copy = null;
        source = null;
        empty = null;
    }

    /** @param isNew whether the schematic has changed since the last time */
    private static Note startWriting(boolean isNew) {
        kept = editor.revision();
        keptAt = System.nanoTime();
        failed = false;
        long time = System.currentTimeMillis();
        if (current == null) current = folder().resolve(time + SchematicFormat.LITEMATIC.extension);
        SchematicInfo info = workspace.info();
        // Whoever has not come back in yet still wants to go there next time.
        if (isNew || CreativeMode.isActive()) place = CreativeMode.place();
        BlockGrid grid = editor.grid();
        return new Note(info.title(), info.path().toString(), time, place == null ? null : new int[]{place.getX(), place.getY(), place.getZ()},
                grid.width, grid.height, grid.length);
    }

    /** The game ends. It waits until everything is on the disk. */
    public static void stop(MinecraftClient client) {
        if (workspace == null) return;
        try {
            CreativeMode.flush();
        } catch (RuntimeException | StackOverflowError e) {
            LOGGER.warn("The last changes in the schematic may be missing in the draft", e);
        }
        tick(client);
        stopCopy();
        files.join();
        if (editor == null || !editor.isChanged() || isGuest()) return;
        boolean isNew = failed || editor.revision() != kept;
        // Nothing has changed since the player has opened it, so there is nothing to lose.
        if (!isNew && current == null) return;
        Note note = startWriting(isNew);
        // Nobody changes it any more, so it needs no copy.
        keep(current, note, isNew ? editor.document() : null);
    }

    // ---- On the disk -----------------------------------------------------------------------------------------

    private static Path folder() { return FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("drafts"); }

    private static void inBackground(Runnable action) {
        files = files.thenRunAsync(action, OPMaticaClient.getExecutor()).exceptionally(problem -> {
            LOGGER.warn("The drafts could not be used", problem);
            return null;
        });
    }

    /** @param state null when only the rest has changed */
    private static void keep(Path file, Note note, SchematicDocument state) {
        long begin = System.nanoTime();
        try {
            Files.createDirectories(file.getParent());
            // Without its schematic a note does not count.
            replace(noteOf(file), temporary -> Files.writeString(temporary, new Gson().toJson(note)));
            if (state != null) replace(file, temporary -> NbtIo.writeCompressed(SchematicTransfer.toNbt(state, note.title()), temporary));
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            failed = true;
            LOGGER.warn("The unsaved changes of the schematic could not be kept", e);
        }
        pause = Math.max(MINUTE_NANOS, 20 * (System.nanoTime() - begin));
    }

    private interface Writing {
        void to(Path file) throws IOException;
    }

    /** The old file stays until the new one is complete. */
    private static void replace(Path file, Writing writing) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + TEMPORARY);
        try {
            writing.to(temporary);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Path noteOf(Path litematic) { return litematic.resolveSibling(litematic.getFileName() + NOTE); }

    private static void delete(Path litematic) {
        try {
            Files.deleteIfExists(litematic);
            Files.deleteIfExists(noteOf(litematic));
        } catch (IOException e) {
            LOGGER.warn("The draft {} could not be deleted", litematic, e);
        }
    }

    private static List<Draft> list() {
        List<Draft> found = new ArrayList<>();
        if (!Files.isDirectory(folder())) return found;
        try (Stream<Path> all = Files.list(folder())) {
            for (Path file : all.filter(path -> path.getFileName().toString().endsWith(SchematicFormat.LITEMATIC.extension)).toList()) {
                Draft draft = read(file);
                if (draft != null) found.add(draft);
            }
        } catch (IOException e) {
            LOGGER.warn("The drafts could not be listed", e);
        }
        found.sort(Comparator.comparingLong(Draft::time).reversed());
        return List.copyOf(found);
    }

    private static Draft read(Path file) {
        try {
            Note note = new Gson().fromJson(Files.readString(noteOf(file)), Note.class);
            if (note == null || note.title() == null) return null;
            int[] at = note.place();
            return new Draft(file, note.title(), note.file(), note.time(), at == null || at.length != 3 ? null : new BlockPos(at[0], at[1], at[2]),
                    new SchematicInfo(file, note.title(), "", SchematicFormat.LITEMATIC, note.time(), Files.size(file), note.width(), note.height(), note.length(), -1, "", false));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("The draft {} could not be read", file, e);
            return null;
        }
    }

    private Drafts() {}
}
