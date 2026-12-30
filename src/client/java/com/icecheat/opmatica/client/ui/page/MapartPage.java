package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.mapart.Dithering;
import com.icecheat.opmatica.client.mapart.MapartPalette;
import com.icecheat.opmatica.client.mapart.MapartProject;
import com.icecheat.opmatica.client.mapart.Staircase;
import com.icecheat.opmatica.client.mapart.Support;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.block.Block;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Turns a picture into a schematic whose blocks show it on a map. */
public final class MapartPage implements Page {
    private enum Tab { SIZE, COLORS, BLOCKS, INFO }

    private static final float ROW = 38;
    private static final float CONTROL_WIDTH = 158;
    private static final float BLOCK_ROW = 34;

    private final HubHost host;
    private final Overlay overlay;
    private final Consumer<SchematicInfo> openInViewer;
    private Tab tab = Tab.SIZE;
    private boolean showResult = true;

    private MapartProject.Result listedFor;
    private List<Workspace.Material> materials = List.of();

    public MapartPage(HubHost host, Overlay overlay, Consumer<SchematicInfo> openInViewer) {
        this.host = host;
        this.overlay = overlay;
        this.openInViewer = openInViewer;
    }

    @Override public String id() { return "mapart"; }
    @Override public Icon icon() { return Icon.PALETTE; }
    @Override public float bottomPadding() { return 0; }

    public void load(Path file) {
        if (!ImageLoader.isImage(file)) {
            overlay.notice(Ui.t("mapart.problem.unreadable"), false);
            return;
        }
        host.mapart().open(file, problem -> {
            if (problem != null) overlay.notice(Ui.t("mapart.problem." + problem.name().toLowerCase(Locale.ROOT)), false);
        });
    }

    private void pick() { host.pickPicture(files -> load(files.getFirst())); }

    @Override
    public float render(Ui ui, Rect area) {
        MapartProject project = host.mapart();
        Rect content = new Rect(area.x(), area.y() + 2, area.w(), Math.max(300, area.h() - 28));
        if (!project.hasPicture()) {
            renderDropZone(ui, content, project);
            return content.h() + 2;
        }
        project.update();
        WorkspacePage.Split split = WorkspacePage.split(content);
        renderPreview(ui, split.pane(), project);
        renderPanel(ui, split.panel(), project);
        return split.height() + 2;
    }

    private void renderDropZone(Ui ui, Rect area, MapartProject project) {
        ui.card(area);
        ui.outline(area, 14, 1, 0x30FFFFFF);
        float y = area.centerY() - 104;
        ui.icon(Icon.IMAGE, area.centerX(), y + 26, 58, ui.accent().light());
        ui.textCentered(Ui.t(project.isLoading() ? "mapart.loading" : "mapart.drop"), TextStyle.TITLE, area.centerX(), y + 84, area.w() - 40, Theme.TEXT);
        ui.textCentered(Ui.t("mapart.formats"), TextStyle.BODY, area.centerX(), y + 112, area.w() - 40, Theme.TEXT_SECONDARY);
        String pick = Ui.t("mapart.pick");
        float width = ui.buttonWidth(pick) + 12;
        if (ui.button("mapart/pick", new Rect(area.centerX() - width / 2, y + 136, width, 36), pick, Ui.ButtonStyle.ACCENT)) pick();
        ui.textCentered(Ui.t("mapart.local"), TextStyle.CAPTION, area.centerX(), y + 198, area.w() - 40, Theme.TEXT_SECONDARY);
    }

    // ---- Preview ---------------------------------------------------------------------------------------------

    private void renderPreview(Ui ui, Rect area, MapartProject project) {
        String other = Ui.t("mapart.other");
        float otherWidth = Math.min(ui.textWidth(other, TextStyle.LABEL) + 46, area.w() / 2);
        if (ui.actionButton("mapart/other", new Rect(area.right() - otherWidth, area.y(), otherWidth, 30), Icon.IMAGE, other, true)) pick();
        String[] views = {Ui.t("mapart.view.original"), Ui.t("mapart.view.minecraft")};
        float viewWidth = Math.min(230, area.w() - otherWidth - 12);
        showResult = ui.segmented("mapart/view", new Rect(area.x(), area.y(), viewWidth, 30), views, showResult ? 1 : 0) == 1;

        Rect pane = new Rect(area.x(), area.y() + 40, area.w(), area.h() - 40);
        ui.gradient(pane, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        Rect inner = new Rect(pane.x() + 14, pane.y() + 14, pane.w() - 28, pane.h() - 28);
        MapartProject.Result result = project.result();
        if (!showResult && project.fit == MapartProject.Fit.CROP) {
            renderSection(ui, inner, project);
        } else if (result == null) {
            ui.textCentered(Ui.t(waiting(project)), TextStyle.HEADLINE,
                    pane.centerX(), pane.centerY(), pane.w() - 40, Theme.TEXT_SECONDARY);
        } else {
            PixelImage image = showResult ? result.picture() : result.original();
            Rect picture = fitted(inner, image.width(), image.height());
            ui.liveImage(showResult ? "mapart/result" : "mapart/original", image, picture);
            if (showResult) renderMapBorders(ui, picture, result.map().width() / MapartProject.MAP_SIZE, result.map().height() / MapartProject.MAP_SIZE);
        }
        if (project.isLoading()) ui.textCentered(Ui.t("mapart.loading"), TextStyle.LABEL, pane.centerX(), pane.bottom() - 18, pane.w(), Theme.TEXT);
    }

    /** Why there is no preview. */
    private static String waiting(MapartProject project) {
        return project.isStopped() ? "mapart.stopped" : project.isCurrent() || noBlocks(project) ? "mapart.no_blocks" : "mapart.calculating";
    }

    private static boolean noBlocks(MapartProject project) {
        return Arrays.stream(project.palette().adapt(project.selection, project.version)).allMatch(choice -> choice == MapartPalette.NONE);
    }

    private static Rect fitted(Rect area, float width, float height) {
        float scale = Math.min(area.w() / width, area.h() / height);
        return new Rect(area.centerX() - width * scale / 2, area.centerY() - height * scale / 2, width * scale, height * scale);
    }

    private static void renderMapBorders(Ui ui, Rect picture, int columns, int rows) {
        for (int i = 1; i < columns; i++) {
            ui.rounded(new Rect(picture.x() + picture.w() * i / columns - 0.5F, picture.y(), 1, picture.h()), 0, 0x59000000);
        }
        for (int i = 1; i < rows; i++) {
            ui.rounded(new Rect(picture.x(), picture.y() + picture.h() * i / rows - 0.5F, picture.w(), 1), 0, 0x59000000);
        }
    }

    /** The whole picture with a frame around the part that will be used. */
    private void renderSection(Ui ui, Rect area, MapartProject project) {
        Rect picture = fitted(new Rect(area.x(), area.y(), area.w(), area.h() - 34), project.sourceWidth(), project.sourceHeight());
        Ui.Pointer pointer = ui.pointer("mapart/section", picture);
        if (pointer.zoom() != 0) project.setZoom(Math.round(project.zoom() * (float) Math.pow(1.12, pointer.zoom())));
        if (pointer.turnX() != 0 || pointer.turnY() != 0) project.moveFrame(pointer.turnX() / picture.w(), pointer.turnY() / picture.h());
        ui.image(project.shown(), picture);

        MapartProject.Frame frame = project.frame();
        float scale = picture.w() / project.sourceWidth();
        Rect section = new Rect(picture.x() + (float) frame.x() * scale, picture.y() + (float) frame.y() * scale,
                (float) frame.width() * scale, (float) frame.height() * scale);
        int shade = 0x9E000000;
        ui.rounded(new Rect(picture.x(), picture.y(), picture.w(), section.y() - picture.y()), 0, shade);
        ui.rounded(new Rect(picture.x(), section.bottom(), picture.w(), picture.bottom() - section.bottom()), 0, shade);
        ui.rounded(new Rect(picture.x(), section.y(), section.x() - picture.x(), section.h()), 0, shade);
        ui.rounded(new Rect(section.right(), section.y(), picture.right() - section.right(), section.h()), 0, shade);
        ui.outline(section, 2, 2, Theme.WHITE);
        renderMapBorders(ui, section, project.mapsWide, project.mapsHigh);

        float width = Math.min(260, area.w());
        project.setZoom(ui.slider("mapart/zoom", new Rect(area.centerX() - width / 2, area.bottom() - 24, width, 24), project.zoom(), 100, MapartProject.MAX_ZOOM));
    }

    // ---- Settings --------------------------------------------------------------------------------------------

    private void renderPanel(Ui ui, Rect panel, MapartProject project) {
        String[] labels = Arrays.stream(Tab.values()).map(value -> Ui.t("mapart.tab." + value.name().toLowerCase(Locale.ROOT))).toArray(String[]::new);
        tab = Tab.values()[ui.segmented("mapart/tab", new Rect(panel.x(), panel.y(), panel.w(), 30), labels, tab.ordinal())];
        Rect content = new Rect(panel.x(), panel.y() + 42, panel.w(), panel.h() - 42 - 84);
        switch (tab) {
            case SIZE -> renderSize(ui, content, project);
            case COLORS -> renderColors(ui, content, project);
            case BLOCKS -> renderBlocks(ui, content, project);
            case INFO -> renderInfo(ui, content, project);
        }

        MapartProject.Result result = project.result();
        boolean fits = result == null || result.plan().fits();
        String summary = result == null ? "" : !fits ? Ui.t("mapart.too_high") : Ui.t("mapart.summary", result.plan().width(), result.plan().height(),
                result.plan().length(), SchematicTile.number(result.plan().blockCount()));
        ui.textCentered(summary, TextStyle.CAPTION, panel.centerX(), panel.bottom() - 62, panel.w(), fits ? Theme.TEXT_SECONDARY : Theme.WARNING);
        Rect button = new Rect(panel.x(), panel.bottom() - 46, panel.w(), 46);
        String cancel = Ui.t("dialog.cancel");
        float cancelWidth = ui.buttonWidth(cancel);
        // Stops what is running. When nothing is, the player does not want this picture any more.
        if (ui.actionButton("mapart/cancel", new Rect(button.right() - cancelWidth, button.y(), cancelWidth, button.h()), null, cancel, true)) {
            if (project.isWorking()) project.cancel();
            else project.removePicture();
            return;
        }
        button = new Rect(button.x(), button.y(), button.w() - cancelWidth - 8, button.h());
        if (project.isStopped()) {
            if (ui.actionButton("mapart/resume", button, Icon.RESET_VIEW, Ui.t("mapart.resume"), true)) project.resume();
            return;
        }
        boolean ready = project.isCurrent() && fits && !project.isCreating();
        String label = Ui.t(project.isCreating() ? "mapart.creating" : project.isCurrent() ? "mapart.create" : "mapart.calculating");
        if (ui.mainButton("mapart/create", button, label, ready)) askForName(project);
    }

    /** One setting with its name on the left. Returns the change of the value: -1, 0 or 1. */
    private static int option(Ui ui, String id, Rect area, int row, String value) {
        float y = area.y() + row * ROW;
        ui.textFit(Ui.t("mapart." + id), TextStyle.BODY, area.x() + 2, y + 15, area.w() - CONTROL_WIDTH - 8, Theme.TEXT);
        return ui.selector("mapart/" + id, new Rect(area.right() - CONTROL_WIDTH, y, CONTROL_WIDTH, 30), value);
    }

    private static <E extends Enum<E>> E option(Ui ui, String id, Rect area, int row, E[] values, E value) {
        int step = option(ui, id, area, row, Ui.t("mapart." + id + "." + value.name().toLowerCase(Locale.ROOT)));
        return values[Math.floorMod(value.ordinal() + step, values.length)];
    }

    private void renderSize(Ui ui, Rect area, MapartProject project) {
        int row = 0;
        project.mapsWide = Math.clamp(project.mapsWide + option(ui, "maps_wide", area, row++, String.valueOf(project.mapsWide)), 1, MapartProject.MAX_MAPS);
        project.mapsHigh = Math.clamp(project.mapsHigh + option(ui, "maps_high", area, row++, String.valueOf(project.mapsHigh)), 1, MapartProject.MAX_MAPS);
        project.fit = option(ui, "fit", area, row++, MapartProject.Fit.values(), project.fit);
        int details = MapartProject.DETAILS.size(), backgrounds = MapartProject.BACKGROUNDS.size();
        project.background = Math.floorMod(project.background + option(ui, "background", area, row++, Ui.t("mapart.background." + project.background)), backgrounds);
        project.detail = Math.floorMod(project.detail + option(ui, "detail", area, row++, Ui.t("mapart.detail." + project.detail)), details);
        project.staircase = option(ui, "staircase", area, row++, Staircase.values(), project.staircase);
        project.support = option(ui, "support", area, row++, Support.values(), project.support);
        List<Block> supports = MapartPalette.supportBlocks();
        project.supportBlock = Math.floorMod(project.supportBlock + option(ui, "support_block", area, row++,
                supports.get(project.supportBlock).getName().getString()), supports.size());
        float y = area.y() + row * ROW + 4;
        if (ui.actionButton("mapart/shape", new Rect(area.x(), y, area.w(), 30), Icon.IMAGE, Ui.t("mapart.match_shape"), true)) project.matchShape();
        String hint = Ui.t("mapart.staircase_hint." + project.staircase.name().toLowerCase(Locale.ROOT));
        if (y + 50 + ui.paragraphHeight(hint, TextStyle.CAPTION, area.w()) < area.bottom() + 8) {
            ui.paragraph(hint, TextStyle.CAPTION, area.x() + 2, y + 48, area.w() - 4, Theme.TEXT_SECONDARY);
        }
    }

    private void renderColors(Ui ui, Rect area, MapartProject project) {
        project.dithering = option(ui, "dithering", area, 0, Dithering.values(), project.dithering);
        ui.textFit(Ui.t("mapart.better_colors"), TextStyle.BODY, area.x() + 2, area.y() + ROW + 15, area.w() - Ui.TOGGLE_WIDTH - 14, Theme.TEXT);
        if (ui.toggle("mapart/better", area.right() - Ui.TOGGLE_WIDTH, area.y() + ROW + 3, project.betterColors)) project.betterColors = !project.betterColors;
        float y = area.y() + 2 * ROW + 14;
        project.brightness = colorSlider(ui, "brightness", area, y, project.brightness);
        project.contrast = colorSlider(ui, "contrast", area, y + 54, project.contrast);
        project.saturation = colorSlider(ui, "saturation", area, y + 108, project.saturation);
        boolean changed = project.brightness != 100 || project.contrast != 100 || project.saturation != 100;
        if (ui.actionButton("mapart/reset_colors", new Rect(area.x(), y + 166, area.w(), 30), Icon.RESET_VIEW, Ui.t("mapart.reset_colors"), changed)) {
            project.brightness = project.contrast = project.saturation = 100;
        }
        ui.paragraph(Ui.t("mapart.dithering_hint"), TextStyle.CAPTION, area.x() + 2, y + 216, area.w() - 4, Theme.TEXT_SECONDARY);
    }

    private static int colorSlider(Ui ui, String id, Rect area, float y, int value) {
        ui.text(Ui.t("mapart." + id), TextStyle.BODY, area.x() + 2, y, Theme.TEXT);
        ui.textRight(value + " %", TextStyle.LABEL, area.right() - 2, y, Theme.TEXT_SECONDARY);
        return ui.slider("mapart/" + id, new Rect(area.x(), y + 12, area.w(), 24), value, 0, 200);
    }

    private void renderBlocks(Ui ui, Rect area, MapartProject project) {
        MapartPalette palette = project.palette();
        MapartPalette.Preset[] presets = MapartPalette.Preset.values();
        int current = -1;
        for (int i = 0; i < presets.length; i++) if (Arrays.equals(palette.preset(presets[i]), project.selection)) current = i;
        int step = option(ui, "preset", area, 0, Ui.t("mapart.preset." + (current < 0 ? "own" : presets[current].name().toLowerCase(Locale.ROOT))));
        if (step != 0) {
            int[] chosen = palette.preset(presets[current < 0 ? 0 : Math.floorMod(current + step, presets.length)]);
            System.arraycopy(chosen, 0, project.selection, 0, chosen.length);
        }
        int versions = palette.versions().size();
        project.version = Math.floorMod(project.version + option(ui, "version", area, 1,
                project.version == versions - 1 ? Ui.t("mapart.version.newest") : palette.versions().get(project.version)), versions);

        int[] used = palette.adapt(project.selection, project.version);
        Rect list = new Rect(area.x(), area.y() + 2 * ROW + 2, area.w(), area.h() - 2 * ROW - 2);
        ui.rounded(list, 12, Theme.CARD);
        Rect inner = new Rect(list.x() + 4, list.y() + 4, list.w() - 8, list.h() - 8);
        float scrolled = ui.listArea("mapart/blocks", inner, used.length * BLOCK_ROW);
        ui.clipList(inner, scrolled);
        for (int i = 0; i < used.length; i++) {
            Rect row = new Rect(inner.x(), inner.y() + i * BLOCK_ROW, inner.w() - 8, BLOCK_ROW);
            if (ui.visible(row)) renderBlockRow(ui, row, project, i, used[i]);
        }
        ui.unclipList(scrolled);
    }

    private void renderBlockRow(Ui ui, Rect row, MapartProject project, int index, int used) {
        MapartPalette.Entry entry = project.palette().entries().get(index);
        ui.rounded(new Rect(row.x() + 6, row.centerY() - 9, 6, 18), 3, 0xFF000000 | entry.tones()[2]);
        Rect back = new Rect(row.right() - 54, row.centerY() - 12, 24, 24), next = new Rect(row.right() - 26, row.centerY() - 12, 24, 24);
        float nameRight = back.x() - 6;
        if (used == MapartPalette.NONE) {
            ui.textFit(Ui.t("mapart.not_used"), TextStyle.BODY, row.x() + 20, row.centerY(), nameRight - row.x() - 20, Theme.TEXT_SECONDARY);
        } else {
            MapartPalette.Choice choice = entry.choices().get(used);
            ui.image(host.workspace().look(choice.state()).icon, new Rect(row.x() + 20, row.centerY() - 9, 18, 18));
            ui.textFit(choice.state().getBlock().getName().getString(), TextStyle.BODY, row.x() + 45, row.centerY(), nameRight - row.x() - 45, Theme.TEXT);
        }
        if (ui.iconButton("mapart/block/" + index + "/back", back, Icon.CHEVRON_LEFT, true)) project.selection[index] = step(project, entry, used, -1);
        if (ui.iconButton("mapart/block/" + index + "/next", next, Icon.CHEVRON_RIGHT, true)) project.selection[index] = step(project, entry, used, 1);
    }

    /** The next block of the same colour that exists in the chosen version, or none. */
    private static int step(MapartProject project, MapartPalette.Entry entry, int from, int direction) {
        int count = entry.choices().size() + 1, position = from + 1;
        do {
            position = Math.floorMod(position + direction, count);
        } while (position != 0 && !project.palette().available(entry.choices().get(position - 1), project.version));
        return position - 1;
    }

    private void renderInfo(Ui ui, Rect area, MapartProject project) {
        MapartProject.Result result = project.result();
        if (result == null) {
            ui.textCentered(Ui.t(waiting(project)), TextStyle.BODY, area.centerX(), area.y() + 40, area.w(), Theme.TEXT_SECONDARY);
            return;
        }
        String[][] facts = {
                {"mapart.info.size", result.plan().width() + " × " + result.plan().height() + " × " + result.plan().length()},
                {"mapart.info.maps", Ui.t("mapart.info.maps_value", result.map().width() / MapartProject.MAP_SIZE, result.map().height() / MapartProject.MAP_SIZE,
                        result.map().width() * result.map().height() / MapartProject.MAP_SIZE / MapartProject.MAP_SIZE)},
                {"mapart.info.blocks", SchematicTile.number(result.plan().blockCount())},
                {"mapart.info.supports", SchematicTile.number(result.plan().supportCount())},
                {"mapart.info.types", String.valueOf(materials(result).size())}};
        for (int i = 0; i < facts.length; i++) {
            float y = area.y() + 10 + i * 23;
            ui.text(Ui.t(facts[i][0]), TextStyle.BODY, area.x() + 2, y, Theme.TEXT_SECONDARY);
            ui.textRight(facts[i][1], TextStyle.LABEL, area.right() - 2, y, Theme.TEXT);
        }
        float top = area.y() + facts.length * 23 + 8;
        WorkspacePage.blockList(ui, "mapart/materials", new Rect(area.x(), top, area.w(), area.bottom() - top), host.workspace(), materials(result), null);
    }

    private List<Workspace.Material> materials(MapartProject.Result result) {
        if (listedFor == result) return materials;
        listedFor = result;
        Map<Block, Workspace.Material> found = new LinkedHashMap<>();
        int[] counts = result.map().counts();
        List<MapartPalette.Entry> entries = host.mapart().palette().entries();
        List<Workspace.Material> all = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            var state = entries.get(i).choices().get(result.selection()[i]).state();
            all.add(new Workspace.Material(state.getBlock(), state, counts[i]));
        }
        all.add(new Workspace.Material(result.supportBlock(), result.supportBlock().getDefaultState(), result.plan().supportCount()));
        // The same block can stand for two colours, depending on its direction.
        for (Workspace.Material material : all) {
            found.merge(material.block(), material, (a, b) -> new Workspace.Material(a.block(), a.state(), a.count() + b.count()));
        }
        materials = found.values().stream().sorted(Comparator.comparingLong(Workspace.Material::count).reversed()).toList();
        return materials;
    }

    // ---- Creating the schematic ------------------------------------------------------------------------------

    private void askForName(MapartProject project) {
        TextField name = new TextField(100);
        name.set(project.name());
        overlay.show(new Overlay.Dialog(Ui.t("mapart.name_title"), Ui.t("mapart.name_text"), Ui.t("mapart.name_confirm"), false, name, entered -> {
            SchematicLibrary.Problem problem = host.library().checkNewName(entered, "");
            if (problem != null) return LibraryPage.describe(problem);
            project.create(host.playerName(), document -> {
                if (document == null) {
                    overlay.notice(Ui.t("mapart.too_high"), false);
                    return;
                }
                host.library().save(document, entered.strip(), "", null, this::finished);
            });
            return null;
        }));
    }

    private void finished(SchematicInfo saved, SchematicLibrary.Problem problem) {
        if (saved == null) {
            overlay.notice(problem == SchematicLibrary.Problem.FAILED ? Ui.t("editor.save_failed") : LibraryPage.describe(problem), false);
            return;
        }
        host.library().markUsed(saved);
        host.saveConfig();
        overlay.notice(Ui.t("mapart.created", saved.title()), true);
        openInViewer.accept(saved);
    }
}
