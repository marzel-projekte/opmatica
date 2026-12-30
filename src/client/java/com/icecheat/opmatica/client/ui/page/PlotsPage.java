package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.plot.Citybuild;
import com.icecheat.opmatica.client.plot.PlotEdge;
import com.icecheat.opmatica.client.plot.PlotPlan;
import com.icecheat.opmatica.client.plot.PlotScans;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;

/** Puts plots together from above and makes an empty schematic of them. */
public final class PlotsPage implements Page {
    private static final float MIN_HEIGHT = 488;
    private static final float MARGIN = 34;
    private static final float ROW = 38;
    private static final float CONTROL_WIDTH = 158;

    private final HubHost host;
    private final Overlay overlay;
    private final Consumer<SchematicInfo> openEditor;
    /** While the mouse is held: whether it adds or removes plots, and where it was in the last frame. */
    private Boolean painting;
    private float paintedX, paintedZ;
    private final OrderPreview preview;
    private boolean solid;
    private BlockGrid model;
    private Object modelLook;

    public PlotsPage(HubHost host, Overlay overlay, Consumer<SchematicInfo> openEditor) {
        this.host = host;
        this.overlay = overlay;
        this.openEditor = openEditor;
        preview = new OrderPreview("plots/preview", state -> host.workspace().look(state), true);
    }

    @Override public String id() { return "plots"; }
    @Override public Icon icon() { return Icon.LAND_PLOT; }
    @Override public float bottomPadding() { return 0; }

    @Override
    public float render(Ui ui, Rect area) {
        PlotPlan plan = host.plots();
        Citybuild found = host.citybuild();
        plan.follow(found);
        WorkspacePage.Split split = WorkspacePage.split(new Rect(area.x(), area.y() + 2, area.w(), Math.max(MIN_HEIGHT, area.h() - 28)));
        PlotEdge edge = host.plotScans().get(plan.citybuild());
        Rect pane = split.pane();
        String[] views = {Ui.t("plots.view.above"), Ui.t("plots.view.solid")};
        solid = ui.segmented("plots/view", new Rect(pane.x(), pane.y(), pane.w(), 30), views, solid ? 1 : 0) == 1;
        Rect picture = new Rect(pane.x(), pane.y() + 38, pane.w(), pane.h() - 38);
        if (solid) renderPreview(ui, picture, plan, edge);
        else renderBoard(ui, picture, plan);
        renderPanel(ui, split.panel(), plan, found, edge);
        return split.height() + 2;
    }

    private void renderPreview(Ui ui, Rect area, PlotPlan plan, PlotEdge edge) {
        if (plan.area() == null) {
            OrderPreview.message(ui, area, Icon.LAND_PLOT, Ui.t("plots.empty"), "");
            return;
        }
        Object look = plan.look(edge);
        if (!look.equals(modelLook)) {
            model = plan.preview(edge);
            modelLook = look;
        }
        preview.render(ui, area, model);
    }

    // ---- Board -----------------------------------------------------------------------------------------------

    private void renderBoard(Ui ui, Rect pane, PlotPlan plan) {
        ui.gradient(pane, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        ui.textCentered(Ui.t("plots.north"), TextStyle.CAPTION, pane.centerX(), pane.y() + 13, pane.w(), Theme.TEXT_SECONDARY);
        ui.textCentered(Ui.t("plots.hint"), TextStyle.CAPTION, pane.centerX(), pane.bottom() - 14, pane.w() - 24, Theme.TEXT_SECONDARY);

        float side = Math.min(pane.w() - 2 * MARGIN, pane.h() - 2 * MARGIN - 14);
        Rect board = new Rect(pane.centerX() - side / 2, pane.centerY() - side / 2 + 4, side, side);
        float block = side / plan.boardLength(), plot = PlotPlan.PLOT * block, step = plan.step() * block, road = step - plot;

        Ui.Pointer pointer = ui.pointer("plots/board", board);
        float mouseX = pointer.x() * plan.boardLength(), mouseZ = pointer.y() * plan.boardLength();
        use(plan, pointer, mouseX, mouseZ);
        int hoverX = -1, hoverZ = -1;
        boolean overRoadX = false, overRoadZ = false;
        if (pointer.hovered()) {
            hoverX = (int) (mouseX / plan.step());
            hoverZ = (int) (mouseZ / plan.step());
            overRoadX = mouseX % plan.step() >= PlotPlan.PLOT;
            overRoadZ = mouseZ % plan.step() >= PlotPlan.PLOT;
        }

        int chosen = ui.accent().base(), merged = Theme.mix(chosen, 0xFF000000, 0.24F);
        // Roads reach below the round corners of the plots.
        float below = 6;
        for (int z = 0; z < PlotPlan.SIZE; z++) {
            for (int x = 0; x < PlotPlan.SIZE; x++) {
                float left = board.x() + x * step, top = board.y() + z * step;
                String id = "plots/" + x + "/" + z;
                float east = ui.animate(id + "/east", plan.isMerged(x, z, true) ? 1 : 0, 18);
                float south = ui.animate(id + "/south", plan.isMerged(x, z, false) ? 1 : 0, 18);
                float crossing = ui.animate(id + "/crossing", plan.isCrossingMerged(x, z) ? 1 : 0, 18);
                if (crossing > 0) ui.rounded(new Rect(left + plot - 1, top + plot - 1, road + 2, road + 2), 0, Theme.withAlpha(merged, crossing));
                if (east > 0) ui.rounded(new Rect(left + plot - below, top, road + 2 * below, plot), 0, Theme.withAlpha(merged, east));
                if (south > 0) ui.rounded(new Rect(left, top + plot - below, plot, road + 2 * below), 0, Theme.withAlpha(merged, south));
            }
        }
        for (int z = 0; z < PlotPlan.SIZE; z++) {
            for (int x = 0; x < PlotPlan.SIZE; x++) {
                Rect tile = new Rect(board.x() + x * step, board.y() + z * step, plot, plot);
                String id = "plots/" + x + "/" + z;
                boolean hovered = x == hoverX && z == hoverZ;
                float on = ui.animate(id, plan.has(x, z) ? 1 : 0, 18);
                float hover = ui.animate(id + "/hover", hovered && !overRoadX && !overRoadZ ? 1 : 0, 18);
                if (on < 1) ui.rounded(tile, 5, Theme.withAlpha(Theme.mix(0x16FFFFFF, 0x34FFFFFF, hover), 1 - on));
                if (on > 0) ui.rounded(tile, 5, Theme.withAlpha(Theme.mix(chosen, Theme.WHITE, hover * 0.14F), on));
                if (hovered && overRoadX != overRoadZ && plan.isRoadBetween(x, z, overRoadX)) {
                    Rect between = overRoadX ? new Rect(tile.right(), tile.y(), road, plot) : new Rect(tile.x(), tile.bottom(), plot, road);
                    boolean joined = plan.isMerged(x, z, overRoadX);
                    ui.rounded(between, 0, 0x38FFFFFF);
                    ui.icon(joined ? Icon.MINUS : Icon.PLUS, between.centerX(), between.centerY(), Math.min(16, road), Theme.WHITE);
                    ui.tooltip(id + "/road", between, Ui.t(joined ? "plots.split" : "plots.join"));
                }
            }
        }
        PlotPlan.Area area = plan.area();
        if (area != null) renderMeasures(ui, new Rect(board.x() + area.x() * block, board.y() + area.z() * block, area.width() * block, area.length() * block), area);
    }

    /** Lines with the size in blocks above and to the left of the chosen plots. */
    private static void renderMeasures(Ui ui, Rect shape, PlotPlan.Area area) {
        int color = 0xB0FFFFFF;
        float y = shape.y() - 9, x = shape.x() - 18;
        String width = String.valueOf(area.width()), length = String.valueOf(area.length());
        float gap = ui.textWidth(width, TextStyle.LABEL) / 2 + 5;
        ui.rounded(new Rect(shape.x(), y, shape.w() / 2 - gap, 1), 0, color);
        ui.rounded(new Rect(shape.centerX() + gap, y, shape.w() / 2 - gap, 1), 0, color);
        ui.rounded(new Rect(shape.x(), y - 3, 1, 7), 0, color);
        ui.rounded(new Rect(shape.right() - 1, y - 3, 1, 7), 0, color);
        ui.textCentered(width, TextStyle.LABEL, shape.centerX(), y, 60, Theme.WHITE);
        ui.rounded(new Rect(x, shape.y(), 1, shape.h() / 2 - 10), 0, color);
        ui.rounded(new Rect(x, shape.centerY() + 10, 1, shape.h() / 2 - 10), 0, color);
        ui.rounded(new Rect(x - 3, shape.y(), 7, 1), 0, color);
        ui.rounded(new Rect(x - 3, shape.bottom() - 1, 7, 1), 0, color);
        ui.textCentered(length, TextStyle.LABEL, x, shape.centerY(), 60, Theme.WHITE);
    }

    /** Plots are painted with the mouse, a click on a road between two of them separates or joins them. */
    private void use(PlotPlan plan, Ui.Pointer pointer, float x, float z) {
        int step = plan.step(), plotX = (int) (x / step), plotZ = (int) (z / step);
        boolean roadX = x % step >= PlotPlan.PLOT, roadZ = z % step >= PlotPlan.PLOT;
        if (pointer.pressed()) {
            painting = roadX || roadZ ? null : !plan.has(plotX, plotZ);
            paintedX = x;
            paintedZ = z;
        }
        if (pointer.clicked() && roadX != roadZ) plan.toggleRoad(plotX, plotZ, roadX);
        if (painting == null) return;
        // A quick movement skips no plot.
        int points = 1 + (int) (Math.max(Math.abs(x - paintedX), Math.abs(z - paintedZ)) / 8);
        for (int i = 1; i <= points; i++) paint(plan, paintedX + (x - paintedX) * i / points, paintedZ + (z - paintedZ) * i / points);
        paintedX = x;
        paintedZ = z;
        if (pointer.dropped()) painting = null;
    }

    private void paint(PlotPlan plan, float x, float z) {
        int length = plan.boardLength(), step = plan.step();
        if (x < 0 || z < 0 || x >= length || z >= length || x % step >= PlotPlan.PLOT || z % step >= PlotPlan.PLOT) return;
        plan.set((int) (x / step), (int) (z / step), painting);
    }

    // ---- Settings --------------------------------------------------------------------------------------------

    private void renderPanel(Ui ui, Rect panel, PlotPlan plan, Citybuild found, PlotEdge edge) {
        float x = panel.x(), y = panel.y(), width = panel.w();
        ui.text(Ui.t("plots.citybuild"), TextStyle.LABEL, x + 2, y + 7, Theme.TEXT);
        ui.textRight(Ui.t("plots.road", plan.citybuild().roadWidth), TextStyle.CAPTION, panel.right() - 2, y + 7, Theme.TEXT_SECONDARY);
        String[] names = Arrays.stream(Citybuild.values()).map(Enum::name).toArray(String[]::new);
        plan.setCitybuild(Citybuild.values()[ui.segmented("plots/citybuild", new Rect(x, y + 20, width, 30), names, plan.citybuild().ordinal())]);
        ui.rounded(new Rect(x + 2, y + 60, 7, 7), 3.5F, found == null ? Theme.TEXT_SECONDARY : found == plan.citybuild() ? Theme.GOOD : Theme.WARNING);
        ui.textFit(found == null ? Ui.t("plots.not_found") : Ui.t("plots.found", found.name()), TextStyle.CAPTION, x + 15, y + 64, width - 17, Theme.TEXT_SECONDARY);
        y += 80;

        // Looks at the world of the server, so somebody has to be there.
        if (host.isCapturingPlot()) {
            if (ui.actionButton("plots/capture", new Rect(x, y, width, 32), Icon.CLOSE, Ui.t("capture.cancel"), true)) host.cancelPlotCapture();
        } else if (ui.actionButton("plots/capture", new Rect(x, y, width, 32), Icon.PENCIL, Ui.t("capture.button"), host.groundHeight() != null)) {
            overlay.replaceSchematic(host, () -> host.capturePlot(found == null ? plan.citybuild() : found));
        }
        y += 44;

        boolean scanning = host.plotScans().isScanning();
        ui.rounded(new Rect(x + 2, y + 12, 7, 7), 3.5F, edge == null ? Theme.WARNING : Theme.GOOD);
        ui.textFit(Ui.t(edge == null ? "plots.edge_unknown" : "plots.edge_known"), TextStyle.CAPTION, x + 15, y + 16, width - CONTROL_WIDTH - 23, Theme.TEXT_SECONDARY);
        Rect scan = new Rect(panel.right() - CONTROL_WIDTH, y, CONTROL_WIDTH, 32);
        if (ui.actionButton("plots/scan", scan, Icon.EYE, Ui.t(scanning ? "plots.scanning" : "plots.scan"), !scanning)) askForScan(found == null ? plan.citybuild() : found);
        y += 42;

        boolean empty = plan.area() == null;
        float half = (width - 8) / 2;
        if (ui.actionButton("plots/rotate", new Rect(x, y, half, 32), Icon.ROTATE, Ui.t("plots.rotate"), !empty)) plan.rotate();
        if (ui.actionButton("plots/clear", new Rect(x + half + 8, y, half, 32), Icon.TRASH, Ui.t("plots.clear"), !empty)) plan.clear();
        y += 50;

        PlotPlan.Floor[] floors = PlotPlan.Floor.values();
        int floor = option(ui, "floor", x, y, width, Ui.t("plots.floor." + plan.floor.name().toLowerCase(Locale.ROOT)));
        plan.floor = floors[Math.floorMod(plan.floor.ordinal() + floor, floors.length)];
        String layers = plan.isWhole() ? Ui.t("plots.whole") : Ui.t("plots.blocks", PlotPlan.HEIGHTS.get(plan.height));
        int height = option(ui, "height", x, y + ROW, width, layers);
        plan.height = Math.clamp(plan.height + height, 0, PlotPlan.HEIGHTS.size() - 1);
        PlotPlan.Surroundings[] around = PlotPlan.Surroundings.values();
        int surroundings = option(ui, "around", x, y + 2 * ROW, width,
                Ui.t("plots.around." + (edge == null ? "unknown" : plan.surroundings.name().toLowerCase(Locale.ROOT))));
        if (edge != null) plan.surroundings = around[Math.floorMod(plan.surroundings.ordinal() + surroundings, around.length)];
        y += 3 * ROW + 4;
        ui.text(Ui.t("plots.ground"), TextStyle.BODY, x + 2, y + 12, Theme.TEXT);
        ui.textRight("Y " + plan.ground(), TextStyle.LABEL, panel.right() - 38, y + 12, Theme.TEXT);
        Integer below = host.groundHeight();
        if (ui.quietButton("plots/here", new Rect(panel.right() - 30, y - 3, 30, 30), Icon.TARGET, Ui.t("plots.here"), Theme.TEXT_SECONDARY, below != null)) {
            plan.setGround(below);
        }
        plan.setGround(ui.slider("plots/ground", new Rect(x, y + 28, width, 24), plan.ground(), PlotPlan.LOWEST, PlotPlan.HIGHEST));
        ui.paragraph(Ui.t("plots.range", plan.bottom(edge), plan.top()), TextStyle.CAPTION, x + 2, y + 66, width - 4, Theme.TEXT_SECONDARY);

        PlotPlan.Area area = plan.area();
        String summary = area == null ? Ui.t("plots.empty") : Ui.t("plots.summary", area.width(), area.length(), SchematicTile.number(plan.surface()));
        ui.textCentered(summary, TextStyle.CAPTION, panel.centerX(), panel.bottom() - 60, width, Theme.TEXT_SECONDARY);
        Rect button = new Rect(x, panel.bottom() - 46, width, 46);
        if (ui.mainButton("plots/create", button, Ui.t("plots.create"), area != null)) askForName(plan, area, edge);
    }

    private static int option(Ui ui, String id, float x, float y, float width, String value) {
        ui.textFit(Ui.t("plots." + id), TextStyle.BODY, x + 2, y + 15, width - CONTROL_WIDTH - 8, Theme.TEXT);
        return ui.selector("plots/" + id, new Rect(x + width - CONTROL_WIDTH, y, CONTROL_WIDTH, 30), value);
    }

    // ---- Looking at real plots --------------------------------------------------------------------------------

    private void askForScan(Citybuild citybuild) {
        String text = Ui.t("plots.scan_text", citybuild.name());
        overlay.show(new Overlay.Dialog(Ui.t("plots.scan_title", citybuild.name()), text, Ui.t("plots.scan_confirm"), false, null, entered -> {
            host.scanPlots(citybuild, outcome -> {
                if (outcome == PlotScans.Outcome.DONE) host.plots().setCitybuild(citybuild);
                overlay.notice(Ui.t("plots.scan." + outcome.name().toLowerCase(Locale.ROOT), citybuild.name()), outcome == PlotScans.Outcome.DONE);
            });
            return null;
        }));
    }

    // ---- Creating the schematic ------------------------------------------------------------------------------

    private void askForName(PlotPlan plan, PlotPlan.Area area, PlotEdge edge) {
        TextField name = new TextField(100);
        String folder = host.library().plotFolder();
        String title = "Plot " + plan.citybuild().name() + " " + area.width() + "x" + area.length(), free = title;
        for (int i = 2; host.library().checkNewName(free, folder) == SchematicLibrary.Problem.EXISTS; i++) free = title + " " + i;
        name.set(free);
        overlay.show(new Overlay.Dialog(Ui.t("plots.name_title"), Ui.t("plots.name_text"), Ui.t("plots.name_confirm"), false, name, entered -> {
            SchematicLibrary.Problem problem = host.library().checkNewName(entered, folder);
            if (problem != null) return LibraryPage.describe(problem);
            host.library().save(plan.create(host.playerName(), edge), entered.strip(), folder, null, this::finished);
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
        overlay.notice(Ui.t("plots.created", saved.title(), saved.folder()), true);
        openEditor.accept(saved);
    }
}
