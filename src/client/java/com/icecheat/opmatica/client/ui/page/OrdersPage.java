package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.market.BuildOrder;
import com.icecheat.opmatica.client.market.BuildOrder.Status;
import com.icecheat.opmatica.client.market.OrderStore;
import com.icecheat.opmatica.client.market.OrderType;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** Build orders: what other players want to have built, the player's own orders, and the ones the player has taken. */
public final class OrdersPage implements Page {
    private enum Section { OPEN, GIVEN, TAKEN }

    private static final Section[] SECTIONS = Section.values();
    private static final float FACT_ROW = 34;
    private static final float TILE_TEXT = 62;
    private static final float THUMBNAIL = 54;

    private final HubHost host;
    private final Overlay overlay;
    private final OrderPreview preview;
    private final TextField search = new TextField(80);
    private final TextField progressNote = new TextField(OrderStore.MAX_NOTE);
    /** Kept while the player looks at other pages. */
    private OrderForm newOrder;
    private OrderForm form;
    private Section section = Section.OPEN;
    /** Null shows all kinds. */
    private OrderType type;
    private OrderStore.OrderList shownList;
    private BuildOrder order;
    private String file;
    private boolean large;
    private int percent;
    private boolean busy;

    public OrdersPage(HubHost host, Overlay overlay) {
        this.host = host;
        this.overlay = overlay;
        preview = new OrderPreview("orders/preview", state -> host.workspace().look(state));
        newOrder = createForm();
    }

    private OrderForm createForm() {
        return new OrderForm(host, null, created -> {
            overlay.notice(Ui.t("orders.created"), true);
            if (form == newOrder) {
                form = null;
                section = Section.GIVEN;
                open(created);
            }
            newOrder = createForm();
        });
    }

    @Override public String id() { return "orders"; }
    @Override public Icon icon() { return Icon.HAMMER; }
    @Override public Online.Service service() { return Online.Service.ORDERS; }

    @Override
    public String heading() {
        if (form != null) return Ui.t(form == newOrder ? "orders.create" : "orders.edit");
        return order != null ? order.title() : title();
    }

    @Override
    public String view() {
        if (form != null) return "orders/form/" + (form == newOrder ? "new" : order.id());
        if (order != null) return "orders/order/" + order.id();
        return "orders/" + section + (section == Section.OPEN && type != null ? "/" + type.id : "");
    }

    @Override
    public void reset() {
        form = null;
        order = null;
        shownList = null;
        section = Section.OPEN;
    }

    /** Takes files that were dropped onto the window while the form is open. */
    public boolean drop(List<Path> files) {
        if (form == null) return false;
        form.add(files);
        return true;
    }

    @Override
    public float render(Ui ui, Rect area) {
        if (form != null) {
            OrderForm shown = form;
            return 2 + shown.render(ui, new Rect(area.x(), area.y() + 2, area.w(), area.h() - 2));
        }
        return order != null ? renderOrder(ui, area, order) : renderOverview(ui, area);
    }

    @Override
    public Runnable back() {
        if (form != null) return () -> form = null;
        return order == null ? null : () -> order = null;
    }

    @Override
    public void header(HeaderBar bar) {
        if (form != null) return;
        if (order != null) {
            if (bar.icon("orders/update", Icon.REFRESH, Ui.t("refresh"), !busy)) update(order, true);
            return;
        }
        if (bar.button("orders/create", Ui.t("orders.create"), Ui.ButtonStyle.ACCENT)) form = newOrder;
        OrderStore.OrderList list = list();
        if (bar.icon("orders/refresh", Icon.REFRESH, Ui.t("refresh"), !list.isLoading())) host.orders().reload(list);
    }

    private OrderStore.OrderList list() {
        return section == Section.OPEN ? host.orders().open(type) : host.orders().mine(section == Section.GIVEN);
    }

    /** This text belongs to every order, because OPMatica has nothing to do with the money. Returns the used height. */
    static float paymentNotice(Ui ui, float x, float y, float width) {
        String text = Ui.t("orders.payment_notice");
        float height = ui.paragraphHeight(text, TextStyle.CAPTION, width - 54) + 18;
        Rect card = new Rect(x, y, width, height);
        ui.rounded(card, 10, Theme.withAlpha(Theme.WARNING, 0.13F));
        ui.icon(Icon.ALERT, x + 21, card.centerY(), 17, Theme.WARNING);
        ui.paragraph(text, TextStyle.CAPTION, x + 40, y + 17, width - 54, Theme.TEXT);
        return height;
    }

    // ---- Lists -----------------------------------------------------------------------------------------------

    private float renderOverview(Ui ui, Rect area) {
        OrderStore orders = host.orders();
        float y = area.y() + 4;
        float tabs = Math.min(360, area.w());
        boolean narrow = area.w() - tabs < 180;
        section = SECTIONS[ui.segmented("orders/section", new Rect(area.x(), y, tabs, 34),
                new String[]{Ui.t("orders.section.open"), Ui.t("orders.section.given"), Ui.t("orders.section.taken")}, section.ordinal())];
        if (narrow) y += 42;
        float searchX = narrow ? area.x() : area.x() + tabs + 10;
        ui.textField("orders/search", new Rect(searchX, y, area.right() - searchX, 34), search, Icon.SEARCH, Ui.t("orders.search"));
        y += 46;

        if (section == Section.OPEN) {
            OrderType[] types = OrderType.values();
            String[] labels = new String[types.length + 1];
            labels[0] = Ui.t("orders.type.all");
            for (int i = 0; i < types.length; i++) labels[i + 1] = Ui.t("orders.types." + types[i].id);
            int chosen = ui.segmented("orders/type", new Rect(area.x(), y, Math.min(area.w(), 540), 32), labels, type == null ? 0 : type.ordinal() + 1);
            type = chosen == 0 ? null : types[chosen - 1];
            y += 46;
        }
        OrderStore.OrderList list = list();
        if (list != shownList) {
            shownList = list;
            orders.refreshOld(list);
        }
        y += 4;
        return renderList(ui, area, y, list) - area.y();
    }

    private float renderList(Ui ui, Rect area, float y, OrderStore.OrderList list) {
        OrderStore orders = host.orders();
        if (list.orders().isEmpty() && !list.hasMore()) {
            if (list.isLoading()) return MarketPage.empty(ui, area, y, Icon.HAMMER, Ui.t("orders.loading"), "");
            if (list.problem() == null) {
                String empty = "orders.empty." + section.name().toLowerCase(Locale.ROOT);
                return MarketPage.empty(ui, area, y, Icon.HAMMER, Ui.t(empty), Ui.t(empty + "_hint"));
            }
            y = MarketPage.empty(ui, area, y, Icon.ALERT, Ui.t("orders.failed"), list.problem());
            return MarketPage.retry(ui, area, y, () -> orders.reload(list));
        }
        if (list.problem() != null) y += ui.paragraph(list.problem(), TextStyle.CAPTION, area.x(), y, area.w(), Theme.WARNING) + 12;
        List<BuildOrder> found = OrderStore.search(list, search.text());
        y = found.isEmpty() ? MarketPage.empty(ui, area, y, Icon.SEARCH, Ui.t("orders.nothing_found"), "") : tiles(ui, area, y, found);
        if (!list.hasMore()) return y;
        if (list.problem() != null) return MarketPage.retry(ui, area, y + 8, () -> orders.loadMore(list));
        ui.textCentered(Ui.t("orders.loading_more"), TextStyle.CAPTION, area.centerX(), y + 14, area.w(), Theme.TEXT_SECONDARY);
        if (ui.visible(new Rect(area.x(), y - 200, area.w(), 230))) orders.loadMore(list);
        return y + 30;
    }

    private float tiles(Ui ui, Rect area, float y, List<BuildOrder> orders) {
        int columns = SchematicTile.columns(area.w());
        float width = SchematicTile.width(area.w(), columns), cover = width * 0.75F, height = cover + TILE_TEXT + 12;
        for (int i = 0; i < orders.size(); i++) {
            Rect tile = new Rect(area.x() + i % columns * (width + SchematicTile.GAP), y + i / columns * height, width, cover + TILE_TEXT);
            if (ui.visible(tile) && tile(ui, tile, cover, orders.get(i))) open(orders.get(i));
        }
        return y + (orders.size() + columns - 1) / columns * height;
    }

    /** The template from above one corner. */
    private OrderStore.Download<PixelImage> building(BuildOrder order, BuildOrder.Attachment schematic) {
        return host.orders().cover(order, schematic, state -> host.workspace().look(state));
    }

    private boolean tile(Ui ui, Rect tile, float coverHeight, BuildOrder order) {
        String id = "orders/tile/" + order.id();
        Rect cover = new Rect(tile.x(), tile.y(), tile.w(), coverHeight);
        ui.gradient(cover, 10, Theme.COVER_TOP, Theme.COVER_BOTTOM);
        List<BuildOrder.Attachment> images = order.images();
        PixelImage picture = null;
        BuildOrder.Attachment schematic = order.schematic();
        OrderStore.Download<PixelImage> building = schematic == null ? null : building(order, schematic);
        if (building != null && building.problem() == null) picture = building.content();
        else if (!images.isEmpty()) picture = host.orders().thumbnail(order, images.getFirst()).content();
        if (picture == null) ui.icon(order.type().icon, cover.centerX(), cover.centerY(), cover.h() * 0.42F, 0xFF75757C);
        else ui.image(picture, cover);
        float hover = ui.animate(id + "/hover", ui.hovered(tile) ? 1 : 0, 16);
        if (hover > 0) ui.rounded(cover, 10, Theme.withAlpha(0x1FFFFFFF, hover));
        if (order.status() != Status.OPEN) badge(ui, cover.x() + 8, cover.y() + 8, cover.w() - 16, order.status());
        else if (host.orders().isCustomer(order)) {
            ui.rounded(new Rect(cover.right() - 32, cover.y() + 8, 24, 24), 12, ui.accent().base());
            ui.icon(Icon.PERSON, cover.right() - 20, cover.y() + 20, 15, Theme.WHITE);
        }
        float x = tile.x() + 1, width = tile.w() - 2;
        ui.textFit(order.title(), TextStyle.LABEL, x, cover.bottom() + 15, width, Theme.TEXT);
        ui.textFit(MarketPage.money(order.total()), TextStyle.CAPTION, x, cover.bottom() + 32, width, ui.accent().light());
        String person = section == Section.GIVEN ? order.contractor() : order.customer();
        String kind = Ui.t("orders.type." + order.type().id);
        ui.textFit(person.isEmpty() ? kind : kind + " · " + person, TextStyle.CAPTION, x, cover.bottom() + 48, width, Theme.TEXT_SECONDARY);
        return ui.clickable(id, tile, 10);
    }

    private static int color(Status status) {
        return switch (status) {
            case OPEN, COMPLETED -> Theme.GOOD;
            case ACCEPTED, IN_PROGRESS -> Theme.Accent.BLUE.light;
            case SUBMITTED -> Theme.WARNING;
            case REJECTED -> Theme.Accent.ROSE.light;
            case CANCELLED -> Theme.TEXT_SECONDARY;
        };
    }

    private static void badge(Ui ui, float x, float y, float space, Status status) {
        String text = Ui.t("orders.status." + status.id());
        Rect badge = new Rect(x, y, Math.min(ui.textWidth(text, TextStyle.CAPTION) + 28, space), 22);
        ui.rounded(badge, 11, 0xD0202024);
        ui.rounded(new Rect(badge.x() + 9, badge.centerY() - 3.5F, 7, 7), 3.5F, color(status));
        ui.textFit(text, TextStyle.CAPTION, badge.x() + 20, badge.centerY(), badge.w() - 27, Theme.TEXT);
    }

    // ---- One order -------------------------------------------------------------------------------------------

    private void open(BuildOrder chosen) {
        show(chosen);
        file = null;
        large = false;
        progressNote.set("");
        update(chosen, false);
    }

    private void update(BuildOrder chosen, boolean force) {
        host.orders().refresh(chosen, force, (current, problem) -> {
            if (!isShown(chosen)) return;
            if (current != null) show(current);
            else if (problem == null) gone();
            else overlay.notice(problem, false);
        });
    }

    private void show(BuildOrder current) {
        if (order == null || !order.id().equals(current.id()) || order.progress() != current.progress()) percent = current.progress();
        order = current;
    }

    private boolean isShown(BuildOrder wanted) { return order != null && order.id().equals(wanted.id()); }

    private void gone() {
        order = null;
        form = null;
        overlay.notice(Ui.t("orders.gone"), false);
    }

    private float renderOrder(Ui ui, Rect area, BuildOrder order) {
        float y = area.y() + 2;
        boolean beside = area.w() >= 520;
        float gap = 26, leftWidth = beside ? (area.w() - gap) * 0.56F : area.w();
        float rightX = beside ? area.x() + leftWidth + gap : area.x(), rightWidth = area.right() - rightX;
        float left = y, right = y;
        if (!order.files().isEmpty()) {
            float width = large ? area.w() : leftWidth;
            left = renderFiles(ui, new Rect(area.x(), y, width, large ? Math.clamp(area.h() - 116, 300, 560) : Math.min(leftWidth * 0.86F, 400)), order) + 22;
            if (large) right = left;
        }
        if (!beside) {
            float bottom = renderFacts(ui, rightX, left, rightWidth, order);
            return renderTexts(ui, area.x(), bottom + 24, leftWidth, order) - area.y();
        }
        left = renderTexts(ui, area.x(), left, leftWidth, order);
        return Math.max(left, renderFacts(ui, rightX, right, rightWidth, order)) - area.y();
    }

    /** The template in 3D or a picture, and below it everything else that can be shown there. */
    private float renderFiles(Ui ui, Rect area, BuildOrder order) {
        BuildOrder.Attachment first = order.schematic() != null ? order.schematic() : order.files().getFirst();
        BuildOrder.Attachment shown = order.files().stream().filter(entry -> entry.id().equals(file)).findFirst().orElse(first);
        OrderStore orders = host.orders();
        if (shown.image()) {
            OrderStore.Download<PixelImage> image = orders.image(order, shown);
            if (image.content() != null) {
                ui.gradient(area, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
                ui.image(image.content(), area.inset(6));
            } else if (image.isLoading()) OrderPreview.message(ui, area, Icon.IMAGE, Ui.t("orders.file.loading"), "");
            else failed(ui, area, orders, shown, image.problem());
        } else {
            renderModel(ui, area, orders, preview, order, shown);
        }

        float x = area.x(), y = area.bottom() + 10;
        for (BuildOrder.Attachment entry : order.files()) {
            if (order.files().size() == 1) break;
            Rect small = new Rect(x, y, THUMBNAIL, THUMBNAIL);
            ui.gradient(small, 9, Theme.COVER_TOP, Theme.COVER_BOTTOM);
            PixelImage picture = (entry.image() ? orders.thumbnail(order, entry) : building(order, entry)).content();
            if (picture != null) ui.image(picture, small.inset(3));
            else ui.icon(entry.image() ? Icon.IMAGE : Icon.BOX, small.centerX(), small.centerY(), 22, 0xFF9A9AA0);
            if (entry == shown) ui.outline(small, 9, 2, ui.accent().light());
            if (ui.clickable("orders/file/" + entry.id(), small, 9)) file = entry.id();
            x += THUMBNAIL + 8;
        }
        String size = Ui.t(large ? "orders.smaller" : "orders.larger");
        float sizeWidth = ui.textWidth(size, TextStyle.LABEL) + 28;
        if (ui.actionButton("orders/size", new Rect(area.right() - sizeWidth, y, sizeWidth, 32), null, size, true)) large = !large;
        return y + (order.files().size() == 1 ? 32 : THUMBNAIL);
    }

    private static void failed(Ui ui, Rect area, OrderStore orders, BuildOrder.Attachment file, String problem) {
        OrderPreview.message(ui, area, Icon.ALERT, Ui.t("orders.file.failed"), problem);
        String again = Ui.t("market.try_again");
        float width = ui.buttonWidth(again);
        if (ui.button("orders/file/again", new Rect(area.centerX() - width / 2, area.bottom() - 48, width, 32), again, Ui.ButtonStyle.NEUTRAL)) {
            orders.retry(file);
        }
    }

    static void renderModel(Ui ui, Rect area, OrderStore orders, OrderPreview preview, BuildOrder order, BuildOrder.Attachment file) {
        OrderStore.Download<OrderStore.Model> model = orders.model(order, file);
        if (model.content() != null) preview.render(ui, area, model.content().blocks());
        else if (model.isLoading()) OrderPreview.message(ui, area, Icon.BOX, Ui.t("orders.file.loading_model"), "");
        else failed(ui, area, orders, file, model.problem());
    }

    private static float renderTexts(Ui ui, float x, float y, float width, BuildOrder order) {
        y = text(ui, x, y, width, "orders.form.description", order.description());
        return order.notes().isEmpty() ? y : text(ui, x, y + 14, width, "orders.form.notes", order.notes());
    }

    private static float text(Ui ui, float x, float y, float width, String label, String text) {
        ui.textFit(Ui.t(label), TextStyle.HEADLINE, x, y + 8, width, Theme.TEXT);
        return y + 32 + ui.paragraph(text, TextStyle.BODY, x, y + 32, width, Theme.TEXT_SECONDARY);
    }

    private float renderFacts(Ui ui, float x, float y, float width, BuildOrder order) {
        badge(ui, x, y, width, order.status());
        y += 32;
        if (order.status() == Status.IN_PROGRESS || order.status() == Status.SUBMITTED || order.status() == Status.REJECTED) {
            ui.rounded(new Rect(x, y, width, 6), 3, Theme.CONTROL);
            if (order.progress() > 0) ui.rounded(new Rect(x, y, Math.max(6, width * order.progress() / 100), 6), 3, ui.accent().base());
            ui.textFit(Ui.t("orders.progress", order.progress()), TextStyle.CAPTION, x, y + 18, width, Theme.TEXT_SECONDARY);
            y += 34;
        }
        y = message(ui, x, y, width, order.status() == Status.CANCELLED ? order.cancelledByCustomer() ? "orders.note.withdrawn" : "orders.note.abandoned"
                : "orders.note.rejected", order.status() == Status.CANCELLED || order.status() == Status.REJECTED, order.statusNote());
        y = message(ui, x, y, width, "orders.note.contractor", !order.progressNote().isEmpty(), order.progressNote());

        List<String[]> facts = facts(order);
        Rect card = new Rect(x, y, width, facts.size() * FACT_ROW);
        ui.card(card);
        for (int i = 0; i < facts.size(); i++) {
            float center = card.y() + (i + 0.5F) * FACT_ROW;
            if (i > 0) ui.line(card.x() + 16, card.y() + i * FACT_ROW, card.w() - 32);
            String label = facts.get(i)[0], value = facts.get(i)[1];
            ui.text(label, TextStyle.BODY, card.x() + 16, center, Theme.TEXT_SECONDARY);
            float space = card.w() - 44 - ui.textWidth(label, TextStyle.BODY);
            MarketPage.factValue(ui, host, value, facts.get(i).length > 2 ? facts.get(i)[2] : null, card.right() - 16, center, space);
        }
        y = card.bottom() + 12;
        y += paymentNotice(ui, x, y, width) + 14;
        return renderActions(ui, x, y, width, order);
    }

    /** What one player wrote to the other one. */
    private static float message(Ui ui, float x, float y, float width, String label, boolean shown, String text) {
        if (!shown) return y;
        float height = text.isEmpty() ? 0 : ui.paragraphHeight(text, TextStyle.BODY, width - 28);
        Rect card = new Rect(x, y, width, 34 + height);
        ui.card(card);
        ui.textFit(Ui.t(label), TextStyle.CAPTION, x + 14, y + 17, width - 28, Theme.TEXT_SECONDARY);
        if (!text.isEmpty()) ui.paragraph(text, TextStyle.BODY, x + 14, y + 35, width - 28, Theme.TEXT);
        return card.bottom() + 10;
    }

    /** Label and value, and for players their id. */
    private static List<String[]> facts(BuildOrder order) {
        List<String[]> facts = new ArrayList<>();
        facts.add(new String[]{Ui.t("orders.fact.customer"), order.customer(), order.customerId()});
        if (!order.contractor().isEmpty()) facts.add(new String[]{Ui.t("orders.fact.contractor"), order.contractor(), order.contractorId()});
        facts.add(new String[]{Ui.t("orders.fact.type"), Ui.t("orders.type." + order.type().id)});
        facts.add(new String[]{Ui.t("orders.quantity." + order.type().id), SchematicTile.number(order.quantity())});
        facts.add(new String[]{Ui.t("orders.price." + order.priceMode().id), MarketPage.money(order.price())});
        if (order.priceMode().perUnit) facts.add(new String[]{Ui.t("orders.fact.total"), MarketPage.money(order.total())});
        facts.add(new String[]{Ui.t("orders.fact.deadline"), order.deadline() == 0 ? Ui.t("orders.no_deadline") : deadline(order)});
        if (order.publishedAt() > 0) facts.add(new String[]{Ui.t("orders.fact.published"), MarketPage.date(order.publishedAt())});
        return facts;
    }

    private static String deadline(BuildOrder order) {
        String day = SchematicTile.plainSpaces(DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(order.deadline() * 1000)));
        if (order.status() == Status.COMPLETED || order.status() == Status.CANCELLED) return day;
        long seconds = order.deadline() - System.currentTimeMillis() / 1000, days = seconds / 86400;
        return day + " (" + (seconds < 0 ? Ui.t("orders.deadline_over") : days == 0 ? Ui.t("orders.deadline_soon")
                : days == 1 ? Ui.t("market.day_left") : Ui.t("market.days_left", days)) + ")";
    }

    // ---- What the player can do ------------------------------------------------------------------------------

    private float renderActions(Ui ui, float x, float y, float width, BuildOrder order) {
        OrderStore orders = host.orders();
        boolean customer = orders.isCustomer(order), contractor = orders.isContractor(order);
        Status status = order.status();
        if (customer) {
            switch (status) {
                case OPEN -> {
                    y = action(ui, "edit", Icon.PENCIL, x, y, width, () -> edit(order));
                    y = action(ui, "withdraw", Icon.TRASH, x, y, width, () -> ask("withdraw", true, note(false), text -> orders.withdraw(order, text, done("withdraw"))));
                }
                case ACCEPTED, IN_PROGRESS, REJECTED -> y = action(ui, "withdraw", Icon.TRASH, x, y, width,
                        () -> ask("withdraw_taken", true, note(false), text -> orders.withdraw(order, text, done("withdraw"))));
                case SUBMITTED -> {
                    y = main(ui, "confirm", x, y, width, () -> ask("confirm", false, null, text -> orders.confirm(order, done("confirm"))));
                    y = action(ui, "reject", Icon.CLOSE, x, y, width, () -> ask("reject", true, note(true), text -> orders.reject(order, text, done("reject"))));
                }
                case CANCELLED -> y = main(ui, "reopen", x, y, width, () -> ask("reopen", false, null, text -> orders.reopen(order, done("reopen"))));
                case COMPLETED -> { }
            }
        } else if (contractor && (status == Status.ACCEPTED || status == Status.IN_PROGRESS || status == Status.REJECTED)) {
            y = renderProgress(ui, x, y, width, order);
            y = main(ui, "submit", x, y, width, () -> ask("submit", false, note(false), text -> orders.submit(order, text, done("submit"))));
            y = action(ui, "abandon", Icon.TRASH, x, y, width, () -> ask("abandon", true, note(false), text -> orders.abandon(order, text, done("abandon"))));
        } else if (status == Status.OPEN) {
            y = main(ui, "accept", x, y, width, () -> ask("accept", false, null, text -> orders.accept(order, done("accept"))));
        }
        if (status == Status.COMPLETED && (customer || contractor)) y = renderPayment(ui, x, y, width, order, customer);
        if (order.schematic() != null && (customer || contractor)) y = action(ui, "save_template", Icon.DOWNLOAD, x, y, width, () -> saveTemplate(order));
        return y;
    }

    private float renderProgress(Ui ui, float x, float y, float width, BuildOrder order) {
        ui.textFit(Ui.t("orders.my_progress"), TextStyle.HEADLINE, x, y + 8, width, Theme.TEXT);
        ui.textRight(percent + " %", TextStyle.LABEL, x + width, y + 8, Theme.TEXT);
        y += 26;
        percent = ui.slider("orders/percent", new Rect(x, y, width, 22), percent, 0, 100);
        y += 30;
        ui.textField("orders/note", new Rect(x, y, width, 32), progressNote, null, Ui.t("orders.progress_hint"));
        y += 40;
        boolean changed = percent != order.progress() || !progressNote.text().isBlank() || order.status() == Status.ACCEPTED;
        if (ui.actionButton("orders/progress", new Rect(x, y, width, 34), Icon.REFRESH, Ui.t("orders.action.progress"), changed && !busy)) {
            busy = true;
            BiConsumer<BuildOrder, String> done = done("progress");
            host.orders().progress(order, percent, progressNote.text(), (result, problem) -> {
                if (problem == null) progressNote.set("");
                done.accept(result, problem);
            });
        }
        return y + 48;
    }

    private float renderPayment(Ui ui, float x, float y, float width, BuildOrder order, boolean customer) {
        ui.textFit(Ui.t("orders.payment"), TextStyle.HEADLINE, x, y + 8, width, Theme.TEXT);
        y += 26;
        y = confirmed(ui, x, y, width, Ui.t(order.customerPaid() ? "orders.paid.customer" : "orders.paid.customer_open", order.customer()), order.customerPaid());
        y = confirmed(ui, x, y, width, Ui.t(order.contractorPaid() ? "orders.paid.contractor" : "orders.paid.contractor_open", order.contractor()), order.contractorPaid());
        y += 6;
        if (customer ? order.customerPaid() : order.contractorPaid()) return y;
        String action = customer ? "paid" : "received";
        return main(ui, action, x, y, width, () -> ask(action, false, null, text -> host.orders().paid(order, done("paid"))));
    }

    private static float confirmed(Ui ui, float x, float y, float width, String text, boolean yes) {
        ui.icon(yes ? Icon.CHECK : Icon.MINUS, x + 9, y + 9, 15, yes ? Theme.GOOD : Theme.TEXT_SECONDARY);
        return y + ui.paragraph(text, TextStyle.BODY, x + 24, y + 9, width - 24, yes ? Theme.TEXT : Theme.TEXT_SECONDARY) + 6;
    }

    private float main(Ui ui, String action, float x, float y, float width, Runnable run) {
        return y + MarketForm.submit(ui, "orders/action/" + action, Ui.t(busy ? "orders.busy" : "orders.action." + action), null, !busy, x, y, width, run) + 10;
    }

    private float action(Ui ui, String action, Icon icon, float x, float y, float width, Runnable run) {
        if (ui.actionButton("orders/action/" + action, new Rect(x, y, width, 36), icon, Ui.t("orders.action." + action), !busy)) run.run();
        return y + 46;
    }

    private record Note(TextField field, boolean required) {}

    private static Note note(boolean required) { return new Note(new TextField(OrderStore.MAX_NOTE), required); }

    /** Every step that the other player sees is confirmed once. */
    private void ask(String action, boolean dangerous, Note note, Consumer<String> run) {
        Function<String, String> confirm = text -> {
            if (note != null && note.required() && text.strip().length() < OrderStore.MIN_REASON) return Ui.t("orders.reason_missing");
            busy = true;
            run.accept(text);
            return null;
        };
        overlay.show(new Overlay.Dialog(Ui.t("orders.ask." + action + ".title"), Ui.t("orders.ask." + action + ".text"),
                Ui.t("orders.ask." + action + ".confirm"), dangerous, note == null ? null : note.field(), confirm));
    }

    private BiConsumer<BuildOrder, String> done(String action) {
        BuildOrder before = order;
        return (result, problem) -> {
            busy = false;
            overlay.notice(problem == null ? Ui.t("orders.done." + action) : problem, problem == null);
            if (!isShown(before)) return;
            if (result != null) {
                show(result);
                // The order has moved to another list, and the way back should lead there.
                if (action.equals("accept")) section = Section.TAKEN;
            } else {
                // Something is different from what the player saw.
                update(before, true);
            }
        };
    }

    private void edit(BuildOrder edited) {
        form = new OrderForm(host, edited, changed -> {
            overlay.notice(Ui.t("orders.saved"), true);
            if (!isShown(changed)) return;
            show(changed);
            if (form != newOrder) form = null;
        });
    }

    private void saveTemplate(BuildOrder order) {
        OrderStore.Download<OrderStore.Model> model = host.orders().model(order, order.schematic());
        if (model.content() == null) {
            overlay.notice(model.isLoading() ? Ui.t("orders.file.loading_model") : model.problem(), false);
            return;
        }
        busy = true;
        host.orders().export(model.content(), order.schematic(), path -> {
            if (path == null) {
                busy = false;
                overlay.notice(Ui.t("orders.template_failed"), false);
                return;
            }
            host.library().importFiles(List.of(path), result -> {
                busy = false;
                try {
                    Files.deleteIfExists(path);
                    Files.deleteIfExists(path.getParent());
                } catch (IOException ignored) {
                    // The system empties its temporary folder on its own.
                }
                boolean good = !result.imported().isEmpty();
                overlay.notice(good ? Ui.t("orders.template_saved", result.imported().getFirst().title()) : Ui.t("orders.template_failed"), good);
            });
        });
    }
}
