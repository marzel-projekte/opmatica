package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.VersionGap;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Common parts of all pages that work with the opened schematic: choosing one, loading and the layer controls. */
abstract class WorkspacePage implements Page {
    static final float PANEL_WIDTH = 262;
    private static final float MIN_PANE_WIDTH = 300;
    private static final float ROW = 30;

    final HubHost host;
    final Overlay overlay;
    final LibraryPage library;
    private final TextField search = new TextField(60);
    private List<SchematicInfo> found;
    private List<Object> foundFor;

    WorkspacePage(HubHost host, Overlay overlay, LibraryPage library) {
        this.host = host;
        this.overlay = overlay;
        this.library = library;
    }

    @Override
    public String heading() {
        Workspace workspace = host.workspace();
        return workspace.info() == null ? title() : workspace.info().title() + (workspace.isChanged() ? " •" : "");
    }

    @Override public String hint() { return Ui.t(id() + ".intro"); }

    @Override
    public String view() {
        SchematicInfo info = host.workspace().info();
        return info == null ? id() : id() + "/" + info.key();
    }

    @Override
    public final float render(Ui ui, Rect area) {
        Workspace workspace = host.workspace();
        if (workspace.state() == Workspace.State.EMPTY) return renderPicker(ui, area, workspace);
        float y = area.y() + 2;
        if (!workspace.isReady()) {
            boolean loading = workspace.state() == Workspace.State.LOADING;
            String key = loading ? "workspace.loading" : workspace.state() == Workspace.State.TOO_BIG
                    ? "workspace.too_big" : "workspace.failed";
            ui.icon(loading ? Icon.BOX : Icon.ALERT, area.centerX(), y + 150, 52, 0xFF55555B);
            ui.textCentered(Ui.t(key), TextStyle.HEADLINE, area.centerX(), y + 206, area.w(), Theme.TEXT);
            return 260;
        }
        if (!overlay.isOpen()) {
            VersionGap gap = workspace.takeGap();
            if (gap != null) VersionWarning.show(overlay, workspace.info().title(), gap);
        }
        Rect content = new Rect(area.x(), y, area.w(), Math.max(280, area.h() - 26));
        if (host.inside() != HubHost.Inside.NO && !worksInside()) return 2 + renderInside(ui, content);
        return 2 + renderSchematic(ui, content, workspace);
    }

    /** Whether the page can be used while the player is inside the schematic. */
    boolean worksInside() { return false; }

    /** Shown while the player is inside the schematic, where everything is done with Minecraft's own means. */
    private float renderInside(Ui ui, Rect area) {
        float width = Math.min(400, area.w()), y = area.y() + area.h() * 0.2F, x = area.centerX() - width / 2;
        ui.icon(Icon.PERSON, area.centerX(), y, 40, ui.accent().light());
        ui.textCentered(Ui.t("inside.title"), TextStyle.HEADLINE, area.centerX(), y + 44, width, Theme.TEXT);
        String text = Ui.t("inside.text");
        float textWidth = Math.min(width, ui.textWidth(text, TextStyle.BODY) + 1);
        y += 70 + ui.paragraph(text, TextStyle.BODY, area.centerX() - textWidth / 2, y + 70, textWidth, Theme.TEXT_SECONDARY) + 12;
        if (ui.button("inside/back", new Rect(x, y, width, 38), Ui.t("inside.back"), Ui.ButtonStyle.ACCENT)) host.closeInterface();
        if (ui.actionButton("inside/leave", new Rect(x, y + 48, width, 34), Icon.CLOSE, Ui.t("inside.leave"), true)) host.leaveCreative(() -> {});
        return y + 82 - area.y();
    }

    @Override public float bottomPadding() { return host.workspace().isReady() ? 0 : Page.super.bottomPadding(); }

    @Override
    public Runnable back() {
        Workspace workspace = host.workspace();
        return workspace.state() == Workspace.State.EMPTY || !canClose() ? null : () -> overlay.replaceSchematic(host, workspace::close);
    }

    boolean canClose() { return true; }

    @Override
    public void header(HeaderBar bar) {
        Workspace workspace = host.workspace();
        SchematicInfo info = workspace.info();
        if (info == null || !canClose() || host.inside() != HubHost.Inside.NO) return;
        if (bar.icon(id() + "/remove", Icon.TRASH, Ui.t("library.remove"), true)) {
            overlay.discardChanges(workspace, () -> library.askToRemove(info, workspace::close));
        }
    }

    /** Something above the list of schematics. Returns the used height. */
    float renderAbovePicker(Ui ui, float x, float y, float width) { return 0; }

    /** Draws the page for an opened schematic. {@code area} fills the window. Returns the used height. */
    abstract float renderSchematic(Ui ui, Rect area, Workspace workspace);

    // ---- Choosing a schematic --------------------------------------------------------------------------------

    private float renderPicker(Ui ui, Rect area, Workspace workspace) {
        SchematicLibrary schematics = host.library();
        float y = area.y() + 4;
        y += renderAbovePicker(ui, area.x(), y, area.w());
        ui.textField(id() + "/search", new Rect(area.x(), y, area.w(), 34), search, Icon.SEARCH, Ui.t("library.search"));
        y += 50;
        String query = search.text().strip().toLowerCase(Locale.ROOT);
        List<Object> wanted = List.of(schematics.entries(), schematics.recentKeys(), query);
        if (!wanted.equals(foundFor)) {
            Set<SchematicInfo> all = new LinkedHashSet<>(schematics.recentEntries());
            schematics.entries().stream().sorted(Comparator.comparingLong(SchematicInfo::modified).reversed()).forEach(all::add);
            found = new ArrayList<>(all);
            found.removeIf(info -> info.damaged() || !info.key().toLowerCase(Locale.ROOT).contains(query));
            foundFor = wanted;
        }
        List<SchematicInfo> shown = found;
        if (shown.isEmpty()) {
            String key = schematics.isLoading() ? "library.loading" : schematics.entries().isEmpty() ? "library.empty" : "library.empty_search";
            ui.textCentered(Ui.t(key), TextStyle.HEADLINE, area.centerX(), y + 80, area.w(), Theme.TEXT);
            return y + 130 - area.y();
        }
        int columns = SchematicTile.columns(area.w());
        float width = SchematicTile.width(area.w(), columns), height = SchematicTile.height(width);
        for (int i = 0; i < shown.size(); i++) {
            Rect tile = new Rect(area.x() + i % columns * (width + SchematicTile.GAP), y + i / columns * (height + 10), width, height);
            if (!ui.visible(tile)) continue;
            SchematicInfo info = shown.get(i);
            String id = id() + "/tile/" + info.key();
            if (SchematicTile.render(ui, id, tile, schematics, info)) workspace.open(info);
            Rect menu = SchematicTile.menuButton(ui, id, tile, Ui.t("library.manage"));
            if (menu != null) overlay.showMenu(menu, library.shortActions(info));
        }
        return y + (shown.size() + columns - 1) / columns * (height + 10) - area.y();
    }

    // ---- Layout and shared controls --------------------------------------------------------------------------

    /** Picture on the left and panel on the right, or below each other in a small window. */
    record Split(Rect pane, Rect panel, float height) {}

    static Split split(Rect area) {
        float paneWidth = area.w() - PANEL_WIDTH - 16;
        if (paneWidth >= MIN_PANE_WIDTH) {
            return new Split(new Rect(area.x(), area.y(), paneWidth, area.h()),
                    new Rect(area.right() - PANEL_WIDTH, area.y(), PANEL_WIDTH, area.h()), area.h());
        }
        Rect pane = new Rect(area.x(), area.y(), area.w(), Math.max(200, area.h() - 40));
        Rect panel = new Rect(area.x(), pane.bottom() + 14, area.w(), 470);
        return new Split(pane, panel, panel.bottom() - area.y());
    }

    /** Which layers are visible. Returns the used height. */
    static float layerControls(Ui ui, String id, float x, float y, float width, Workspace workspace) {
        Workspace.Layers[] modes = Workspace.Layers.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = Ui.t("layers." + modes[i].name().toLowerCase(Locale.ROOT));
        int chosen = ui.segmented(id + "/layers", new Rect(x, y, width, 30), labels, workspace.layers().ordinal());
        workspace.setLayers(modes[chosen]);
        int last = workspace.grid().height - 1;
        if (workspace.layers() == Workspace.Layers.ALL || last == 0) return 30;
        int layer = workspace.layer();
        if (ui.iconButton(id + "/down", new Rect(x, y + 41, 24, 24), Icon.MINUS, layer > 0)) layer--;
        if (ui.iconButton(id + "/up", new Rect(x + width - 24, y + 41, 24, 24), Icon.PLUS, layer < last)) layer++;
        String text = layer + 1 + " / " + (last + 1);
        float textWidth = ui.textWidth(last + 1 + " / " + (last + 1), TextStyle.LABEL) + 8;
        layer = ui.slider(id + "/layer", new Rect(x + 32, y + 41, width - 72 - textWidth, 24), layer, 0, last);
        ui.textRight(text, TextStyle.LABEL, x + width - 32, y + 53, Theme.TEXT);
        workspace.setLayer(layer);
        return 70;
    }

    /** Scrolling list of blocks. A count below zero is left out. Returns the clicked entry or null. */
    static Workspace.Material blockList(Ui ui, String id, Rect area, Workspace workspace, List<Workspace.Material> blocks,
                                        BlockState selected) {
        ui.rounded(area, 12, Theme.CARD);
        Rect inner = new Rect(area.x() + 4, area.y() + 4, area.w() - 8, area.h() - 8);
        float scrolled = ui.listArea(id, inner, blocks.size() * ROW);
        Workspace.Material clicked = null;
        ui.clipList(inner, scrolled);
        for (int i = 0; i < blocks.size(); i++) {
            Rect row = new Rect(inner.x(), inner.y() + i * ROW, inner.w() - 8, ROW);
            if (!ui.visible(row)) continue;
            Workspace.Material material = blocks.get(i);
            boolean chosen = selected != null && selected.isOf(material.block());
            if (chosen || ui.hovered(row)) ui.rounded(row, 8, chosen ? 0x33FFFFFF : 0x14FFFFFF);
            Look look = workspace.look(material.state());
            ui.image(look.icon, new Rect(row.x() + 8, row.centerY() - 9, 18, 18));
            String count = material.count() < 0 ? "" : SchematicTile.number(material.count());
            float countWidth = count.isEmpty() ? 0 : ui.textWidth(count, TextStyle.CAPTION) + 10;
            if (!count.isEmpty()) ui.textRight(count, TextStyle.CAPTION, row.right() - 8, row.centerY(), Theme.TEXT_SECONDARY);
            ui.textFit(material.block().getName().getString(), TextStyle.BODY, row.x() + 34, row.centerY(),
                    row.w() - 42 - countWidth, Theme.TEXT);
            if (ui.clickable(id + "/" + i, row, 8)) clicked = material;
        }
        ui.unclipList(scrolled);
        return clicked;
    }
}
