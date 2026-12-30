package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.market.MarketShop;
import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.market.PlotName;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.item.ItemStack;

import java.util.Arrays;
import java.util.List;

/** Creates an offer. Keeps its content until the offer was published. */
final class OfferForm {
    private static final int MAX_SWARP = 64;

    private final HubHost host;
    private final Runnable created;
    private final MapPicker picker;
    private final TextField title = new TextField(80);
    private final TextField price = new TextField(MarketForm.PRICE_LENGTH);
    private final TextField quantity = new TextField(7);
    private final TextField swarp = new TextField(MAX_SWARP);
    private final TextField plotOwner = new TextField(MAX_SWARP);
    /** Name that was filled in from the maps. It follows them until the player writes an own one. */
    private String suggestedTitle = "";
    private int category;
    private int duration;
    private boolean perMap;
    private String shopId;
    private String problem;
    /** What the form contained when the problem was found. It is hidden as soon as something changes. */
    private String checked;
    private boolean saving;

    OfferForm(HubHost host, Runnable created) {
        this.host = host;
        this.created = created;
        picker = new MapPicker(host, "market/offer");
    }

    void chooseShop(MarketShop shop) { shopId = shop.id(); }

    float render(Ui ui, Rect area) {
        MarketForm.Columns columns = MarketForm.columns(area);
        float left = picker.render(ui, Ui.t("market.form.bundle"), area.x(), area.y(), columns.leftWidth());
        updateTitle();
        float top = columns.beside() ? area.y() : area.y() + left + 20;
        float bottom = renderFields(ui, columns.rightX(), top, columns.rightWidth());
        return Math.max(area.y() + left, bottom) - area.y();
    }

    private void updateTitle() {
        List<ItemStack> maps = picker.chosen();
        String suggestion = maps.isEmpty() ? "" : maps.size() == 1 ? maps.getFirst().getName().getString()
                : Ui.t("market.form.bundle_title", maps.size());
        if (suggestion.equals(suggestedTitle)) return;
        if (title.text().isBlank() || title.text().equals(suggestedTitle)) title.set(suggestion);
        // The field may shorten the name.
        suggestedTitle = title.text().isBlank() || suggestion.startsWith(title.text()) ? title.text() : suggestion;
    }

    private float renderFields(Ui ui, float x, float y, float width) {
        MarketStore market = host.market();
        y = renderLeft(ui, market.usage(), x, y, width) + 14;
        float half = (width - 12) / 2;
        MarketForm.field(ui, "market/offer/title", Ui.t("market.form.title"), x, y, width, title, Ui.t("market.form.title_hint"));
        y += MarketForm.ROW;
        category = Math.floorMod(category + ui.selector("market/offer/category",
                MarketForm.labelled(ui, Ui.t("market.fact.category"), x, y, half),
                Ui.t("market.category." + MarketStore.CATEGORIES.get(category))), MarketStore.CATEGORIES.size());
        String[] days = Arrays.stream(MarketStore.DURATIONS).mapToObj(value -> Ui.t("market.form.days", value)).toArray(String[]::new);
        duration = Math.floorMod(duration + ui.selector("market/offer/duration",
                MarketForm.labelled(ui, Ui.t("market.form.duration"), x + half + 12, y, half), days[duration]), days.length);
        y += MarketForm.ROW;
        MarketForm.priceField(ui, "market/offer/price", Ui.t("market.form.price"), x, y, half, price, Ui.t("market.on_request"));
        MarketForm.field(ui, "market/offer/quantity", Ui.t("market.fact.quantity"), x + half + 12, y, half, quantity, "1");
        y += MarketForm.ROW;
        perMap = ui.segmented("market/offer/mode", MarketForm.labelled(ui, Ui.t("market.form.price_for"), x, y, width),
                new String[]{Ui.t("market.form.whole_bundle"), Ui.t("market.form.per_map")}, perMap ? 1 : 0) == 1;
        y += MarketForm.ROW;

        List<MarketShop> shops = market.shops();
        int shop = -1;
        for (int i = 0; i < shops.size(); i++) if (shops.get(i).id().equals(shopId)) shop = i;
        int step = ui.selector("market/offer/shop", MarketForm.labelled(ui, Ui.t("market.fact.shop"), x, y, width),
                shop < 0 ? Ui.t("market.form.no_shop") : shops.get(shop).name());
        shop = Math.floorMod(shop + 1 + step, shops.size() + 1) - 1;
        // While the list is loading, a shop that was chosen on its own page is not known yet.
        if (step != 0 || !market.areShopsLoading()) shopId = shop < 0 ? null : shops.get(shop).id();
        y += MarketForm.ROW;
        MarketShop chosen = shop < 0 ? null : shops.get(shop);
        if (chosen != null) {
            y += ui.paragraph(Ui.t("market.form.shop_swarp", chosen.swarp()), TextStyle.BODY, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY) + 12;
        } else {
            MarketForm.field(ui, "market/offer/swarp", "SWarp", x, y, half, swarp, Ui.t("market.form.swarp_hint"));
            MarketForm.field(ui, "market/offer/plot", Ui.t("market.form.plot"), x + half + 12, y, half, plotOwner, Ui.t("market.form.plot_hint"));
            y += MarketForm.ROW;
            y += ui.paragraph(Ui.t("market.form.place_hint"), TextStyle.CAPTION, x + 2, y + 4, width - 4, Theme.TEXT_SECONDARY) + 12;
        }
        String blocked = market.game().uploadProblem();
        y += MarketForm.submit(ui, "market/offer/save", Ui.t(saving ? "market.form.saving" : "market.form.publish"),
                blocked != null ? blocked : content().equals(checked) ? problem : null, blocked == null && !saving, x, y, width, () -> save(chosen));
        return y;
    }

    /** How many offers the player can still publish. Offers of a shop have their own limit. */
    private float renderLeft(Ui ui, MarketStore.Usage usage, float x, float y, float width) {
        Rect card = new Rect(x, y, width, 54);
        ui.card(card);
        boolean withShop = shopId != null;
        int left = usage == null ? 0 : withShop ? usage.shopLeft() : usage.ownLeft();
        String title = usage == null ? Ui.t("market.left.unknown") : Ui.t(withShop
                ? left == 1 ? "market.left.month_one" : "market.left.month" : left == 1 ? "market.left.week_one" : "market.left.week", left);
        String detail = usage == null ? Ui.t("market.left.wait") : withShop ? Ui.t("market.usage.shop", usage.shop(), usage.shopLimit())
                : Ui.t("market.usage.own", usage.own(), usage.ownLimit());
        ui.textFit(title, TextStyle.LABEL, x + 14, y + 19, width - 28, usage != null && left == 0 ? Theme.WARNING : Theme.TEXT);
        ui.textFit(detail, TextStyle.CAPTION, x + 14, y + 37, width - 28, Theme.TEXT_SECONDARY);
        return card.bottom();
    }

    private String content() {
        return String.join("\n", title.text(), price.text(), quantity.text(), swarp.text(), plotOwner.text(), String.valueOf(shopId),
                String.valueOf(category), String.valueOf(picker.chosen().size()));
    }

    private void save(MarketShop shop) {
        checked = content();
        long amount = MarketForm.price(price, 0);
        long stock = MarketForm.number(quantity, 1, MarketStore.MAX_QUANTITY, 1);
        String swarpName = swarp.text().strip();
        String target = shop == null ? MarketShop.normalizeSwarp(swarpName) : "";
        String owner = shop == null ? PlotName.clean(plotOwner.text()) : "";
        if (picker.chosen().isEmpty()) problem = Ui.t("market.form.missing_maps");
        else if (title.text().isBlank()) problem = Ui.t("market.form.missing_title");
        else if (amount < 0) problem = Ui.t("market.form.bad_price");
        else if (stock < 0) problem = Ui.t("market.form.bad_quantity");
        else if (shop == null && (swarpName.contains(",") || swarpName.contains(";"))) problem = Ui.t("market.form.one_swarp");
        else if (target.length() > MAX_SWARP) problem = Ui.t("market.form.long_swarp");
        else if (shop == null && target.isEmpty() && owner.isEmpty()) problem = Ui.t("market.refused.missing_location");
        else {
            problem = null;
            saving = true;
            host.market().create(new MarketStore.Draft(title.text().strip(), picker.chosen(), picker.layout(),
                    MarketStore.CATEGORIES.get(category), MarketStore.DURATIONS[duration], amount, perMap, (int) stock, shop, target, owner),
                    failure -> {
                        saving = false;
                        problem = failure;
                        if (failure != null) return;
                        clear();
                        created.run();
                    });
        }
    }

    /** The place, the category and the duration are often the same for the next offer. */
    private void clear() {
        picker.clear();
        title.set("");
        price.set("");
        quantity.set("");
        suggestedTitle = "";
    }
}
