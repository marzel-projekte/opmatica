package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.living.WorldRules;
import com.icecheat.opmatica.client.living.WorldRules.Switch;
import com.icecheat.opmatica.client.living.WorldRules.Water;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** What may happen by itself inside a schematic. */
public final class WorldRulesScreen extends WindowScreen {
    private static final float INSET = 16;

    private final Screen parent;
    private final Water waterBefore = WorldRules.water();

    public WorldRulesScreen(Screen parent) {
        super(Text.translatable("opmatica.ui.creative.world.title"));
        this.parent = parent;
    }

    private static String text(String key) { return Ui.t("creative.world." + key); }

    @Override
    protected float content(Ui ui, Rect area) {
        float width = area.w() - 3 * INSET - Ui.TOGGLE_WIDTH, height = 0;
        for (Switch rule : Switch.values()) height += rowHeight(ui, rule, width);
        Rect card = new Rect(area.x(), area.y(), area.w(), height);
        ui.card(card);
        float x = card.x() + INSET, y = card.y();
        for (Switch rule : Switch.values()) {
            float row = rowHeight(ui, rule, width);
            if (y > card.y()) ui.line(x, y, card.w() - 2 * INSET);
            ui.textFit(text(rule.key()), TextStyle.LABEL, x, y + 20, width, Theme.TEXT);
            ui.paragraph(text(rule.key() + ".text"), TextStyle.CAPTION, x, y + 39, width, Theme.TEXT_SECONDARY);
            boolean on = WorldRules.has(rule);
            if (ui.toggle("rule/" + rule.key(), card.right() - INSET - Ui.TOGGLE_WIDTH, y + (row - Ui.TOGGLE_HEIGHT) / 2, on)) WorldRules.set(rule, !on);
            y += row;
        }
        return water(ui, new Rect(area.x(), y + 12, area.w(), 0));
    }

    private static float rowHeight(Ui ui, Switch rule, float width) {
        return 42 + ui.paragraphHeight(text(rule.key() + ".text"), TextStyle.CAPTION, width);
    }

    private static float water(Ui ui, Rect area) {
        float width = area.w() - 2 * INSET, textHeight = ui.paragraphHeight(text("water.text"), TextStyle.CAPTION, width);
        Rect card = new Rect(area.x(), area.y(), area.w(), 88 + textHeight);
        ui.card(card);
        float x = card.x() + INSET;
        ui.textFit(text("water"), TextStyle.LABEL, x, card.y() + 20, width, Theme.TEXT);
        ui.paragraph(text("water.text"), TextStyle.CAPTION, x, card.y() + 39, width, Theme.TEXT_SECONDARY);
        Water[] values = Water.values();
        String[] labels = new String[values.length];
        for (int i = 0; i < labels.length; i++) labels[i] = text("water." + values[i].key());
        int before = WorldRules.water().ordinal(), chosen = ui.segmented("rule/water", new Rect(x, card.bottom() - 46, width, 34), labels, before);
        if (chosen != before) WorldRules.setWater(values[chosen]);
        return card.bottom();
    }

    @Override
    protected void footer(Ui ui, Rect area) {
        float x = area.x();
        for (boolean on : new boolean[]{true, false}) {
            String key = on ? "all_on" : "all_off", label = text(key);
            Rect button = new Rect(x, area.y(), ui.buttonWidth(label), area.h());
            if (ui.button("rule/" + key, button, label, Ui.ButtonStyle.NEUTRAL)) WorldRules.setAll(on);
            x = button.right() + 8;
        }
        doneButton(ui, area, Ui.ButtonStyle.ACCENT);
    }

    /** The visit has ended, for example because the player was hurt. */
    @Override
    public void tick() {
        if (!CreativeMode.isActive()) client.setScreen(null);
    }

    @Override
    public void removed() {
        super.removed();
        CreativeMode.rulesChanged(waterBefore == Water.STILL && WorldRules.water() != Water.STILL);
    }

    @Override public void close() { client.setScreen(parent); }
}
