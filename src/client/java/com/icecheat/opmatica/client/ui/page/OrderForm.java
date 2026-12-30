package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.market.BuildOrder;
import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.market.OrderStore;
import com.icecheat.opmatica.client.market.OrderType;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Creates a build order or changes an open one. A new order keeps its content until it was published. */
final class OrderForm {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final float GAP = 10;
    private static final int COLUMNS = 4;

    /** A file of the form. Either it is stored with the order already, or it is still to be sent. */
    private record Item(BuildOrder.Attachment stored, OrderStore.Upload upload) {
        boolean image() { return stored != null ? stored.image() : upload.image(); }
        String name() { return stored != null ? stored.name() : upload.name(); }
        String key() { return stored != null ? stored.id() : "new/" + System.identityHashCode(upload); }
    }

    private final HubHost host;
    /** The order that is changed, or null for a new one. */
    private final BuildOrder order;
    private final Consumer<BuildOrder> saved;
    private final OrderPreview preview;
    private final TextField title = new TextField(OrderStore.MAX_TITLE);
    private final TextField description = new TextField(OrderStore.MAX_DESCRIPTION, true);
    private final TextField notes = new TextField(OrderStore.MAX_NOTES, true);
    private final TextField quantity = new TextField(7);
    private final TextField price = new TextField(MarketForm.PRICE_LENGTH);
    private final TextField deadline = new TextField(10);
    private final List<Item> files = new ArrayList<>();
    private final List<BuildOrder.Attachment> removed = new ArrayList<>();
    private OrderType type = OrderType.MAPART;
    private int priceMode;
    private int preparing;
    private String fileProblem;
    private String problem;
    /** What the form contained when the problem was found. It is hidden as soon as something changes. */
    private String checked;
    private boolean saving;

    OrderForm(HubHost host, BuildOrder order, Consumer<BuildOrder> saved) {
        this.host = host;
        this.order = order;
        this.saved = saved;
        preview = new OrderPreview("orders/form/preview", state -> host.workspace().look(state));
        if (order == null) return;
        type = order.type();
        priceMode = Math.max(0, type.priceModes.indexOf(order.priceMode()));
        title.set(order.title());
        description.set(order.description());
        notes.set(order.notes());
        quantity.set(String.valueOf(order.quantity()));
        price.set(String.valueOf(order.price()));
        if (order.deadline() > 0) deadline.set(DATE.format(Instant.ofEpochSecond(order.deadline()).atZone(ZoneId.systemDefault())));
        for (BuildOrder.Attachment file : order.files()) files.add(new Item(file, null));
    }

    float render(Ui ui, Rect area) {
        MarketForm.Columns columns = MarketForm.columns(area);
        float fields = renderFields(ui, columns.rightX(), area.y(), columns.rightWidth());
        // In a narrow window the files come after the text, but the button stays the last thing.
        float filesTop = columns.beside() ? area.y() : fields + 6;
        float filesBottom = renderFiles(ui, area.x(), filesTop, columns.leftWidth());
        float end = renderEnd(ui, columns.rightX(), columns.beside() ? fields + 4 : filesBottom + 20, columns.rightWidth());
        return Math.max(filesBottom, end) - area.y();
    }

    // ---- Texts and numbers -----------------------------------------------------------------------------------

    private float renderFields(Ui ui, float x, float y, float width) {
        float half = (width - 12) / 2;
        OrderType[] types = OrderType.values();
        String[] names = Arrays.stream(types).map(value -> Ui.t("orders.type." + value.id)).toArray(String[]::new);
        OrderType chosen = types[ui.segmented("orders/form/type", MarketForm.labelled(ui, Ui.t("orders.fact.type"), x, y, width), names, type.ordinal())];
        if (chosen != type) {
            type = chosen;
            priceMode = 0;
        }
        y += MarketForm.ROW;
        MarketForm.field(ui, "orders/form/title", Ui.t("orders.form.title"), x, y, width, title, Ui.t("orders.form.title_hint." + type.id));
        y += MarketForm.ROW;
        y += area(ui, "orders/form/description", Ui.t("orders.form.description"), x, y, width, 118, description, Ui.t("orders.form.description_hint"));
        y += area(ui, "orders/form/notes", Ui.t("orders.form.notes"), x, y, width, 64, notes, Ui.t("orders.form.notes_hint"));
        if (type.priceModes.size() > 1) {
            String[] modes = type.priceModes.stream().map(mode -> Ui.t("orders.price." + mode.id)).toArray(String[]::new);
            priceMode = ui.segmented("orders/form/mode", MarketForm.labelled(ui, Ui.t("market.form.price_for"), x, y, width), modes, priceMode);
            y += MarketForm.ROW;
        }
        MarketForm.field(ui, "orders/form/quantity", Ui.t("orders.quantity." + type.id), x, y, half, quantity, "1");
        MarketForm.priceField(ui, "orders/form/price", Ui.t("orders.price." + mode().id), x + half + 12, y, half, price,
                Ui.t("orders.form.price_hint"));
        y += MarketForm.ROW;
        MarketForm.field(ui, "orders/form/deadline", Ui.t("orders.form.deadline"), x, y, width, deadline, Ui.t("orders.form.deadline_hint"));
        return y + MarketForm.ROW;
    }

    private static float area(Ui ui, String id, String label, float x, float y, float width, float height, TextField field, String hint) {
        Rect place = MarketForm.labelled(ui, label, x, y, width);
        ui.textArea(id, new Rect(place.x(), place.y(), place.w(), height), field, hint);
        return height + MarketForm.ROW - 32;
    }

    private OrderType.PriceMode mode() { return type.priceModes.get(Math.min(priceMode, type.priceModes.size() - 1)); }
    private long quantity() { return MarketForm.number(quantity, 1, MarketStore.MAX_QUANTITY, 1); }
    private long price() { return MarketForm.price(price, -1); }

    private boolean isTotalTooHigh(long count, long amount) { return mode().perUnit && amount > MarketStore.MAX_PRICE / count; }

    private float renderEnd(Ui ui, float x, float y, float width) {
        long count = quantity(), amount = price();
        Rect card = new Rect(x, y, width, 54);
        ui.card(card);
        ui.textFit(Ui.t("orders.fact.total"), TextStyle.BODY, x + 16, card.centerY() - (mode().perUnit ? 9 : 0), width / 2, Theme.TEXT_SECONDARY);
        boolean known = count > 0 && amount >= 0 && !isTotalTooHigh(count, amount);
        if (mode().perUnit && known) {
            ui.textFit(SchematicTile.number(count) + " × " + MarketPage.money(amount), TextStyle.CAPTION, x + 16, card.centerY() + 10,
                    width / 2, Theme.TEXT_SECONDARY);
        }
        ui.textRight(known ? MarketPage.money(mode().total(amount, count)) : "–", TextStyle.HEADLINE, card.right() - 16, card.centerY(), Theme.TEXT);
        y = card.bottom() + 10;
        y += OrdersPage.paymentNotice(ui, x, y, width) + 14;

        String blocked = order == null ? host.orders().uploadProblem() : null;
        String shown = blocked != null ? blocked : content().equals(checked) ? problem : null;
        String label = saving ? "market.form.saving" : order == null ? "orders.form.publish" : "orders.form.save";
        y += MarketForm.submit(ui, "orders/form/save", Ui.t(label), shown, blocked == null && !saving && preparing == 0, x, y, width, this::save);
        return y;
    }

    // ---- Files -----------------------------------------------------------------------------------------------

    private float renderFiles(Ui ui, float x, float y, float width) {
        ui.textFit(Ui.t("orders.form.images", images().size(), OrderStore.MAX_IMAGES), TextStyle.CAPTION, x + 2, y + 8, width - 4, Theme.TEXT_SECONDARY);
        y += 19;
        float side = (width - (COLUMNS - 1) * GAP) / COLUMNS;
        List<Item> images = images();
        for (int i = 0; i < OrderStore.MAX_IMAGES; i++) {
            Rect place = new Rect(x + i % COLUMNS * (side + GAP), y + i / COLUMNS * (side + GAP), side, side);
            ui.gradient(place, 10, Theme.COVER_TOP, Theme.COVER_BOTTOM);
            if (i < images.size()) renderImage(ui, place, images.get(i));
            else {
                ui.icon(Icon.ADD_IMAGE, place.centerX(), place.centerY(), 24, i == images.size() ? ui.accent().light() : 0xFF55555B);
                if (i == images.size() && !saving && ui.clickable("orders/form/image", place, 10)) host.pickPicture(this::add);
            }
        }
        y += side + 16;

        Item schematic = files.stream().filter(file -> !file.image()).findFirst().orElse(null);
        ui.textFit(Ui.t("orders.form.schematic"), TextStyle.CAPTION, x + 2, y + 8, width - 4, Theme.TEXT_SECONDARY);
        y += 19;
        if (schematic == null) {
            if (ui.actionButton("orders/form/schematic", new Rect(x, y, width, 36), Icon.BOX, Ui.t("orders.form.add_schematic"), !saving)) {
                host.pickSchematics(this::add);
            }
            y += 46;
        } else {
            Rect row = new Rect(x, y, width, 36);
            ui.rounded(row, 9, Theme.CONTROL);
            ui.icon(Icon.BOX, row.x() + 18, row.centerY(), 16, ui.accent().light());
            ui.textFit(schematic.name(), TextStyle.LABEL, row.x() + 33, row.centerY(), row.w() - 74, Theme.TEXT);
            if (ui.iconButton("orders/form/remove_schematic", new Rect(row.right() - 32, row.y() + 5, 26, 26), Icon.TRASH, !saving)) remove(schematic);
            y += 46;
            Rect picture = new Rect(x, y, width, Math.clamp(width * 0.8F, 240, 380));
            if (schematic.upload() != null) preview.render(ui, picture, schematic.upload().blocks());
            else OrdersPage.renderModel(ui, picture, host.orders(), preview, order, schematic.stored());
            y = picture.bottom() + 10;
        }
        String status = preparing > 0 ? Ui.t("orders.form.checking") : fileProblem;
        if (status != null) {
            y += ui.paragraph(status, TextStyle.BODY, x + 2, y + 6, width - 4, preparing > 0 ? Theme.TEXT_SECONDARY : Theme.WARNING) + 6;
        }
        y += ui.paragraph(Ui.t("orders.form.files_hint"), TextStyle.CAPTION, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY) + 6;
        return y;
    }

    private void renderImage(Ui ui, Rect place, Item item) {
        PixelImage picture = item.upload() != null ? item.upload().thumbnail() : host.orders().thumbnail(order, item.stored()).content();
        if (picture == null) ui.icon(Icon.IMAGE, place.centerX(), place.centerY(), 24, 0xFF75757C);
        else ui.image(picture, place.inset(4));
        if (ui.iconButton("orders/form/remove/" + item.key(), new Rect(place.right() - 28, place.y() + 4, 24, 24), Icon.TRASH, !saving)) remove(item);
    }

    private List<Item> images() { return files.stream().filter(Item::image).toList(); }

    private void remove(Item item) {
        files.remove(item);
        if (item.stored() != null) removed.add(item.stored());
        fileProblem = null;
    }

    /** Checks files that were chosen or dropped, and attaches the ones that can be used. */
    void add(List<Path> chosen) {
        if (saving) return;
        fileProblem = null;
        for (Path path : chosen) {
            String name = String.valueOf(path.getFileName());
            if (!ImageLoader.isImage(path) && SchematicFormat.of(name) == null) {
                fileProblem = Ui.t("orders.file.unknown", name);
                continue;
            }
            preparing++;
            host.orders().prepare(path, (upload, failure) -> {
                preparing--;
                if (failure != null) fileProblem = name + ": " + failure;
                else attach(upload);
            });
        }
    }

    private void attach(OrderStore.Upload upload) {
        if (upload.image() && images().size() >= OrderStore.MAX_IMAGES) {
            fileProblem = Ui.t("orders.file.too_many", OrderStore.MAX_IMAGES);
            return;
        }
        // Only one template is possible, so a new one takes the place of the old one.
        if (!upload.image()) files.stream().filter(file -> !file.image()).toList().forEach(this::remove);
        files.add(new Item(null, upload));
    }

    // ---- Saving ----------------------------------------------------------------------------------------------

    private String content() {
        return String.join("\n", type.id, mode().id, title.text(), description.text(), notes.text(), quantity.text(), price.text(), deadline.text(),
                String.valueOf(files.hashCode()));
    }

    /** End of the chosen day in the time zone of the player. 0 without a deadline and -1 when it cannot be used. */
    private long deadline() {
        String text = deadline.text().strip();
        if (text.isEmpty()) return 0;
        try {
            LocalDate day = text.contains("-") ? LocalDate.parse(text) : LocalDate.parse(text, DATE);
            LocalDate today = LocalDate.now();
            if (day.isBefore(today) || day.isAfter(today.plusDays(OrderStore.MAX_DEADLINE_DAYS - 1))) return -1;
            return day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond() - 1;
        } catch (DateTimeParseException e) {
            return -1;
        }
    }

    private void save() {
        checked = content();
        long count = quantity(), amount = price(), end = deadline();
        String name = title.text().strip(), text = description.text().strip();
        if (name.length() < OrderStore.MIN_TITLE) problem = Ui.t("orders.form.short_title", OrderStore.MIN_TITLE);
        else if (text.length() < OrderStore.MIN_DESCRIPTION) problem = Ui.t("orders.form.short_description", OrderStore.MIN_DESCRIPTION);
        else if (count < 0) problem = Ui.t("market.form.bad_quantity");
        else if (amount < 0) problem = Ui.t("orders.form.bad_price");
        else if (isTotalTooHigh(count, amount)) problem = Ui.t("orders.form.total_too_high");
        else if (end < 0) problem = Ui.t("orders.form.bad_deadline");
        else {
            problem = null;
            saving = true;
            OrderStore.Offer offer = new OrderStore.Offer(type, name, text, notes.text().strip(), (int) count, mode(), amount, end);
            List<OrderStore.Upload> uploads = files.stream().map(Item::upload).filter(upload -> upload != null).toList();
            if (order == null) host.orders().create(offer, uploads, this::finished);
            else host.orders().edit(order, offer, List.copyOf(removed), uploads, this::finished);
        }
    }

    private void finished(BuildOrder result, String failure) {
        saving = false;
        problem = failure;
        if (result != null) saved.accept(result);
    }
}
