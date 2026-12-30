package com.icecheat.opmatica.client.ui;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.VersionGap;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** The one opened schematic that viewer, editor and Player Mode share. Main thread only. */
public final class Workspace {
    public enum State { EMPTY, LOADING, READY, FAILED, TOO_BIG }
    public enum Layers { ALL, UP_TO, SINGLE }

    /** All blocks of one kind. {@code state} is its most frequent orientation. */
    public record Material(Block block, BlockState state, long count) {}

    private final Supplier<SchematicLibrary> library;
    private Function<BlockState, Look> lookSource;
    private State state = State.EMPTY;
    private SchematicInfo info;
    private SchematicEditor editor;
    private int request;
    private boolean saving;
    private boolean moveOffer;
    /** What this game does not have of the opened schematic, until the player has been told. */
    private VersionGap gap;

    private final LookTable looks = new LookTable();

    private Layers layers = Layers.ALL;
    private int layer;

    private List<Material> materials = List.of();
    private BlockGrid materialsGrid;
    private int materialsVersion;

    public Workspace(Supplier<SchematicLibrary> library) { this.library = library; }

    /** Forgets all block models, because another resource pack may be active. */
    public void setLookSource(Function<BlockState, Look> source) {
        lookSource = source;
        looks.clear();
    }

    public State state() { return state; }
    public boolean isReady() { return state == State.READY; }
    public SchematicInfo info() { return info; }
    public SchematicEditor editor() { return editor; }
    public BlockGrid grid() { return editor.grid(); }
    public boolean isChanged() { return isReady() && editor.isChanged(); }
    public boolean isSaving() { return saving; }

    /** Opens a schematic of which the content is already there. Unsaved changes of another one are lost. */
    public void open(SchematicInfo saved, SchematicDocument document) {
        close();
        info = saved;
        editor = new SchematicEditor(document);
        layers = Layers.ALL;
        layer = grid().height - 1;
        state = State.READY;
    }

    /** Opens a schematic unless it is open already. Unsaved changes of another one are lost. */
    public void open(SchematicInfo wanted) {
        if (info != null && info.path().equals(wanted.path()) && (state == State.READY || state == State.LOADING)) return;
        close();
        info = wanted;
        state = State.LOADING;
        CreativeMode.prepare();
        int current = request;
        library.get().open(wanted, result -> {
            if (current != request) return;
            if (result.document() == null) {
                state = result.tooBig() ? State.TOO_BIG : State.FAILED;
                return;
            }
            editor = new SchematicEditor(result.document());
            layers = Layers.ALL;
            layer = grid().height - 1;
            state = State.READY;
            gap = result.gap();
        });
    }

    /**
     * Opens a schematic that has come from a room. Unsaved changes of another one are lost.
     *
     * @param file the own file that belongs to it and is replaced when the player saves, or null
     */
    public void openShared(SchematicDocument document, String title, String file) {
        close();
        info = file == null ? null : library.get().entries().stream()
                .filter(entry -> entry.format() == SchematicFormat.LITEMATIC && entry.path().toString().equals(file)).findFirst().orElse(null);
        if (info == null) info = newFile(document, title);
        editor = new SchematicEditor(document);
        editor.markUnsaved();
        layers = Layers.ALL;
        layer = document.grid().height - 1;
        state = State.READY;
    }

    private SchematicInfo newFile(SchematicDocument document, String title) {
        String wanted = library.get().checkNewName(title, "") == SchematicLibrary.Problem.EXISTS || library.get().checkNewName(title, "") == null
                ? title.strip() : "OPMatica";
        String name = wanted;
        for (int i = 2; library.get().checkNewName(name, "") == SchematicLibrary.Problem.EXISTS; i++) name = wanted + " " + i;
        BlockGrid grid = document.grid();
        return new SchematicInfo(library.get().folder().resolve(name + SchematicFormat.LITEMATIC.extension), name, "", SchematicFormat.LITEMATIC,
                0, 0, grid.width, grid.height, grid.length, -1, document.author(), false);
    }

    public void close() {
        request++;
        state = State.EMPTY;
        info = null;
        editor = null;
        moveOffer = false;
        gap = null;
        looks.clear();
        materials = List.of();
        materialsGrid = null;
    }

    /** The file of the opened schematic got another name. */
    public void renamed(SchematicInfo old, SchematicInfo changed) {
        if (info != null && info.path().equals(old.path())) info = changed;
    }

    /** Saves over the opened file, or in the same folder under a new name when {@code title} is given. */
    public void save(String title, BiConsumer<SchematicInfo, SchematicLibrary.Problem> done) {
        if (saving) return;
        // The player may still be inside of it.
        CreativeMode.flush();
        SchematicDocument now = editor.document();
        SchematicDocument snapshot = new SchematicDocument(now.grid().copy(), now.offset(), new HashMap<>(now.blockEntities()),
                List.copyOf(now.entities()), now.author(), now.description());
        SchematicEditor saved = editor;
        boolean changed = saved.isChanged();
        saving = true;
        saved.markSaved();
        library.get().save(snapshot, title == null ? info.title() : title, info.folder(), title == null ? info : null, (result, problem) -> {
            saving = false;
            if (result == null) saved.markUnsaved();
            else if (saved == editor) {
                info = result;
                moveOffer = changed && SchematicLibrary.isUnsortedPlot(result);
            }
            done.accept(result, problem);
        });
    }

    /** What is missing in the opened schematic, once after it has been opened. Null otherwise. */
    public VersionGap takeGap() {
        VersionGap found = gap;
        gap = null;
        return found;
    }

    /** True once after an edited plot has been saved, so that the player can choose another folder for it. */
    public boolean takeMoveOffer() {
        boolean offer = moveOffer && isReady();
        moveOffer = false;
        return offer;
    }

    // ---- Layers ----------------------------------------------------------------------------------------------

    public Layers layers() { return layers; }
    public void setLayers(Layers layers) { this.layers = layers; }
    public int layer() { return Math.clamp(layer, 0, grid().height - 1); }
    public void setLayer(int layer) { this.layer = layer; }
    public int minLayer() { return layers == Layers.SINGLE ? layer() : 0; }
    public int maxLayer() { return layers == Layers.ALL ? grid().height - 1 : layer(); }

    // ---- Appearance ------------------------------------------------------------------------------------------

    /** Loads a few missing block models per frame and returns all known ones by palette index. */
    public Look[] looks() { return looks.of(grid(), lookSource); }

    public Look look(BlockState block) { return lookSource.apply(block); }

    /** All kinds of blocks, the most frequent first. */
    public List<Material> materials() {
        BlockGrid grid = grid();
        if (materialsGrid == grid && materialsVersion == grid.version()) return materials;
        materialsGrid = grid;
        materialsVersion = grid.version();
        int[] counts = grid.count();
        Map<Block, Material> byBlock = new LinkedHashMap<>();
        Map<Block, Integer> best = new HashMap<>();
        for (int i = 1; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            BlockState block = grid.palette().get(i);
            Material known = byBlock.get(block.getBlock());
            boolean more = counts[i] > best.getOrDefault(block.getBlock(), 0);
            if (more) best.put(block.getBlock(), counts[i]);
            byBlock.put(block.getBlock(), new Material(block.getBlock(), known == null || more ? block : known.state(),
                    counts[i] + (known == null ? 0 : known.count())));
        }
        materials = byBlock.values().stream().sorted(Comparator.comparingLong(Material::count).reversed()).toList();
        return materials;
    }
}
