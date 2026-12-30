package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Look;
import com.icecheat.opmatica.client.view3d.Scene;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Changes the opened schematic. The file stays as it is until the player saves. */
public final class EditorPage extends WorkspacePage {
    private enum Tool { SELECT, PLACE, REMOVE }
    private enum Tab { BLOCKS, TOOLS, LAYERS, POSITION }

    private static final int MAX_SEARCH_RESULTS = 80;

    private final ScenePane pane = new ScenePane("editor", true);
    private final EditorDrag drag = new EditorDrag(pane);
    private final Consumer<SchematicInfo> openPlacement;
    private final SchematicSaver saver;
    private final EditorToolsPanel tools;
    private Tool tool = Tool.SELECT;
    private Tab tab = Tab.BLOCKS;
    private BlockState block = Blocks.STONE.getDefaultState();
    private final TextField blockSearch = new TextField(50);
    private String searched = "";
    private List<Workspace.Material> searchResult = List.of();

    private BlockGrid selectedIn;
    private Scene.Area selection;
    /** First corner while the second one has not been chosen yet. */
    private BlockPos corner;
    /** The kind of block that "replace" looks for. */
    private BlockState picked;


    public EditorPage(HubHost host, Overlay overlay, LibraryPage library, Consumer<SchematicInfo> openPlacement) {
        super(host, overlay, library);
        this.openPlacement = openPlacement;
        saver = new SchematicSaver(host, overlay);
        tools = new EditorToolsPanel(overlay, EditorPage.this::find);
    }

    @Override public String id() { return "editor"; }
    @Override public Icon icon() { return Icon.PENCIL; }

    /** Returns false when there is nothing to undo or redo. */
    public boolean undo(boolean redo) {
        Workspace workspace = host.workspace();
        if (!workspace.isReady() || redo && !workspace.editor().canRedo() || !redo && !workspace.editor().canUndo()) return false;
        if (redo) workspace.editor().redo();
        else workspace.editor().undo();
        return true;
    }

    @Override
    float renderSchematic(Ui ui, Rect area, Workspace workspace) {
        if (selectedIn != workspace.grid()) {
            selectedIn = workspace.grid();
            selection = null;
            corner = null;
            picked = null;
            drag.cancel();
        }
        renderToolbar(ui, area, workspace);
        Split split = split(new Rect(area.x(), area.y() + 46, area.w(), area.h() - 46));
        Scene.Hit hit = pane.render(ui, split.pane(), workspace, drag.marked() == null ? selection : drag.marked());
        boolean pulling = drag.isPulling();
        if (tool == Tool.SELECT && selection != null && drag.marked() == null) {
            selection = drag.handles(ui, workspace.grid(), selection);
            // A click on a handle does not select the block behind it.
            pulling |= drag.isPulling();
            if (pulling) corner = null;
        }
        if (!pulling) {
            if (drag.mark(workspace.grid(), tool == Tool.PLACE)) finishDrag(workspace);
            else if (hit != null) use(workspace, hit);
        }

        Rect panel = split.panel();
        tab = Tab.values()[ui.segmented("editor/tab", new Rect(panel.x(), panel.y(), panel.w(), 30), labels("editor.tab.", Tab.values()), tab.ordinal())];
        Rect content = new Rect(panel.x(), panel.y() + 42, panel.w(), panel.h() - 42);
        switch (tab) {
            case BLOCKS -> renderBlocks(ui, content, workspace);
            case TOOLS -> tools.render(ui, content, workspace, selection);
            case LAYERS -> renderLayers(ui, content, workspace);
            case POSITION -> renderPosition(ui, content, workspace);
        }
        return 46 + split.height();
    }

    static String[] labels(String prefix, Enum<?>[] values) {
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = Ui.t(prefix + values[i].name().toLowerCase(Locale.ROOT));
        return labels;
    }

    private void renderToolbar(Ui ui, Rect area, Workspace workspace) {
        SchematicEditor editor = workspace.editor();
        if (ui.iconButton("editor/undo", new Rect(area.x(), area.y() + 1, 32, 32), Icon.UNDO, editor.canUndo())) editor.undo();
        if (ui.iconButton("editor/redo", new Rect(area.x() + 38, area.y() + 1, 32, 32), Icon.REDO, editor.canRedo())) editor.redo();

        String save = Ui.t(workspace.isSaving() ? "editor.saving" : "editor.save"), copy = Ui.t("editor.save_copy");
        float saveWidth = ui.buttonWidth(save), copyWidth = ui.buttonWidth(copy);
        if (ui.button("editor/save", new Rect(area.right() - saveWidth, area.y(), saveWidth, 34), save,
                editor.isChanged() ? Ui.ButtonStyle.ACCENT : Ui.ButtonStyle.NEUTRAL)) saver.save();
        if (ui.button("editor/copy", new Rect(area.right() - saveWidth - 8 - copyWidth, area.y(), copyWidth, 34), copy,
                Ui.ButtonStyle.NEUTRAL)) saver.saveCopy();

        float left = area.x() + 84, right = area.right() - saveWidth - copyWidth - 22;
        tool = Tool.values()[ui.segmented("editor/tool", new Rect(left, area.y() + 1, Math.min(330, right - left), 32),
                labels("editor.tool.", Tool.values()), tool.ordinal())];
    }

    // ---- Tools -----------------------------------------------------------------------------------------------

    private void finishDrag(Workspace workspace) {
        Scene.Area area = drag.marked();
        Scene.Hit start = drag.start();
        drag.cancel();
        switch (tool) {
            case SELECT -> {
                selection = area;
                corner = null;
                picked = workspace.grid().get(start.x(), start.y(), start.z());
                if (tab == Tab.TOOLS) tools.pick(picked);
            }
            case PLACE -> changed(workspace.editor().fillEmpty(area, block));
            case REMOVE -> changed(workspace.editor().fill(area, null));
        }
    }

    private void use(Workspace workspace, Scene.Hit hit) {
        BlockGrid grid = workspace.grid();
        BlockPos position = new BlockPos(hit.x(), hit.y(), hit.z());
        switch (tool) {
            case SELECT -> {
                if (corner == null) {
                    corner = position;
                    picked = grid.get(hit.x(), hit.y(), hit.z());
                    if (tab == Tab.TOOLS) tools.pick(picked);
                    selection = Scene.Area.of(hit.x(), hit.y(), hit.z(), hit.x(), hit.y(), hit.z());
                } else {
                    selection = Scene.Area.of(corner.getX(), corner.getY(), corner.getZ(), hit.x(), hit.y(), hit.z());
                    corner = null;
                }
            }
            case PLACE -> {
                BlockPos target = switch (hit.face()) {
                    case Look.DOWN -> position.down();
                    case Look.UP -> position.up();
                    case Look.NORTH -> position.north();
                    case Look.SOUTH -> position.south();
                    case Look.WEST -> position.west();
                    default -> position.east();
                };
                if (!grid.contains(target.getX(), target.getY(), target.getZ())) {
                    overlay.notice(Ui.t("editor.outside"), false);
                } else {
                    workspace.editor().set(target.getX(), target.getY(), target.getZ(), block);
                }
            }
            case REMOVE -> workspace.editor().set(hit.x(), hit.y(), hit.z(), null);
        }
    }

    private void changed(int count) {
        overlay.notice(count == 1 ? Ui.t("editor.changed_one") : Ui.t("editor.changed", SchematicTile.number(count)), true);
    }

    static Scene.Area whole(BlockGrid grid) {
        return new Scene.Area(0, 0, 0, grid.width - 1, grid.height - 1, grid.length - 1);
    }

    // ---- Panels ----------------------------------------------------------------------------------------------

    private void renderBlocks(Ui ui, Rect area, Workspace workspace) {
        float x = area.x(), y = area.y(), width = area.w(), half = (width - 8) / 2;
        SchematicEditor editor = workspace.editor();

        Rect current = new Rect(x, y, width, 46);
        ui.card(current);
        ui.image(workspace.look(block).icon, new Rect(x + 11, y + 11, 24, 24));
        ui.text(Ui.t("editor.block"), TextStyle.CAPTION, x + 46, y + 14, Theme.TEXT_SECONDARY);
        boolean turns = block.rotate(BlockRotation.CLOCKWISE_90) != block, flips = flipped(block) != block;
        float right = current.right() - 8;
        if (flips) {
            right -= 28;
            if (ui.iconButton("editor/flip", new Rect(right, y + 9, 28, 28), Icon.MIRROR_Z, true)) block = flipped(block);
            right -= 6;
        }
        if (turns) {
            right -= 28;
            if (ui.iconButton("editor/turn", new Rect(right, y + 9, 28, 28), Icon.ROTATE, true)) block = block.rotate(BlockRotation.CLOCKWISE_90);
            right -= 6;
        }
        ui.textFit(block.getBlock().getName().getString() + orientation(block), TextStyle.LABEL, x + 46, y + 31, right - x - 48, Theme.TEXT);
        y += 54;

        ui.textField("editor/search", new Rect(x, y, width, 32), blockSearch, Icon.SEARCH, Ui.t("editor.search"));
        y += 40;
        float actions = area.bottom() - (selection == null ? 40 : 90);
        List<Workspace.Material> shown = blockSearch.text().isBlank() ? workspace.materials() : find(blockSearch.text());
        Workspace.Material chosen = blockList(ui, "editor/blocks", new Rect(x, y, width, actions - 10 - y), workspace, shown, block);
        if (chosen != null) block = chosen.state();

        if (selection == null) {
            ui.paragraph(Ui.t("editor.hint." + tool.name().toLowerCase(Locale.ROOT)), TextStyle.CAPTION, x + 2, actions + 8, width - 4, Theme.TEXT_SECONDARY);
            return;
        }
        boolean single = selection.volume() == 1;
        ui.textFit(corner == null ? Ui.t("editor.selected", selection.width(), selection.height(), selection.length())
                : Ui.t("editor.second_corner"), TextStyle.CAPTION, x + 2, actions + 5, width - 62, Theme.TEXT_SECONDARY);
        Rect clear = new Rect(x + width - 22, actions - 6, 22, 22);
        if (ui.iconButton("editor/unselect", clear, Icon.CLOSE, true)) {
            selection = null;
            corner = null;
            return;
        }
        y = actions + 22;
        if (ui.actionButton("editor/fill", new Rect(x, y, half, 30), null, Ui.t("editor.fill"), true)) changed(editor.fill(selection, block));
        if (ui.actionButton("editor/clear", new Rect(x + half + 8, y, half, 30), null, Ui.t("editor.clear"), true)) changed(editor.fill(selection, null));
        y += 36;
        String replace = Ui.t(single ? "editor.replace_all" : "editor.replace");
        if (ui.actionButton("editor/replace", new Rect(x, y, half, 30), null, replace, picked != null && !picked.isOf(block.getBlock()))) {
            changed(editor.replace(single ? whole(workspace.grid()) : selection, picked, block));
        }
        if (ui.actionButton("editor/crop", new Rect(x + half + 8, y, half, 30), null, Ui.t("editor.crop"), !single)) editor.crop(selection);
    }

    private List<Workspace.Material> find(String text) {
        String query = text.strip().toLowerCase(Locale.ROOT);
        if (query.equals(searched)) return searchResult;
        searched = query;
        searchResult = Registries.BLOCK.stream().filter(candidate -> !candidate.getDefaultState().isAir()
                        && (candidate.getName().getString().toLowerCase(Locale.ROOT).contains(query)
                        || Registries.BLOCK.getId(candidate).getPath().contains(query)))
                .limit(MAX_SEARCH_RESULTS).map(candidate -> new Workspace.Material(candidate, candidate.getDefaultState(), -1)).toList();
        return searchResult;
    }

    /** Turns stairs, trapdoors and slabs upside down. Other blocks stay the same. */
    private static BlockState flipped(BlockState state) {
        if (state.contains(Properties.BLOCK_HALF)) {
            return state.with(Properties.BLOCK_HALF, state.get(Properties.BLOCK_HALF) == BlockHalf.TOP ? BlockHalf.BOTTOM : BlockHalf.TOP);
        }
        if (state.contains(Properties.SLAB_TYPE)) {
            SlabType next = switch (state.get(Properties.SLAB_TYPE)) {
                case BOTTOM -> SlabType.TOP;
                case TOP -> SlabType.DOUBLE;
                case DOUBLE -> SlabType.BOTTOM;
            };
            return state.with(Properties.SLAB_TYPE, next);
        }
        return state;
    }

    private static String orientation(BlockState state) {
        String text = "";
        if (state.contains(Properties.HORIZONTAL_FACING)) text += " · " + Ui.t("direction." + state.get(Properties.HORIZONTAL_FACING).asString());
        else if (state.contains(Properties.FACING)) text += " · " + Ui.t("direction." + state.get(Properties.FACING).asString());
        else if (state.contains(Properties.AXIS)) text += " · " + state.get(Properties.AXIS).asString().toUpperCase(Locale.ROOT);
        if (state.contains(Properties.BLOCK_HALF)) text += " · " + Ui.t("half." + state.get(Properties.BLOCK_HALF).asString());
        else if (state.contains(Properties.SLAB_TYPE)) text += " · " + Ui.t("half." + state.get(Properties.SLAB_TYPE).asString());
        return text;
    }

    private void renderLayers(Ui ui, Rect area, Workspace workspace) {
        float x = area.x(), y = area.y(), width = area.w();
        SchematicEditor editor = workspace.editor();
        y += layerControls(ui, id(), x, y, width, workspace) + 14;
        if (workspace.layers() == Workspace.Layers.ALL) {
            ui.paragraph(Ui.t("editor.layer_hint"), TextStyle.BODY, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY);
            return;
        }
        int layer = workspace.layer();
        BlockGrid grid = workspace.grid();
        if (ui.actionButton("editor/layer/select", new Rect(x, y, width, 34), null, Ui.t("editor.layer_select"), true)) {
            selection = new Scene.Area(0, layer, 0, grid.width - 1, layer, grid.length - 1);
            corner = null;
            picked = null;
            tab = Tab.BLOCKS;
        }
        y += 42;
        if (ui.actionButton("editor/layer/insert", new Rect(x, y, width, 34), null, Ui.t("editor.layer_insert"), true)) insertLayer(workspace, layer, false);
        y += 42;
        if (ui.actionButton("editor/layer/copy", new Rect(x, y, width, 34), null, Ui.t("editor.layer_copy"), true)) insertLayer(workspace, layer, true);
        y += 42;
        if (ui.actionButton("editor/layer/remove", new Rect(x, y, width, 34), null, Ui.t("editor.layer_remove"), grid.height > 1)) {
            editor.removeLayer(layer);
        }
    }

    private void insertLayer(Workspace workspace, int layer, boolean copy) {
        if (workspace.editor().insertLayer(layer, copy)) workspace.setLayer(layer + 1);
        else overlay.notice(Ui.t("workspace.too_big"), false);
    }

    private void renderPosition(Ui ui, Rect area, Workspace workspace) {
        float x = area.x(), y = area.y(), width = area.w(), half = (width - 8) / 2;
        SchematicEditor editor = workspace.editor();
        ui.text(Ui.t("editor.schematic"), TextStyle.LABEL, x + 2, y + 8, Theme.TEXT);
        y += 24;
        if (ui.actionButton("editor/rotate", new Rect(x, y, width, 34), Icon.ROTATE, Ui.t("editor.rotate"), true)) editor.rotateClockwise();
        y += 42;
        if (ui.actionButton("editor/mirror_x", new Rect(x, y, half, 34), Icon.MIRROR_X, Ui.t("editor.mirror_x"), true)) editor.mirror(true);
        if (ui.actionButton("editor/mirror_z", new Rect(x + half + 8, y, half, 34), Icon.MIRROR_Z, Ui.t("editor.mirror_z"), true)) editor.mirror(false);
        y += 56;

        ui.text(Ui.t("editor.placement"), TextStyle.LABEL, x + 2, y, Theme.TEXT);
        y += 18;
        SchematicInfo info = workspace.info();
        boolean placed = host.isPlaced(info);
        y += ui.paragraph(Ui.t(placed ? "editor.placed" : "editor.not_placed"), TextStyle.BODY, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY) + 8;
        Rect button = new Rect(x, y, width, 34);
        if (placed) {
            if (ui.actionButton("editor/placement", button, Icon.PIN, Ui.t("placed.manage"), true)) openPlacement.accept(info);
        } else if (ui.actionButton("editor/load", button, Icon.PIN, Ui.t("library.load"), true)) library.load(info);
    }
}
