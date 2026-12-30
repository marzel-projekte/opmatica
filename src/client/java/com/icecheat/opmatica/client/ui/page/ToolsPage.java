package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.easymarket.EasyPlaceMarket;
import com.icecheat.opmatica.client.easymarket.MarketCache;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Spray can, EasyPlace market and what is shown while building. */
public final class ToolsPage implements Page {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
    private static final float INSET = 20;

    private final HubHost host;
    private final HudSection hud;

    public ToolsPage(HubHost host) {
        this.host = host;
        hud = new HudSection(host);
    }

    @Override public String id() { return "tools"; }
    @Override public Icon icon() { return Icon.SPRAY_CAN; }

    @Override
    public float render(Ui ui, Rect area) {
        float y = area.y() + 4;
        y = sprayCan(ui, area, y) + 14;
        y = easyPlace(ui, area, y) + 28;
        y = hud.render(ui, area, y);
        return y - area.y();
    }

    private float sprayCan(Ui ui, Rect area, float y) {
        List<String> colors = SprayCanHandler.COLOR_LIST;
        float inner = area.w() - 2 * INSET;
        int columns = inner >= colors.size() * 38 ? colors.size() : colors.size() / 2;
        int rows = colors.size() / columns;
        SprayCanHandler.SprayMode[] modes = SprayCanHandler.SprayMode.values();
        boolean painting = SprayCanHandler.getSprayMode() == SprayCanHandler.SprayMode.PAINT;
        Rect card = new Rect(area.x(), y, area.w(), painting ? 158 + rows * 42 : 124);
        ui.card(card);
        float x = card.x() + INSET;
        if (header(ui, "tools/spray", card, Ui.t("spray.title"), Ui.t("spray.text"), SprayCanHandler.isEnabled())) {
            SprayCanHandler.setEnabled(!SprayCanHandler.isEnabled());
            host.saveConfig();
        }

        float line = card.y() + 72;
        ui.line(x, line, inner);
        ui.text(Ui.t("spray.mode"), TextStyle.BODY, x, line + 26, Theme.TEXT);
        String[] labels = {Ui.t("spray.mode.schematic"), Ui.t("spray.mode.paint")};
        int mode = SprayCanHandler.getSprayMode().ordinal();
        int chosen = ui.segmented("tools/mode", new Rect(card.right() - INSET - Math.min(inner * 0.66F, 260), line + 10, Math.min(inner * 0.66F, 260), 32), labels, mode);
        if (chosen != mode) {
            SprayCanHandler.setSprayMode(modes[chosen]);
            host.saveConfig();
        }

        if (!painting) return card.bottom();

        float colorTop = line + 64;
        String current = SprayCanHandler.getPaintColor();
        ui.text(Ui.t("spray.color", colorName(current)), TextStyle.LABEL, x, colorTop, Theme.TEXT_SECONDARY);
        float cell = Math.min(inner / columns, 46);
        for (int i = 0; i < colors.size(); i++) {
            String color = colors.get(i);
            float centerX = x + 15 + (i % columns) * cell;
            float centerY = colorTop + 34 + (float) (i / columns) * 42;
            int rgb = 0xFF000000 | DyeColor.byId(color, DyeColor.WHITE).getEntityColor();
            if (ui.swatch("tools/color/" + color, centerX, centerY, 26, rgb, color.equals(current))) {
                SprayCanHandler.setPaintColorInternal(color);
                host.saveConfig();
            }
        }
        return card.bottom();
    }

    private float easyPlace(Ui ui, Rect area, float y) {
        Rect card = new Rect(area.x(), y, area.w(), 182);
        ui.card(card);
        if (header(ui, "tools/easy", card, Ui.t("easy.title"), Ui.t("easy.text"), EasyPlaceMarket.isEnabled())) {
            EasyPlaceMarket.setEnabled(!EasyPlaceMarket.isEnabled());
            host.saveConfig();
        }
        float x = card.x() + INSET;
        ui.line(x, card.y() + 72, card.w() - 2 * INSET);
        Rect sneak = new Rect(card.x(), card.y() + 72, card.w(), 72);
        if (header(ui, "tools/sneak", sneak, Ui.t("sneak.title"), Ui.t("sneak.text"), EasyPlaceMarket.isSneakClick())) {
            EasyPlaceMarket.setSneakClick(!EasyPlaceMarket.isSneakClick());
            host.saveConfig();
        }
        ui.line(x, card.y() + 144, card.w() - 2 * INSET);
        MarketCache.keepFresh();
        String status;
        int dot;
        if (!MarketCache.isAllowed()) {
            status = Ui.t("easy.status_off");
            dot = Theme.WARNING;
        } else if (MarketCache.getLastError() != null) {
            status = Ui.t("easy.status_error", MarketCache.getLastError());
            dot = Theme.WARNING;
        } else if (!MarketCache.isReady()) {
            status = Ui.t("easy.status_loading");
            dot = Theme.WARNING;
        } else {
            status = Ui.t("easy.status_ready", MarketCache.getCacheSize(),
                    TIME.format(Instant.ofEpochMilli(MarketCache.getLastFetchMs())));
            dot = Theme.GOOD;
        }
        ui.rounded(new Rect(x, card.y() + 159, 8, 8), 4, dot);
        ui.textFit(status, TextStyle.CAPTION, x + 16, card.y() + 163, card.w() - 2 * INSET - 16, Theme.TEXT_SECONDARY);
        return card.bottom();
    }

    private static boolean header(Ui ui, String id, Rect card, String title, String text, boolean enabled) {
        float x = card.x() + INSET;
        float width = card.w() - 2 * INSET - Ui.TOGGLE_WIDTH - 20;
        ui.textFit(title, TextStyle.HEADLINE, x, card.y() + 22, width, Theme.TEXT);
        ui.paragraph(text, TextStyle.CAPTION, x, card.y() + 42, width, Theme.TEXT_SECONDARY);
        return ui.toggle(id, card.right() - INSET - Ui.TOGGLE_WIDTH, card.y() + 18, enabled);
    }

    private static String colorName(String color) {
        return Text.translatable("color.minecraft." + color).getString();
    }
}
