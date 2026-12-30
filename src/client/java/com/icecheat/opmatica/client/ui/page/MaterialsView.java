package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Placements.Material;
import com.icecheat.opmatica.client.ui.Placements.Pace;
import com.icecheat.opmatica.client.ui.Placements.Placed;
import com.icecheat.opmatica.client.ui.Placements.Progress;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.util.List;

/** The complete material list of one placement with its progress. */
public final class MaterialsView {
    private static final float ROW = 46;

    private final HubHost host;
    private boolean showsAll;

    MaterialsView(HubHost host) { this.host = host; }

    /** Returns the used height. */
    float render(Ui ui, Rect area, Placed placed) {
        Progress progress = host.placements().progress(placed.id());
        float y = area.y() + 4;
        if (progress == null) {
            ui.textCentered(Ui.t("hud.counting"), TextStyle.BODY, area.centerX(), y + 60, area.w(), Theme.TEXT_SECONDARY);
            return 120;
        }

        Pace pace = progress.pace();
        float hints = (progress.partly() ? 20 : 0) + (pace != null ? 48 : 0);
        Rect summary = new Rect(area.x(), y, area.w(), 80 + hints);
        ui.card(summary);
        float x = summary.x() + 18, right = summary.right() - 18;
        String percent = progress.percent() + " %";
        float percentWidth = ui.textWidth(percent, TextStyle.TITLE);
        ui.text(percent, TextStyle.TITLE, right - percentWidth, y + 26, progress.done() ? Theme.GOOD : ui.accent().light());
        ui.textFit(blocks(progress), TextStyle.HEADLINE, x, y + 26, right - percentWidth - x - 12, Theme.TEXT);
        bar(ui, "progress", new Rect(x, y + 50, right - x, 8), progress.part(), progress.done());
        if (progress.partly()) ui.textFit(Ui.t("hud.partly"), TextStyle.CAPTION, x, y + 79, right - x, Theme.TEXT_SECONDARY);
        if (pace != null) {
            float width = (right - x) / 3, line = summary.bottom() - 36;
            boolean open = !progress.done() && pace.left() >= 0;
            number(ui, x, line, width, "stats.time", duration(pace.seconds()));
            number(ui, x + width, line, width, "stats.speed", SchematicTile.number(pace.perHour()));
            number(ui, x + 2 * width, line, width, "stats.left", open ? duration(pace.left()) : "–");
        }
        y = summary.bottom() + 14;

        String[] labels = {Ui.t("materials.missing"), Ui.t("materials.all")};
        showsAll = ui.segmented("materials/filter", new Rect(area.x(), y, Math.min(250, area.w() * 0.45F), 34), labels, showsAll ? 1 : 0) == 1;
        String label = Ui.t("materials.in_hud");
        float toggleX = area.right() - Ui.TOGGLE_WIDTH;
        ui.textRight(label, TextStyle.BODY, toggleX - 10, y + 17, Theme.TEXT);
        if (ui.toggle("materials/hud", toggleX, y + 17 - Ui.TOGGLE_HEIGHT / 2, HudSettings.materials())) {
            HudSettings.setMaterials(!HudSettings.materials());
            host.saveConfig();
        }
        y += 48;

        List<Material> materials = showsAll ? progress.materials() : progress.materials().stream().filter(Material::isWanted).toList();
        if (materials.isEmpty()) {
            // The rest may be left out by the player.
            boolean done = progress.done();
            ui.icon(done ? Icon.CHECK : Icon.EYE_OFF, area.centerX(), y + 50, 40, done ? Theme.GOOD : 0xFF4C4C52);
            ui.textCentered(Ui.t(done ? "hud.done" : "materials.rest_ignored"), TextStyle.HEADLINE, area.centerX(), y + 92, area.w(), Theme.TEXT);
            return y + 120 - area.y();
        }
        Rect card = new Rect(area.x(), y, area.w(), materials.size() * ROW);
        ui.card(card);
        for (int i = 0; i < materials.size(); i++) {
            Rect row = new Rect(card.x(), y + i * ROW, card.w(), ROW);
            if (ui.visible(row)) row(ui, row, placed, materials.get(i), i > 0);
        }
        return card.bottom() - area.y();
    }

    private static void number(Ui ui, float x, float y, float width, String label, String value) {
        ui.textFit(value, TextStyle.HEADLINE, x, y, width - 8, Theme.TEXT);
        ui.textFit(Ui.t(label), TextStyle.CAPTION, x, y + 18, width - 8, Theme.TEXT_SECONDARY);
    }

    /** Hours and minutes, and only hours when there are many. */
    public static String duration(long seconds) {
        long minutes = Math.max(1, Math.round(seconds / 60.0)), hours = minutes / 60;
        return hours == 0 ? Ui.t("stats.minutes", minutes) : hours >= 100 ? Ui.t("stats.hours", SchematicTile.number(hours))
                : Ui.t("stats.hours_minutes", hours, minutes % 60);
    }

    /** The missing items as text, one per line. */
    String copy(Placed placed) {
        Progress progress = host.placements().progress(placed.id());
        if (progress == null) return null;
        StringBuilder text = new StringBuilder(placed.name());
        for (Material material : progress.materials()) if (material.isWanted()) text.append('\n').append(material.name()).append(": ").append(stacks(material));
        return text.toString();
    }

    private void row(Ui ui, Rect row, Placed placed, Material material, boolean line) {
        float x = row.x() + 18, right = row.right() - 18;
        if (line) ui.line(x, row.y(), right - x);
        if (material.missing() > 0) {
            if (ui.quietButton("material/" + material.stack().getItem(), new Rect(right - 26, row.centerY() - 16, 32, 32), material.ignored() ? Icon.EYE_OFF : Icon.EYE,
                    Ui.t(material.ignored() ? "materials.remember" : "materials.ignore"), Theme.TEXT_SECONDARY, true)) host.placements().ignore(placed.id(), material);
            right -= 38;
        }
        ui.item(material.stack(), x + 13, row.centerY(), 26);
        ui.setAlpha(material.ignored() && material.missing() > 0 ? 0.45F : 1);
        x += 40;
        float side = 150;
        ui.textFit(material.name(), TextStyle.LABEL, x, row.centerY() - 8, right - side - x - 12, Theme.TEXT);
        ui.textFit(Ui.t("materials.built", SchematicTile.number(material.total() - material.missing()), SchematicTile.number(material.total())),
                TextStyle.CAPTION, x, row.centerY() + 10, right - side - x - 12, Theme.TEXT_SECONDARY);
        if (material.missing() == 0) {
            ui.icon(Icon.CHECK, right - 9, row.centerY(), 18, Theme.GOOD);
            return;
        }
        ui.textRight(stacks(material), TextStyle.LABEL, right, row.centerY() - 8, Theme.TEXT);
        ui.textRight(Ui.t("materials.carried", SchematicTile.number(material.carried())), TextStyle.CAPTION, right, row.centerY() + 10, color(material));
        ui.setAlpha(1);
    }

    /** The missing amount, and how many stacks that is. */
    private static String stacks(Material material) {
        int size = material.stack().getMaxCount(), full = material.missing() / size, rest = material.missing() % size;
        String amount = SchematicTile.number(material.missing());
        if (size == 1 || full == 0) return amount;
        return amount + "  (" + SchematicTile.number(full) + " × " + size + (rest == 0 ? "" : " + " + rest) + ")";
    }

    /** Green when enough is in the inventory. */
    public static int color(Material material) {
        return material.carried() >= material.missing() ? Theme.GOOD : material.carried() > 0 ? Theme.WARNING : Theme.TEXT_SECONDARY;
    }

    static String blocks(Progress progress) {
        return Ui.t("hud.blocks", SchematicTile.number(progress.built()), SchematicTile.number(progress.total()));
    }

    static void bar(Ui ui, String id, Rect bar, float value, boolean done) {
        float radius = bar.h() / 2;
        ui.rounded(bar, radius, Theme.CONTROL_HOVER);
        float part = ui.animate(id, value, 10);
        // A short bar still needs room for its round ends.
        if (part > 0) {
            Rect filled = new Rect(bar.x(), bar.y(), Math.max(bar.h(), bar.w() * part), bar.h());
            if (done) ui.rounded(filled, radius, Theme.GOOD);
            else ui.gradient(filled, radius, ui.accent().base(), ui.accent().light());
        }
    }
}
