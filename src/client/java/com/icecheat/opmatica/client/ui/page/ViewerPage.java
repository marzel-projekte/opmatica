package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;

/** Shows a schematic from all sides, layer by layer and with its materials, without loading it into the world. */
public final class ViewerPage extends WorkspacePage {
    private final ScenePane pane = new ScenePane("viewer");

    public ViewerPage(HubHost host, Overlay overlay, LibraryPage library) {
        super(host, overlay, library);
    }

    @Override public String id() { return "viewer"; }
    @Override public Icon icon() { return Icon.EYE; }
    @Override boolean worksInside() { return true; }

    @Override
    public void header(HeaderBar bar) {
        super.header(bar);
        Workspace workspace = host.workspace();
        if (workspace.isReady() && bar.icon("viewer/timelapse", Icon.FILM, Ui.t("timelapse.title"), true)) host.openTimeLapse(workspace.info());
    }

    @Override
    float renderSchematic(Ui ui, Rect area, Workspace workspace) {
        Split split = split(area);
        pane.render(ui, split.pane(), workspace, null);

        Rect panel = split.panel();
        float x = panel.x(), y = panel.y(), width = panel.w();
        y += layerControls(ui, id(), x, y, width, workspace) + 18;

        BlockGrid grid = workspace.grid();
        long blocks = workspace.materials().stream().mapToLong(Workspace.Material::count).sum();
        ui.text(Ui.t("viewer.materials"), TextStyle.LABEL, x + 2, y, Theme.TEXT);
        ui.textRight(Ui.t("viewer.blocks", SchematicTile.number(blocks)), TextStyle.CAPTION, x + width - 2, y, Theme.TEXT_SECONDARY);
        ui.text(grid.width + " × " + grid.height + " × " + grid.length, TextStyle.CAPTION, x + 2, y + 17, Theme.TEXT_SECONDARY);
        y += 32;

        float buttons = panel.bottom() - 62;
        blockList(ui, "viewer/materials", new Rect(x, y, width, buttons - 12 - y), workspace, workspace.materials(), null);
        if (ui.button("viewer/load", new Rect(x, buttons, width, 36), Ui.t("library.load"), Ui.ButtonStyle.ACCENT)) {
            library.load(workspace.info());
        }
        ui.textCentered(Ui.t("viewer.hint"), TextStyle.CAPTION, x + width / 2, buttons + 52, width, Theme.TEXT_SECONDARY);
        return split.height();
    }
}
