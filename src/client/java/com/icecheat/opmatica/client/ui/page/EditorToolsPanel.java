package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.editor.EditorTools;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Scene;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.Direction;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** The bigger tools of the editor: a list, and the settings of the opened one. They work on the selection or on everything. */
final class EditorToolsPanel {
    private enum Tool { REPLACE, SHAPE, COVER, SUPPORT, HOLLOW, STACK, SYMMETRY, TRIM }

    private static final float ROW = 46;
    private static final Direction[] DIRECTIONS = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN};

    private final Overlay overlay;
    /** Finds blocks by name. */
    private final Function<String, List<Workspace.Material>> finder;
    private final TextField search = new TextField(50);
    private Tool tool;
    private boolean everything;

    private BlockState from, to = Blocks.QUARTZ_BLOCK.getDefaultState();
    private boolean choosesFrom = true, removes, variants = true;
    private EditorTools.Spread spread = EditorTools.Spread.ALL;
    private int percent = 50;

    private BlockState material = Blocks.STONE.getDefaultState();
    private EditorTools.Shape shape = EditorTools.Shape.WALLS;
    private boolean hollow = true;
    private boolean swaps, topmost = true;
    private int thickness = 1;
    private int direction = 1, times = 1;
    private EditorTools.Half half = EditorTools.Half.WEST;

    private List<Object> counted = List.of();
    private int count;

    EditorToolsPanel(Overlay overlay, Function<String, List<Workspace.Material>> finder) {
        this.overlay = overlay;
        this.finder = finder;
    }

    /** A block was clicked in the picture. */
    void pick(BlockState block) {
        if (tool != Tool.REPLACE || block == null) return;
        from = block;
        choosesFrom = false;
    }

    void render(Ui ui, Rect area, Workspace workspace, Scene.Area selection) {
        if (tool == null) {
            renderList(ui, area);
            return;
        }
        float x = area.x(), y = area.y(), width = area.w();
        String title = name(tool);
        Rect back = new Rect(x - 4, y, ui.textWidth(title, TextStyle.HEADLINE) + 34, 26);
        ui.icon(Icon.CHEVRON_LEFT, back.x() + 12, back.centerY(), 17, ui.accent().light());
        ui.text(title, TextStyle.HEADLINE, back.x() + 25, back.centerY(), Theme.TEXT);
        if (ui.clickable("tools/back", back, 8)) {
            tool = null;
            return;
        }
        y += 34;
        if (selection != null && tool != Tool.TRIM) {
            String[] scopes = {Ui.t("editor.scope.selection"), Ui.t("editor.scope.all")};
            everything = ui.segmented("tools/scope", new Rect(x, y, width, 28), scopes, everything ? 1 : 0) == 1;
            y += 36;
        }
        BlockGrid grid = workspace.grid();
        Scene.Area scope = selection == null || everything || tool == Tool.TRIM ? EditorPage.whole(grid) : selection;
        Rect rest = new Rect(x, y, width, area.bottom() - y);
        EditorTools tools = new EditorTools(workspace.editor());
        switch (tool) {
            case REPLACE -> renderReplace(ui, rest, workspace, tools, scope);
            case SHAPE -> renderShape(ui, rest, workspace, tools, scope);
            case COVER -> renderCover(ui, rest, workspace, tools, scope);
            case SUPPORT -> {
                Rect blocks = below(rest, explain(ui, rest, "editor.tools.support.text"));
                renderMaterial(ui, blocks, workspace);
                if (apply(ui, rest, "editor.tools.apply", true)) report(tools.support(scope, material));
            }
            case HOLLOW -> {
                float used = explain(ui, rest, "editor.tools.hollow.text");
                thickness = slider(ui, "tools/thickness", new Rect(x, y + used, width, 24), "editor.tools.thickness", thickness, 1, 5, "");
                if (apply(ui, rest, "editor.tools.apply", true)) report(tools.hollow(scope, thickness));
            }
            case STACK -> renderStack(ui, rest, tools, scope);
            case SYMMETRY -> renderSymmetry(ui, rest, tools, scope);
            case TRIM -> {
                explain(ui, rest, "editor.tools.trim.text");
                if (apply(ui, rest, "editor.tools.apply", true)) {
                    boolean trimmed = tools.trim();
                    BlockGrid now = workspace.grid();
                    overlay.notice(trimmed ? Ui.t("editor.tools.trimmed", now.width, now.height, now.length) : Ui.t("editor.tools.nothing"), trimmed);
                }
            }
        }
    }

    private static String name(Tool tool) { return Ui.t("editor.tools." + tool.name().toLowerCase(Locale.ROOT)); }

    private void renderList(Ui ui, Rect area) {
        ui.rounded(area, 12, Theme.CARD);
        Rect inner = new Rect(area.x() + 4, area.y() + 4, area.w() - 8, area.h() - 8);
        float scrolled = ui.listArea("tools/list", inner, Tool.values().length * ROW);
        ui.clipList(inner, scrolled);
        for (Tool entry : Tool.values()) {
            Rect row = new Rect(inner.x(), inner.y() + entry.ordinal() * ROW, inner.w() - 8, ROW);
            if (!ui.visible(row)) continue;
            if (ui.hovered(row)) ui.rounded(row, 8, 0x14FFFFFF);
            ui.textFit(name(entry), TextStyle.LABEL, row.x() + 10, row.y() + 15, row.w() - 34, Theme.TEXT);
            ui.textFit(Ui.t("editor.tools." + entry.name().toLowerCase(Locale.ROOT) + ".short"), TextStyle.CAPTION, row.x() + 10, row.y() + 31,
                    row.w() - 34, Theme.TEXT_SECONDARY);
            ui.icon(Icon.CHEVRON_RIGHT, row.right() - 12, row.centerY(), 14, Theme.TEXT_SECONDARY);
            if (ui.clickable("tools/open" + entry.ordinal(), row, 8)) {
                tool = entry;
                search.set("");
            }
        }
        ui.unclipList(scrolled);
    }

    // ---- Tools -----------------------------------------------------------------------------------------------

    private void renderReplace(Ui ui, Rect area, Workspace workspace, EditorTools tools, Scene.Area scope) {
        float x = area.x(), y = area.y(), width = area.w();
        if (slot(ui, "tools/from", new Rect(x, y, width, 34), workspace, "editor.tools.from", from, choosesFrom)) choosesFrom = true;
        y += 38;
        Rect target = new Rect(x, y, width - 40, 34);
        if (slot(ui, "tools/to", target, workspace, "editor.tools.to", removes ? null : to, !choosesFrom)) choosesFrom = false;
        if (removes) ui.textFit(Ui.t("editor.tools.air"), TextStyle.LABEL, target.x() + 78, target.centerY(), target.w() - 86, Theme.TEXT);
        if (ui.iconButton("tools/air", new Rect(x + width - 34, y, 34, 34), Icon.TRASH, true)) removes = !removes;
        y += 42;

        EditorTools.Spread[] spreads = EditorTools.Spread.values();
        spread = spreads[ui.segmented("tools/spread", new Rect(x, y, width, 28), EditorPage.labels("editor.tools.spread.", spreads), spread.ordinal())];
        y += 34;
        if (spread == EditorTools.Spread.MIXED) {
            percent = slider(ui, "tools/percent", new Rect(x, y, width, 24), "editor.tools.share", percent, 5, 95, " %");
            y += 30;
        }
        if (!removes) {
            variants = ui.checkbox("tools/variants", new Rect(x, y, width, 24), Ui.t("editor.tools.variants"), variants);
            y += 30;
        }

        Workspace.Material chosen = blocks(ui, below(area, y - area.y()), workspace, choosesFrom ? from : removes ? null : to);
        if (chosen != null) {
            if (choosesFrom) {
                from = chosen.state();
                choosesFrom = false;
            } else {
                to = chosen.state();
                removes = false;
            }
        }

        if (from == null) {
            apply(ui, area, "editor.tools.choose", false);
            return;
        }
        BlockGrid grid = workspace.grid();
        List<Object> wanted = List.of(System.identityHashCode(grid), grid.version(), scope, from.getBlock(), removes ? "" : to.getBlock(), variants);
        if (!wanted.equals(counted)) {
            count = EditorTools.count(grid, scope, from.getBlock(), removes ? null : to.getBlock(), variants);
            counted = wanted;
        }
        String label = count == 0 ? Ui.t("editor.tools.none") : count == 1 ? Ui.t("editor.tools.replace_one")
                : Ui.t(spread == EditorTools.Spread.ALL ? "editor.tools.replace_count" : "editor.tools.replace_some", SchematicTile.number(count));
        if (applyLabel(ui, area, label, count > 0)) report(tools.replace(scope, from.getBlock(), removes ? null : to, variants, spread, percent));
    }

    private void renderShape(Ui ui, Rect area, Workspace workspace, EditorTools tools, Scene.Area scope) {
        float x = area.x(), y = area.y(), width = area.w();
        EditorTools.Shape[] shapes = EditorTools.Shape.values();
        String[] labels = EditorPage.labels("editor.tools.shape.", shapes);
        shape = shapes[choice(ui, "tools/shape", new Rect(x, y, width, 60), labels, shape.ordinal())];
        y += 68;
        if (shape.ordinal() >= EditorTools.Shape.SPHERE.ordinal()) {
            hollow = ui.checkbox("tools/hollow", new Rect(x, y, width, 24), Ui.t("editor.tools.hollow_shape"), hollow);
            y += 30;
        }
        renderMaterial(ui, below(area, y - area.y()), workspace);
        if (apply(ui, area, "editor.tools.build", true)) report(tools.shape(scope, shape, hollow, material));
    }

    private void renderCover(Ui ui, Rect area, Workspace workspace, EditorTools tools, Scene.Area scope) {
        float x = area.x(), y = area.y(), width = area.w();
        String[] labels = {Ui.t("editor.tools.cover.add"), Ui.t("editor.tools.cover.swap")};
        swaps = ui.segmented("tools/swap", new Rect(x, y, width, 28), labels, swaps ? 1 : 0) == 1;
        y += 36;
        topmost = ui.checkbox("tools/topmost", new Rect(x, y, width, 24), Ui.t("editor.tools.topmost"), topmost);
        y += 32;
        renderMaterial(ui, below(area, y - area.y()), workspace);
        if (apply(ui, area, "editor.tools.apply", true)) report(tools.cover(scope, material, swaps, topmost));
    }

    private void renderStack(Ui ui, Rect area, EditorTools tools, Scene.Area scope) {
        float x = area.x(), width = area.w(), y = area.y() + explain(ui, area, "editor.tools.stack.text");
        String[] labels = new String[DIRECTIONS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = Ui.t("direction." + DIRECTIONS[i].asString());
        direction = choice(ui, "tools/direction", new Rect(x, y, width, 60), labels, direction);
        y += 70;
        times = slider(ui, "tools/times", new Rect(x, y, width, 24), "editor.tools.times", times, 1, 32, "");
        if (apply(ui, area, "editor.tools.apply", true)) {
            boolean done = tools.stack(scope, DIRECTIONS[direction], times) > 0;
            overlay.notice(done ? Ui.t("editor.tools.stacked", times) : Ui.t("workspace.too_big"), done);
        }
    }

    private void renderSymmetry(Ui ui, Rect area, EditorTools tools, Scene.Area scope) {
        float x = area.x(), width = area.w(), y = area.y() + explain(ui, area, "editor.tools.symmetry.text");
        String[] labels = new String[EditorTools.Half.values().length];
        for (int i = 0; i < labels.length; i++) labels[i] = Ui.t("direction." + EditorTools.Half.values()[i].name().toLowerCase(Locale.ROOT));
        half = EditorTools.Half.values()[ui.segmented("tools/half", new Rect(x, y, width, 28), labels, half.ordinal())];
        if (apply(ui, area, "editor.tools.apply", true)) report(tools.mirror(scope, half));
    }

    // ---- Parts -----------------------------------------------------------------------------------------------

    private void report(int changed) {
        overlay.notice(changed == EditorTools.TOO_BIG ? Ui.t("workspace.too_big") : changed == 0 ? Ui.t("editor.tools.nothing")
                : changed == 1 ? Ui.t("editor.changed_one") : Ui.t("editor.changed", SchematicTile.number(changed)), changed > 0);
    }

    /** What is left between the settings and the button. */
    private static Rect below(Rect area, float used) { return new Rect(area.x(), area.y() + used, area.w(), area.h() - used - 46); }

    private static float explain(Ui ui, Rect area, String key) {
        return ui.paragraph(Ui.t(key), TextStyle.BODY, area.x() + 2, area.y() + 8, area.w() - 4, Theme.TEXT_SECONDARY) + 14;
    }

    private static boolean apply(Ui ui, Rect area, String key, boolean enabled) { return applyLabel(ui, area, Ui.t(key), enabled); }

    private static boolean applyLabel(Ui ui, Rect area, String label, boolean enabled) {
        Rect button = new Rect(area.x(), area.bottom() - 38, area.w(), 38);
        if (enabled) return ui.button("tools/apply", button, label, Ui.ButtonStyle.ACCENT);
        ui.rounded(button, 9, Theme.CONTROL);
        ui.textCentered(label, TextStyle.LABEL, button.centerX(), button.centerY(), button.w() - 20, Theme.TEXT_SECONDARY);
        return false;
    }

    private static int slider(Ui ui, String id, Rect area, String key, int value, int min, int max, String unit) {
        String label = Ui.t(key);
        float left = Math.min(110, ui.textWidth(label, TextStyle.BODY) + 14);
        ui.textFit(label, TextStyle.BODY, area.x() + 2, area.centerY(), left, Theme.TEXT_SECONDARY);
        ui.textRight(value + unit, TextStyle.LABEL, area.right() - 2, area.centerY(), Theme.TEXT);
        return ui.slider(id, new Rect(area.x() + left, area.y(), area.w() - left - 46, area.h()), value, min, max);
    }

    /** Two rows of three. */
    private static int choice(Ui ui, String id, Rect area, String[] labels, int selected) {
        float width = (area.w() - 12) / 3, height = (area.h() - 4) / 2;
        for (int i = 0; i < labels.length; i++) {
            Rect cell = new Rect(area.x() + i % 3 * (width + 6), area.y() + i / 3 * (height + 4), width, height);
            ui.rounded(cell, 8, i == selected ? 0x40FFFFFF : ui.hovered(cell) ? Theme.CONTROL_HOVER : Theme.CONTROL);
            ui.textCentered(labels[i], TextStyle.LABEL, cell.centerX(), cell.centerY(), cell.w() - 8, Theme.TEXT);
            if (ui.clickable(id + i, cell, 8)) selected = i;
        }
        return selected;
    }

    private static boolean slot(Ui ui, String id, Rect area, Workspace workspace, String label, BlockState block, boolean active) {
        ui.card(area);
        if (active) ui.outline(area, 14, 1.4F, ui.accent().light());
        ui.text(Ui.t(label), TextStyle.CAPTION, area.x() + 12, area.centerY(), Theme.TEXT_SECONDARY);
        if (block != null) {
            ui.image(workspace.look(block).icon, new Rect(area.x() + 52, area.centerY() - 9, 18, 18));
            ui.textFit(block.getBlock().getName().getString(), TextStyle.LABEL, area.x() + 78, area.centerY(), area.w() - 86, Theme.TEXT);
        }
        return ui.clickable(id, area, 14);
    }

    private void renderMaterial(Ui ui, Rect area, Workspace workspace) {
        slot(ui, "tools/material", new Rect(area.x(), area.y(), area.w(), 34), workspace, "editor.tools.with", material, false);
        Workspace.Material chosen = blocks(ui, new Rect(area.x(), area.y() + 40, area.w(), area.h() - 40), workspace, material);
        if (chosen != null) material = chosen.state();
    }

    /** Search field and list. Without a search, it shows what the schematic is made of. */
    private Workspace.Material blocks(Ui ui, Rect area, Workspace workspace, BlockState selected) {
        ui.textField("tools/search", new Rect(area.x(), area.y(), area.w(), 30), search, Icon.SEARCH, Ui.t("editor.search"));
        List<Workspace.Material> shown = search.text().isBlank() ? workspace.materials() : finder.apply(search.text());
        Rect list = new Rect(area.x(), area.y() + 36, area.w(), Math.max(38, area.h() - 36));
        return WorkspacePage.blockList(ui, "tools/blocks", list, workspace, shown, selected);
    }
}
