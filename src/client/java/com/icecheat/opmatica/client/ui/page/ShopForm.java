package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.market.MarketShop;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;


/** Creates a shop. Keeps its content until the shop was saved. */
final class ShopForm {
    private static final int MAX_SWARP = 64;

    private final HubHost host;
    private final Runnable created;
    private final MapPicker picker;
    private final TextField name = new TextField(32);
    private final TextField swarp = new TextField(MAX_SWARP);
    private final TextField description = new TextField(240);
    private String problem;
    /** What the form contained when the problem was found. It is hidden as soon as something changes. */
    private String checked;
    private boolean saving;

    ShopForm(HubHost host, Runnable created) {
        this.host = host;
        this.created = created;
        picker = new MapPicker(host, "market/shop");
    }

    float render(Ui ui, Rect area) {
        MarketForm.Columns columns = MarketForm.columns(area);
        float left = picker.render(ui, Ui.t("market.shop_form.icon"), area.x(), area.y(), columns.leftWidth());
        float x = columns.rightX(), width = columns.rightWidth();
        float y = columns.beside() ? area.y() : area.y() + left + 20;
        MarketForm.field(ui, "market/shop/name", Ui.t("market.shop_form.name"), x, y, width, name, Ui.t("market.shop_form.name_hint"));
        y += MarketForm.ROW;
        MarketForm.field(ui, "market/shop/swarp", "SWarp", x, y, width, swarp, Ui.t("market.form.swarp_hint"));
        y += MarketForm.ROW;
        MarketForm.field(ui, "market/shop/description", Ui.t("market.shop_form.description"), x, y, width, description,
                Ui.t("market.shop_form.optional"));
        y += MarketForm.ROW;
        y += ui.paragraph(Ui.t("market.shop_form.hint"), TextStyle.CAPTION, x + 2, y + 4, width - 4, Theme.TEXT_SECONDARY) + 12;
        y += MarketForm.submit(ui, "market/shop/save", Ui.t(saving ? "market.form.saving" : "market.shop_form.create"),
                content().equals(checked) ? problem : null,
                !saving, x, y, width, this::save);
        return Math.max(area.y() + left, y) - area.y();
    }

    private String content() {
        return String.join("\n", name.text(), swarp.text(), description.text(), String.valueOf(picker.chosen().size()));
    }

    private void save() {
        checked = content();
        String target = MarketShop.normalizeSwarp(swarp.text());
        if (name.text().strip().length() < 2) problem = Ui.t("market.shop_form.missing_name");
        else if (target.isEmpty()) problem = Ui.t("market.shop_form.missing_swarp");
        else if (target.length() > MAX_SWARP) problem = Ui.t("market.form.long_swarp");
        else {
            problem = null;
            saving = true;
            host.market().createShop(name.text().strip(), target, description.text().strip(), picker.chosen(), picker.layout(), failure -> {
                saving = false;
                problem = failure;
                if (failure != null) return;
                picker.clear();
                name.set("");
                swarp.set("");
                description.set("");
                created.run();
            });
        }
    }
}
