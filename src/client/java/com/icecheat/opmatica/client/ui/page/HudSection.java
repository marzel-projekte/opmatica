package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.util.Locale;

/** Settings of what is shown while building. */
final class HudSection {
    private static final float INSET = 20, ROW = 52;

    private final HubHost host;

    HudSection(HubHost host) { this.host = host; }

    /** Returns the bottom of the section. */
    float render(Ui ui, Rect area, float y) {
        ui.text(Ui.t("hud.title"), TextStyle.HEADLINE, area.x(), y, Theme.TEXT);
        Rect card = new Rect(area.x(), y + 18, area.w(), 9 * ROW);
        ui.card(card);

        if (toggle(ui, "hud/materials", row(ui, card, 0, "hud.materials"), card, HudSettings.materials())) {
            HudSettings.setMaterials(!HudSettings.materials());
            host.saveConfig();
        }
        int step = spot(ui, "hud/materials_spot", row(ui, card, 1, "hud.materials_spot"), card, HudSettings.materialsSpot(), HudSettings.materialsPlace() != null);
        if (step != 0) {
            HudSettings.setMaterialsSpot(HudSettings.materialsSpot().step(step));
            host.saveConfig();
        }
        step = stepper(ui, "hud/rows", row(ui, card, 2, "hud.rows"), card, String.valueOf(HudSettings.rows()),
                HudSettings.rows() > HudSettings.MIN_ROWS, HudSettings.rows() < HudSettings.MAX_ROWS);
        if (step != 0) {
            HudSettings.setRows(HudSettings.rows() + step);
            host.saveConfig();
        }
        if (toggle(ui, "hud/bar", row(ui, card, 3, "hud.bar"), card, HudSettings.bar())) {
            HudSettings.setBar(!HudSettings.bar());
            host.saveConfig();
        }
        step = spot(ui, "hud/bar_spot", row(ui, card, 4, "hud.bar_spot"), card, HudSettings.barSpot(), HudSettings.barPlace() != null);
        if (step != 0) {
            HudSettings.setBarSpot(HudSettings.barSpot().step(step));
            host.saveConfig();
        }
        step = stepper(ui, "hud/scale", row(ui, card, 5, "hud.scale"), card, HudSettings.scalePercent() + " %",
                HudSettings.scalePercent() > HudSettings.MIN_SCALE, HudSettings.scalePercent() < HudSettings.MAX_SCALE);
        if (step != 0) {
            HudSettings.setScalePercent(HudSettings.scalePercent() + step * HudSettings.SCALE_STEP);
            host.saveConfig();
        }
        step = stepper(ui, "hud/opacity", row(ui, card, 6, "hud.opacity"), card, HudSettings.opacityPercent() + " %",
                HudSettings.opacityPercent() > 0, HudSettings.opacityPercent() < 100);
        if (step != 0) {
            HudSettings.setOpacityPercent(HudSettings.opacityPercent() + step * HudSettings.OPACITY_STEP);
            host.saveConfig();
        }
        if (toggle(ui, "hud/match", row(ui, card, 7, "hud.match"), card, HudSettings.match())) {
            HudSettings.setMatch(!HudSettings.match());
            host.saveConfig();
        }
        if (toggle(ui, "hud/places", row(ui, card, 8, "hud.places"), card, HudSettings.places())) {
            HudSettings.setPlaces(!HudSettings.places());
            host.saveConfig();
        }
        ui.textFit(Ui.t("hud.help"), TextStyle.CAPTION, card.x() + INSET, card.bottom() + 16, card.w() - 2 * INSET, Theme.TEXT_SECONDARY);
        return card.bottom() + 24;
    }

    private static float row(Ui ui, Rect card, int index, String key) {
        float top = card.y() + index * ROW;
        if (index > 0) ui.line(card.x() + INSET, top, card.w() - 2 * INSET);
        ui.text(Ui.t(key), TextStyle.BODY, card.x() + INSET, top + ROW / 2, Theme.TEXT);
        return top + ROW / 2;
    }

    private static boolean toggle(Ui ui, String id, float center, Rect card, boolean value) {
        return ui.toggle(id, card.right() - INSET - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2, value);
    }

    private static int spot(Ui ui, String id, float center, Rect card, HudSettings.Spot spot, boolean moved) {
        return ui.selector(id, new Rect(card.right() - INSET - 210, center - 16, 210, 32), Ui.t("hud.spot." + (moved ? "moved" : spot.name().toLowerCase(Locale.ROOT))));
    }

    private static int stepper(Ui ui, String id, float center, Rect card, String value, boolean less, boolean more) {
        float right = card.right() - INSET;
        ui.textCentered(value, TextStyle.LABEL, right - 60, center, 56, Theme.TEXT);
        if (ui.iconButton(id + "/more", new Rect(right - 28, center - 14, 28, 28), Icon.PLUS, more)) return 1;
        return ui.iconButton(id + "/less", new Rect(right - 120, center - 14, 28, 28), Icon.MINUS, less) ? -1 : 0;
    }
}
