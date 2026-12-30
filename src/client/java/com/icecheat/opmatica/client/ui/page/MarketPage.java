package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.market.MarketOffer;
import com.icecheat.opmatica.client.market.MarketShop;
import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

/** The map market: offers of all players, the player's own shops, and the forms for new ones. */
public final class MarketPage implements Page {
    private enum Form { NONE, OFFER, SHOP }

    private static final float FACT_ROW = 34;
    private static final float TEXT_HEIGHT = 62;
    private static final float SHOP_ROW = 92;

    private final HubHost host;
    private final Overlay overlay;
    private final OfferForm offerForm;
    private final ShopForm shopForm;
    private final TextField offerSearch = new TextField(80);
    private final TextField shopSearch = new TextField(80);
    private final TextField price = new TextField(MarketForm.PRICE_LENGTH);
    private final TextField quantity = new TextField(7);
    private boolean inShops;
    private Form form = Form.NONE;
    private MarketShop shop;
    private MarketOffer offer;
    private boolean saving;

    public MarketPage(HubHost host, Overlay overlay) {
        this.host = host;
        this.overlay = overlay;
        offerForm = new OfferForm(host, () -> {
            form = Form.NONE;
            shop = null;
            offer = null;
            inShops = false;
            offerSearch.set("");
            overlay.notice(Ui.t("market.offer_created"), true);
        });
        shopForm = new ShopForm(host, () -> {
            form = Form.NONE;
            overlay.notice(Ui.t("market.shop_created"), true);
        });
    }

    @Override public String id() { return "market"; }
    @Override public Icon icon() { return Icon.MAP; }
    @Override public Online.Service service() { return Online.Service.MARKET; }

    @Override
    public String heading() {
        if (form == Form.OFFER) return Ui.t("market.create_offer");
        if (form == Form.SHOP) return Ui.t("market.create_shop");
        return offer != null ? offer.title() : shop != null ? shop.name() : title();
    }

    @Override
    public String view() {
        if (form != Form.NONE) return "market/form/" + form;
        if (offer != null) return "market/offer/" + offer.id();
        if (shop != null) return "market/shop/" + shop.id();
        return inShops ? "market/shops" : "market/" + host.market().category();
    }

    @Override
    public void reset() {
        form = Form.NONE;
        shop = null;
        offer = null;
        inShops = false;
    }

    @Override
    public float render(Ui ui, Rect area) {
        float y = area.y() + 2;
        if (form != Form.NONE) {
            Form shown = form;
            Rect content = new Rect(area.x(), y, area.w(), area.h() - 2);
            return 2 + (shown == Form.OFFER ? offerForm.render(ui, content) : shopForm.render(ui, content));
        }
        if (offer != null) {
            // The offer may have been changed or removed since it was opened.
            MarketOffer current = host.market().find(offer);
            if (current != null) return renderOffer(ui, area, offer = current);
            offer = null;
        }
        if (shop != null) return renderShop(ui, area, shop);
        return renderOverview(ui, area);
    }

    @Override
    public Runnable back() {
        if (form != Form.NONE) return () -> form = Form.NONE;
        if (offer != null) return () -> offer = null;
        return shop == null ? null : () -> {
            shop = null;
            inShops = true;
        };
    }

    @Override
    public void header(HeaderBar bar) {
        if (form != Form.NONE || offer != null) return;
        MarketStore market = host.market();
        boolean shops = inShops && shop == null;
        if (bar.button("market/create", Ui.t(shops ? "market.create_shop" : "market.create_offer"), Ui.ButtonStyle.ACCENT)) {
            if (shop != null) offerForm.chooseShop(shop);
            form = shops ? Form.SHOP : Form.OFFER;
        }
        MarketStore.OfferList list = shops ? null : shop != null ? market.offersOf(shop) : market.browse();
        boolean ready = shops ? !market.areShopsLoading() : !market.isRefreshing() && !list.isLoading();
        if (bar.icon("market/refresh", Icon.REFRESH, Ui.t("refresh"), ready)) {
            if (shops) market.reloadShops();
            else market.reload(list);
        }
    }

    // ---- Overview --------------------------------------------------------------------------------------------

    private float renderOverview(Ui ui, Rect area) {
        float y = area.y() + 4;
        boolean shops = inShops;
        float tabs = Math.min(250, area.w());
        boolean narrow = area.w() - tabs < 200;
        inShops = ui.segmented("market/tab", new Rect(area.x(), y, tabs, 34),
                new String[]{Ui.t("market.offers"), Ui.t("market.my_shops")}, inShops ? 1 : 0) == 1;
        if (narrow) y += 42;
        float searchX = narrow ? area.x() : area.x() + tabs + 10;
        ui.textField(shops ? "market/shops/search" : "market/search", new Rect(searchX, y, area.right() - searchX, 34), shops ? shopSearch : offerSearch,
                Icon.SEARCH, Ui.t(shops ? "market.shop_search" : "market.search"));
        y += 46;
        String problem = MarketAuth.getLastError();
        if (!MarketAuth.isLoggedIn() && !MarketAuth.isBusy() && problem != null) y += renderSignIn(ui, area, y, problem);
        return (shops ? renderShops(ui, area, y) : renderOffers(ui, area, y)) - area.y();
    }

    private float renderSignIn(Ui ui, Rect area, float y, String problem) {
        String retry = Ui.t("market.retry");
        float retryWidth = ui.buttonWidth(retry), textWidth = area.w() - retryWidth - 88;
        float textHeight = ui.paragraphHeight(problem, TextStyle.CAPTION, textWidth);
        Rect card = new Rect(area.x(), y, area.w(), textHeight + 44);
        ui.card(card);
        ui.icon(Icon.ALERT, card.x() + 28, card.centerY(), 22, Theme.WARNING);
        ui.textFit(Ui.t("account.signed_out"), TextStyle.LABEL, card.x() + 52, card.y() + 19, textWidth, Theme.TEXT);
        ui.paragraph(problem, TextStyle.CAPTION, card.x() + 52, card.y() + 37, textWidth, Theme.TEXT_SECONDARY);
        if (ui.button("market/retry", new Rect(card.right() - 16 - retryWidth, card.centerY() - 16, retryWidth, 32), retry,
                Ui.ButtonStyle.NEUTRAL)) host.signIn();
        return card.h() + 14;
    }

    private float renderOffers(Ui ui, Rect area, float y) {
        MarketStore market = host.market();
        MarketStore.OfferList list = market.browse();
        List<String> categories = Stream.concat(Stream.of(MarketStore.ALL), MarketStore.CATEGORIES.stream()).toList();
        String[] labels = categories.stream().map(value -> Ui.t("market.category." + value)).toArray(String[]::new);
        market.setCategory(categories.get(ui.segmented("market/category", new Rect(area.x(), y, Math.min(area.w(), 540), 32), labels,
                categories.indexOf(market.category()))));
        y += 50;

        boolean searching = !offerSearch.text().isBlank();
        String notice = market.isRefreshing() ? Ui.t("market.refreshing") : searching ? null
                : list.problem() != null && !list.offers().isEmpty() ? list.problem() : list.notice();
        if (notice != null) {
            y += ui.paragraph(notice, TextStyle.CAPTION, area.x(), y - 2, area.w(), Theme.TEXT_SECONDARY) + 12;
        }
        if (!searching) return renderList(ui, area, y, list, Ui.t("market.empty"));

        List<MarketOffer> found = market.search(offerSearch.text());
        y = found.isEmpty() ? empty(ui, area, y, Icon.SEARCH, Ui.t("market.nothing_found"), "") : tiles(ui, area, y, found);
        if (market.isComplete() || market.isRefreshing()) return y;
        String all = Ui.t("market.search_all");
        float width = ui.buttonWidth(all);
        ui.textCentered(Ui.t("market.search_part"), TextStyle.CAPTION, area.centerX(), y + 8, area.w(), Theme.TEXT_SECONDARY);
        if (ui.button("market/search_all", new Rect(area.centerX() - width / 2, y + 24, width, 34), all, Ui.ButtonStyle.NEUTRAL)) refreshAll();
        return y + 58;
    }

    private void refreshAll() {
        host.market().refreshAll(problem -> overlay.notice(problem == null ? Ui.t("market.refreshed") : problem, problem == null));
    }

    /** Offers with everything that can happen while they are loaded. Asks for more when the end comes into view. */
    private float renderList(Ui ui, Rect area, float y, MarketStore.OfferList list, String emptyText) {
        MarketStore market = host.market();
        if (list.offers().isEmpty() && !list.hasMore()) {
            if (list.isLoading()) return empty(ui, area, y, Icon.MAP, Ui.t("market.loading"), "");
            if (list.problem() == null) return empty(ui, area, y, Icon.MAP, emptyText, "");
            y = empty(ui, area, y, Icon.ALERT, Ui.t("market.failed"), list.problem());
            return retry(ui, area, y, () -> market.reload(list));
        }
        y = tiles(ui, area, y, list.offers());
        if (!list.hasMore()) return y;
        if (list.problem() != null) return retry(ui, area, y + 8, () -> market.loadMore(list));
        ui.textCentered(Ui.t("market.loading_more"), TextStyle.CAPTION, area.centerX(), y + 14, area.w(), Theme.TEXT_SECONDARY);
        if (ui.visible(new Rect(area.x(), y - 200, area.w(), 230))) market.loadMore(list);
        return y + 30;
    }

    static float empty(Ui ui, Rect area, float y, Icon icon, String title, String text) {
        ui.icon(icon, area.centerX(), y + 70, 56, 0xFF55555B);
        ui.textCentered(title, TextStyle.HEADLINE, area.centerX(), y + 126, area.w(), Theme.TEXT);
        float width = Math.min(460, area.w());
        if (text.isEmpty()) return y + 156;
        if (ui.textWidth(text, TextStyle.BODY) <= width) {
            ui.textCentered(text, TextStyle.BODY, area.centerX(), y + 152, width + 2, Theme.TEXT_SECONDARY);
            return y + 180;
        }
        return y + 160 + ui.paragraph(text, TextStyle.BODY, area.centerX() - width / 2, y + 152, width, Theme.TEXT_SECONDARY);
    }

    static float retry(Ui ui, Rect area, float y, Runnable action) {
        String label = Ui.t("market.try_again");
        float width = ui.buttonWidth(label);
        if (ui.button("market/again", new Rect(area.centerX() - width / 2, y, width, 34), label, Ui.ButtonStyle.NEUTRAL)) action.run();
        return y + 40;
    }

    private float tiles(Ui ui, Rect area, float y, List<MarketOffer> offers) {
        int columns = SchematicTile.columns(area.w());
        float width = SchematicTile.width(area.w(), columns), height = width + TEXT_HEIGHT + 10;
        for (int i = 0; i < offers.size(); i++) {
            Rect tile = new Rect(area.x() + i % columns * (width + SchematicTile.GAP), y + i / columns * height, width, width + TEXT_HEIGHT);
            MarketOffer shown = offers.get(i);
            if (!ui.visible(tile)) continue;
            if (tile(ui, tile, shown)) open(shown);
            if (!host.market().isOwn(shown)) continue;
            Rect menu = SchematicTile.menuButton(ui, "market/offer/" + shown.id(), tile, Ui.t("market.own.actions"));
            if (menu != null) overlay.showMenu(menu, List.of(
                    new Overlay.Action(Icon.PENCIL, Ui.t("market.own.edit"), () -> open(shown)),
                    new Overlay.Action(Icon.TRASH, Ui.t("market.own.delete"), true, () -> askToDelete(shown))));
        }
        return y + (offers.size() + columns - 1) / columns * height;
    }

    private boolean tile(Ui ui, Rect tile, MarketOffer offer) {
        String id = "market/offer/" + offer.id();
        Rect cover = new Rect(tile.x(), tile.y(), tile.w(), tile.w());
        MapBundle.render(ui, host, cover, offer.maps(), offer.layout(), Icon.MAP);
        float hover = ui.animate(id + "/hover", ui.hovered(tile) ? 1 : 0, 16);
        if (hover > 0) ui.rounded(cover, cover.w() / 16, Theme.withAlpha(0x1FFFFFFF, hover));
        if (host.market().isOwn(offer)) {
            ui.rounded(new Rect(cover.right() - 32, cover.y() + 8, 24, 24), 12, ui.accent().base());
            ui.icon(Icon.PERSON, cover.right() - 20, cover.y() + 20, 15, Theme.WHITE);
        }
        float x = tile.x() + 1, width = tile.w() - 2;
        ui.textFit(offer.title(), TextStyle.LABEL, x, cover.bottom() + 15, width, Theme.TEXT);
        ui.textFit(price(offer), TextStyle.CAPTION, x, cover.bottom() + 32, width, ui.accent().light());
        ui.textFit(offer.shopName().isEmpty() ? offer.seller() : offer.seller() + " · " + offer.shopName(), TextStyle.CAPTION, x,
                cover.bottom() + 48, width, Theme.TEXT_SECONDARY);
        return ui.clickable(id, tile, cover.w() / 16);
    }

    private static String price(MarketOffer offer) {
        if (offer.price() == 0) return Ui.t("market.on_request");
        String amount = money(offer.price());
        return offer.perMap() && offer.maps().size() > 1 ? Ui.t("market.price_per_map", amount) : amount;
    }

    static String money(long amount) { return SchematicTile.number(amount) + "$"; }

    // ---- One offer -------------------------------------------------------------------------------------------

    private void open(MarketOffer chosen) {
        offer = chosen;
        price.set(String.valueOf(chosen.price()));
        quantity.set(String.valueOf(chosen.quantity()));
    }

    private float renderOffer(Ui ui, Rect area, MarketOffer offer) {
        float y = area.y() + 2;
        float coverSize = Math.min(384, area.w() * 0.46F);
        MapBundle.render(ui, host, new Rect(area.x(), y, coverSize, coverSize), offer.maps(), offer.layout(), Icon.MAP);
        float left = y + coverSize;
        if (offer.maps().size() > 1) {
            left += 16;
            for (int i = 0; i < offer.maps().size(); i++) {
                ui.textFit(i + 1 + ". " + offer.maps().get(i).getName().getString(), TextStyle.CAPTION, area.x() + 2, left, coverSize - 4,
                        Theme.TEXT_SECONDARY);
                left += 18;
            }
        }

        float x = area.x() + coverSize + 26, width = area.right() - x;
        List<String[]> facts = facts(offer);
        Rect card = new Rect(x, y, width, facts.size() * FACT_ROW);
        ui.card(card);
        for (int i = 0; i < facts.size(); i++) {
            float center = card.y() + (i + 0.5F) * FACT_ROW;
            if (i > 0) ui.line(card.x() + 16, card.y() + i * FACT_ROW, card.w() - 32);
            String label = Ui.t("market.fact." + facts.get(i)[0]), value = facts.get(i)[1];
            ui.text(label, TextStyle.BODY, card.x() + 16, center, Theme.TEXT_SECONDARY);
            float space = card.w() - 44 - ui.textWidth(label, TextStyle.BODY);
            factValue(ui, host, value, facts.get(i).length > 2 ? facts.get(i)[2] : null, card.right() - 16, center, space);
        }
        float right = card.bottom();
        if (host.market().isOwn(offer)) right = renderOwn(ui, x, right + 24, width, offer);
        return Math.max(left, right) - area.y();
    }

    /** The right side of a row. With the id of a player their face stands in front of the name. */
    static void factValue(Ui ui, HubHost host, String value, String playerId, float right, float centerY, float space) {
        PixelImage head = playerId == null ? null : host.playerHead(playerId);
        if (head != null) space -= 26;
        float x = right - Math.min(space, ui.textWidth(value, TextStyle.LABEL));
        ui.textFit(value, TextStyle.LABEL, x, centerY, space + 1, Theme.TEXT);
        if (head != null) ui.face(head, new Rect(x - 26, centerY - 9, 18, 18), 5);
    }

    /** Name and value, and for players their id. */
    private static List<String[]> facts(MarketOffer offer) {
        List<String[]> facts = new ArrayList<>();
        facts.add(new String[]{"price", price(offer)});
        if (offer.perMap() && offer.maps().size() > 1 && offer.price() > 0) facts.add(new String[]{"total", money(offer.totalPrice())});
        facts.add(new String[]{"quantity", SchematicTile.number(offer.quantity())});
        if (offer.maps().size() > 1) facts.add(new String[]{"maps", String.valueOf(offer.maps().size())});
        facts.add(new String[]{"seller", offer.seller(), offer.sellerId()});
        if (!offer.shopName().isEmpty()) facts.add(new String[]{"shop", offer.shopName()});
        if (!offer.swarp().isEmpty()) facts.add(new String[]{"swarp", offer.swarp()});
        if (!offer.plotOwner().isEmpty()) facts.add(new String[]{"plot", "/p h " + offer.plotOwner()});
        String category = MarketStore.CATEGORIES.contains(offer.category()) ? offer.category() : "other";
        facts.add(new String[]{"category", Ui.t("market.category." + category)});
        if (offer.createdAt() > 0) facts.add(new String[]{"created", date(offer.createdAt())});
        if (offer.expiresAt() > 0) {
            long days = offer.daysLeft();
            facts.add(new String[]{"expires", date(offer.expiresAt()) + " (" + (days == 1 ? Ui.t("market.day_left") : Ui.t("market.days_left", days)) + ")"});
        }
        return facts;
    }

    static String date(long seconds) {
        return SchematicTile.plainSpaces(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(seconds * 1000)));
    }

    private float renderOwn(Ui ui, float x, float y, float width, MarketOffer offer) {
        ui.textFit(Ui.t("market.own.title"), TextStyle.HEADLINE, x, y, width, Theme.TEXT);
        y += 14;
        if (host.market().lacksPictures(offer)) {
            y += ui.paragraph(Ui.t("market.own.no_pictures"), TextStyle.CAPTION, x, y + 4, width, Theme.WARNING) + 10;
        }
        float half = (width - 12) / 2;
        MarketForm.priceField(ui, "market/own/price", Ui.t(offer.perMap() ? "market.own.price_map" : "market.own.price"), x, y, half, price,
                Ui.t("market.on_request"));
        MarketForm.field(ui, "market/own/quantity", Ui.t("market.fact.quantity"), x + half + 12, y, half, quantity, "1");
        y += MarketForm.ROW + 2;
        long newPrice = MarketForm.price(price, 0);
        long newQuantity = MarketForm.number(quantity, 1, MarketStore.MAX_QUANTITY, -1);
        String problem = newPrice < 0 ? Ui.t("market.form.bad_price") : newQuantity < 0 ? Ui.t("market.form.bad_quantity") : null;
        boolean changed = newPrice != offer.price() || newQuantity != offer.quantity();
        y += MarketForm.submit(ui, "market/own/save", Ui.t(saving ? "market.form.saving" : "market.own.save"), problem,
                problem == null && changed && !saving, x, y, width, () -> askToSave(offer, newPrice, (int) newQuantity)) + 10;
        if (ui.actionButton("market/own/delete", new Rect(x, y, width, 36), Icon.TRASH, Ui.t("market.own.delete"), !saving)) askToDelete(offer);
        return y + 36;
    }

    private void askToSave(MarketOffer offer, long newPrice, int newQuantity) {
        String amount = newPrice == 0 ? Ui.t("market.on_request") : money(newPrice);
        overlay.show(new Overlay.Dialog(Ui.t("market.own.save_title"), Ui.t("market.own.save_text", amount, SchematicTile.number(newQuantity)),
                Ui.t("market.own.save_confirm"), false, null, ignored -> {
            saving = true;
            host.market().update(offer, newPrice, newQuantity, problem -> finished(problem, Ui.t("market.own.saved")));
            return null;
        }));
    }

    private void askToDelete(MarketOffer offer) {
        overlay.show(new Overlay.Dialog(Ui.t("market.own.delete_title"), Ui.t("market.own.delete_text", offer.title()),
                Ui.t("market.own.delete_confirm"), true, null, ignored -> {
            saving = true;
            host.market().delete(offer, problem -> {
                if (problem == null && this.offer != null && this.offer.id().equals(offer.id())) this.offer = null;
                finished(problem, Ui.t("market.own.deleted", offer.title()));
            });
            return null;
        }));
    }

    private void finished(String problem, String success) {
        saving = false;
        overlay.notice(problem == null ? success : problem, problem == null);
    }

    // ---- Shops -----------------------------------------------------------------------------------------------

    private float renderShops(Ui ui, Rect area, float y) {
        MarketStore market = host.market();
        List<MarketShop> shops = market.shops();
        y += 4;
        MarketStore.Usage usage = market.usage();
        if (usage != null) {
            y += ui.paragraph(Ui.t("market.usage.own", usage.own(), usage.ownLimit()) + "   "
                    + Ui.t("market.usage.shop", usage.shop(), usage.shopLimit()), TextStyle.CAPTION, area.x() + 2, y, area.w(), Theme.TEXT_SECONDARY) + 10;
        }
        if (market.shopsProblem() != null && !shops.isEmpty()) {
            y += ui.paragraph(market.shopsProblem(), TextStyle.CAPTION, area.x() + 2, y, area.w(), Theme.WARNING) + 10;
        }
        if (shops.isEmpty()) {
            if (market.areShopsLoading()) return empty(ui, area, y, Icon.STORE, Ui.t("market.shops_loading"), "");
            if (market.shopsProblem() == null) return empty(ui, area, y, Icon.STORE, Ui.t("market.no_shops"), Ui.t("market.no_shops_hint"));
            y = empty(ui, area, y, Icon.ALERT, Ui.t("market.failed"), market.shopsProblem());
            return retry(ui, area, y, market::reloadShops);
        }
        List<MarketShop> found = market.searchShops(shopSearch.text());
        if (found.isEmpty()) return empty(ui, area, y, Icon.SEARCH, Ui.t("market.no_shop_found"), "");
        for (MarketShop entry : found) {
            Rect card = new Rect(area.x(), y, area.w(), SHOP_ROW - 10);
            if (ui.visible(card)) {
                boolean opened = ui.cardButton("market/shop/" + entry.id(), card);
                MapBundle.render(ui, host, new Rect(card.x() + 10, card.y() + 10, card.h() - 20, card.h() - 20), entry.icons(), entry.layout(), Icon.STORE);
                float x = card.x() + card.h() + 6, width = card.right() - x - 84;
                boolean described = !entry.description().isBlank();
                float middle = card.centerY() - (described ? 19 : 10);
                ui.textFit(entry.name(), TextStyle.HEADLINE, x, middle, width, Theme.TEXT);
                ui.textFit(entry.swarp(), TextStyle.CAPTION, x, middle + 20, width, ui.accent().light());
                if (described) ui.textFit(entry.description(), TextStyle.CAPTION, x, middle + 38, width, Theme.TEXT_SECONDARY);
                ui.icon(Icon.CHEVRON_RIGHT, card.right() - 24, card.centerY(), 20, Theme.TEXT_SECONDARY);
                if (ui.quietButton("market/shop/" + entry.id() + "/delete", new Rect(card.right() - 76, card.centerY() - 16, 32, 32), Icon.TRASH,
                        Ui.t("market.shop.delete"), Theme.TEXT_SECONDARY, canDeleteShops())) askToDelete(entry);
                else if (opened) shop = entry;
            }
            y += SHOP_ROW;
        }
        return y;
    }

    /** An answer that is still on its way would bring a deleted shop back. */
    private boolean canDeleteShops() { return !saving && !host.market().areShopsLoading(); }

    private void askToDelete(MarketShop shop) {
        overlay.show(new Overlay.Dialog(Ui.t("market.shop.delete_title"), Ui.t("market.shop.delete_text", shop.name()),
                Ui.t("market.own.delete_confirm"), true, null, ignored -> {
            saving = true;
            host.market().deleteShop(shop, problem -> {
                if (problem == null && this.shop != null && this.shop.id().equals(shop.id())) {
                    this.shop = null;
                    inShops = true;
                }
                finished(problem, Ui.t("market.own.deleted", shop.name()));
            });
            return null;
        }));
    }

    private float renderShop(Ui ui, Rect area, MarketShop shop) {
        MarketStore market = host.market();
        float y = area.y() + 2;
        MarketStore.OfferList list = market.offersOf(shop);
        String description = shop.description().isBlank() ? Ui.t("market.no_description") : shop.description();
        float cover = 112, x = area.x() + cover + 20, width = area.right() - x;
        float textHeight = ui.paragraphHeight(description, TextStyle.BODY, width);
        MapBundle.render(ui, host, new Rect(area.x(), y, cover, cover), shop.icons(), shop.layout(), Icon.STORE);
        ui.textFit(shop.swarp(), TextStyle.HEADLINE, x, y + 10, width, ui.accent().light());
        ui.paragraph(description, TextStyle.BODY, x, y + 34, width, Theme.TEXT_SECONDARY);
        MarketStore.Usage usage = market.usage();
        if (usage != null) {
            ui.textFit(Ui.t("market.usage.shop", usage.shop(), usage.shopLimit()), TextStyle.CAPTION, x, y + textHeight + 44, width, Theme.TEXT_SECONDARY);
        }
        float buttonY = y + textHeight + 60;
        String delete = Ui.t("market.shop.delete");
        if (ui.actionButton("market/shop/delete", new Rect(x, buttonY, Math.min(width, ui.textWidth(delete, TextStyle.LABEL) + 50), 34), Icon.TRASH,
                delete, canDeleteShops())) askToDelete(shop);
        y += Math.max(cover, textHeight + 94) + 22;
        String notice = list.problem() != null && !list.offers().isEmpty() ? list.problem() : list.notice();
        if (notice != null) y += ui.paragraph(notice, TextStyle.CAPTION, area.x(), y - 4, area.w(), Theme.TEXT_SECONDARY) + 12;
        return renderList(ui, area, y, list, Ui.t("market.shop_empty")) - area.y();
    }
}
