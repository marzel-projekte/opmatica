package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.config.ConfigData.HudPlace;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.Placements.Material;
import com.icecheat.opmatica.client.ui.Placements.Progress;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.MaterialsView;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;

import java.util.List;

/** What is still missing, the largest amounts first. */
final class MaterialsCard extends HudCard {
    private static final float TOP = 25, ROW = 30, ICON = 24, NAME = PAD + ICON + 8;
    /** With less room than this the card looks for another place. */
    private static final int LEAST_ROWS = 3;

    private int first, shownRows;

    private Progress counted;
    private List<Material> missing = List.of();

    /** The same list for as long as the numbers stay the same. */
    private List<Material> missing(Build build) {
        if (build.progress() != counted) {
            counted = build.progress();
            missing = counted == null ? List.of() : counted.materials().stream().filter(Material::isWanted).toList();
        }
        return missing;
    }

    @Override boolean visible(Build build) { return HudSettings.materials() && !missing(build).isEmpty(); }

    /** As many rows as the player wants, but never more than there is room for. */
    @Override
    float height(Build build, float room) {
        int fitting = Math.max(1, (int) ((room - TOP - END) / ROW));
        return TOP + Math.min(fitting, Math.min(missing(build).size(), HudSettings.rows())) * ROW + END;
    }

    @Override float leastHeight(Build build) { return TOP + Math.min(LEAST_ROWS, missing(build).size()) * ROW + END; }

    private static int rows(float height) { return Math.round((height - TOP - END) / ROW); }

    @Override
    void render(HudCanvas canvas, Build build, float height) {
        List<Material> missing = missing(build);
        int rows = Math.min(rows(height), missing.size());
        first = Math.clamp(first, 0, missing.size() - rows);
        shownRows = rows;
        float right = WIDTH - PAD;
        String range = rows == missing.size() ? String.valueOf(rows) : first + 1 + "–" + (first + rows) + " / " + missing.size();
        canvas.textRight(range, right, 14, FAINT);
        canvas.textFit(Ui.t("hud.materials_title"), PAD, 14, right - canvas.width(range) - 8 - PAD, TEXT);
        for (int i = 0; i < rows; i++) row(canvas, missing.get(first + i), TOP + i * ROW, right);
    }

    private static void row(HudCanvas canvas, Material material, float y, float right) {
        canvas.item(material.stack(), PAD, y + 3, ICON);
        String amount = SchematicTile.number(material.missing()), carried = Ui.t("materials.carried", SchematicTile.number(material.carried()));
        canvas.textRight(amount, right, y + 9.5F, TEXT);
        canvas.textFit(material.name(), NAME, y + 9.5F, right - canvas.width(amount) - 6 - NAME, TEXT);
        if (material.carried() == 0) canvas.textRight(carried, right, y + 21.5F, FAINT);
        else canvas.signalRight(carried, right, y + 21.5F, MaterialsView.color(material));
        canvas.textFit(stacks(material), NAME, y + 21.5F, right - canvas.width(carried) - 6 - NAME, SUBTLE);
    }

    /** The missing amount in stacks, or how much is built when it is less than one stack. */
    private static String stacks(Material material) {
        int size = material.stack().getMaxCount(), full = material.missing() / size, rest = material.missing() % size;
        if (size == 1 || full == 0) return Ui.t("materials.built", SchematicTile.number(material.total() - material.missing()), SchematicTile.number(material.total()));
        return SchematicTile.number(full) + " × " + size + (rest == 0 ? "" : " + " + rest);
    }

    @Override
    boolean scroll(Build build, int step) {
        if (missing(build).size() <= shownRows) return false;
        first = Math.max(0, first + step);
        return true;
    }

    @Override HudSettings.Spot spot() { return HudSettings.materialsSpot(); }
    @Override HudPlace place() { return HudSettings.materialsPlace(); }
    @Override void moveTo(HudPlace place) { HudSettings.setMaterialsPlace(place); }
}
