package com.icecheat.opmatica.client.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.icecheat.opmatica.client.cache.DiskCache;
import com.icecheat.opmatica.client.image.ImageEncoder;
import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.ImageTools;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicPreview;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** Build orders as the interface shows them. Only used on the game thread, the requests run on another one. */
public final class OrderStore {
    public static final int MAX_IMAGES = 4;
    public static final int MIN_TITLE = 3, MAX_TITLE = 80;
    public static final int MIN_DESCRIPTION = 10, MAX_DESCRIPTION = 2000;
    public static final int MAX_NOTES = 1000;
    public static final int MIN_REASON = 3, MAX_NOTE = 500;
    public static final int MAX_DEADLINE_DAYS = 366;

    private static final int MAX_IMAGE_BYTES = 512 << 10;
    private static final int UPLOAD_SIDE = 1280;
    /** Largest picture the server accepts, with some room for later. */
    private static final long MAX_IMAGE_PIXELS = 4096L * 4096;
    private static final int THUMBNAIL_SIDE = 320;
    private static final int KEPT_THUMBNAILS = 200;
    private static final int KEPT_IMAGES = 12;
    private static final int KEPT_SCHEMATICS = 24;
    private static final long FRESH_MS = 5 * 60_000;
    private static final long ORDER_FRESH_MS = 60_000;
    /** Files of orders never change, a new one gets a new id. */
    private static final DiskCache FILES = DiskCache.of("orders", 96L << 20);

    /** Orders of one kind. Pages are added while the player scrolls. */
    public static final class OrderList {
        private interface Source {
            JsonObject load(int page) throws IOException;
        }

        private final Source source;
        private List<BuildOrder> orders = new ArrayList<>();
        private int pages;
        private boolean started;
        private boolean loading;
        private boolean more;
        private String problem;
        private long loadedAt;
        private int generation;

        private OrderList(Source source) { this.source = source; }

        public List<BuildOrder> orders() { return orders; }
        public boolean isLoading() { return loading; }
        public boolean hasMore() { return more; }
        public String problem() { return problem; }
    }

    /** What the customer enters. A deadline of 0 means that there is none. */
    public record Offer(OrderType type, String title, String description, String notes, int quantity, OrderType.PriceMode priceMode,
                        long price, long deadline) {
        private JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("type", type.id);
            json.addProperty("title", title);
            json.addProperty("description", description);
            json.addProperty("notes", notes);
            json.addProperty("quantity", quantity);
            json.addProperty("price_mode", priceMode.id);
            json.addProperty("price", price);
            if (deadline == 0) json.add("deadline", JsonNull.INSTANCE);
            else json.addProperty("deadline", deadline);
            return json;
        }
    }

    /** A checked file that is ready to be sent. {@code thumbnail} belongs to pictures and {@code blocks} to schematics. */
    public record Upload(String name, byte[] data, PixelImage thumbnail, BlockGrid blocks) {
        public boolean image() { return thumbnail != null; }
    }

    /** A file of an order while it is loaded and afterwards. */
    public static final class Download<T> {
        private T content;
        private String problem;

        public T content() { return content; }
        public boolean isLoading() { return content == null && problem == null; }
        public String problem() { return problem; }

        void finish(T content, String problem) {
            this.content = content;
            this.problem = problem;
        }
    }

    /** The blocks of a schematic for looking at them. */
    public record Model(BlockGrid blocks, byte[] file) {}

    private interface Work<T> {
        T run() throws Exception;
    }

    private final MarketStore.Game game;
    private final Executor background;
    private final OrderList all = new OrderList(page -> OrderApi.open(null, page));
    private final Map<OrderType, OrderList> byType = new EnumMap<>(OrderType.class);
    private final OrderList given = new OrderList(page -> OrderApi.mine(true, page));
    private final OrderList taken = new OrderList(page -> OrderApi.mine(false, page));
    private final Map<String, Long> checkedAt = new LinkedHashMap<>();
    private final Map<String, Download<PixelImage>> thumbnails = cache(KEPT_THUMBNAILS);
    private final Map<String, Download<PixelImage>> images = cache(KEPT_IMAGES);
    /** One schematic may need a lot of memory, so only the last one stays. */
    private final Map<String, Download<Model>> models = cache(1);
    /** The files themselves are small. With them an order from the list opens without another request. */
    private final Map<String, byte[]> schematics = cache(KEPT_SCHEMATICS);
    private final OrderCovers covers = new OrderCovers();

    public OrderStore(MarketStore.Game game, Executor background) {
        this.game = game;
        this.background = background;
        for (OrderType type : OrderType.values()) byType.put(type, new OrderList(page -> OrderApi.open(type, page)));
        OrderAlerts.onUpdate(this::put);
    }

    static <T> Map<String, T> cache(int size) {
        return new LinkedHashMap<>(16, 0.75F, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, T> eldest) { return size() > size; }
        };
    }

    /** Does the work on another thread and reports either a result or a problem on the game thread. */
    private <T> void run(Work<T> work, BiConsumer<T, Throwable> done) {
        try {
            background.execute(() -> {
                T result = null;
                Throwable failure = null;
                try {
                    result = work.run();
                } catch (Exception | OutOfMemoryError | StackOverflowError e) {
                    failure = e;
                }
                T finished = result;
                Throwable problem = failure;
                game.execute(() -> done.accept(finished, problem));
            });
        } catch (RuntimeException shuttingDown) {
            done.accept(null, shuttingDown);
        }
    }

    private static String describe(Throwable failure) {
        return failure instanceof OutOfMemoryError ? Ui.t("orders.file.no_memory") : MarketStore.describe(failure);
    }

    public boolean isCustomer(BuildOrder order) { return order.customerId().equalsIgnoreCase(game.playerId()); }
    public boolean isContractor(BuildOrder order) { return !order.contractorId().isEmpty() && order.contractorId().equalsIgnoreCase(game.playerId()); }
    private boolean isInvolved(BuildOrder order) { return isCustomer(order) || isContractor(order); }

    /** Why orders cannot be created right now, or null. */
    public String uploadProblem() { return game.uploadProblem(); }

    // ---- Lists -----------------------------------------------------------------------------------------------

    /** Open orders of everyone. Starts loading them when needed. */
    public OrderList open(OrderType type) {
        if (type == null) return started(all);
        OrderList list = byType.get(type);
        if (!list.loading && all.started && !all.loading && !all.more && all.problem == null && all.loadedAt > list.loadedAt) {
            // The complete list is here, so this part of it needs no request of its own.
            list.orders = new ArrayList<>(all.orders.stream().filter(order -> order.type() == type).toList());
            list.started = true;
            list.more = false;
            list.problem = null;
            list.loadedAt = all.loadedAt;
        }
        return started(list);
    }

    /** Orders of the player as customer or as contractor. */
    public OrderList mine(boolean asCustomer) { return started(asCustomer ? given : taken); }

    private OrderList started(OrderList list) {
        if (!list.started) load(list, 0);
        return list;
    }

    /** Asks again when the list was opened anew and is not fresh any more. */
    public void refreshOld(OrderList list) {
        if (list.started && System.currentTimeMillis() - list.loadedAt > FRESH_MS) reload(list);
    }

    public void reload(OrderList list) {
        if (list.loading) return;
        thumbnails.values().removeIf(picture -> picture.problem != null);
        covers.forgetFailed();
        load(list, 0);
    }

    public void loadMore(OrderList list) {
        if (!list.loading && list.more) load(list, list.pages);
    }

    private void load(OrderList list, int page) {
        int generation = ++list.generation;
        list.started = true;
        list.loading = true;
        list.problem = null;
        run(() -> list.source.load(page), (result, failure) -> {
            if (generation != list.generation) return;
            list.loading = false;
            list.loadedAt = System.currentTimeMillis();
            if (failure != null) {
                list.problem = describe(failure);
                return;
            }
            List<BuildOrder> orders = page == 0 ? new ArrayList<>() : new ArrayList<>(list.orders);
            for (BuildOrder order : decode(result)) {
                OrderAlerts.learn(order);
                // New orders move the others to the next page, so some arrive twice.
                orders.removeIf(old -> old.id().equals(order.id()));
                orders.add(order);
            }
            list.orders = orders;
            list.pages = page + 1;
            list.more = hasMore(result);
        });
    }

    static boolean hasMore(JsonObject page) { return MarketOffer.hasValue(page, "has_more") && page.get("has_more").getAsBoolean(); }

    static List<BuildOrder> decode(JsonObject page) {
        List<BuildOrder> orders = new ArrayList<>();
        if (!page.has("orders") || !page.get("orders").isJsonArray()) return orders;
        for (JsonElement value : page.getAsJsonArray("orders")) {
            BuildOrder order = value.isJsonObject() ? BuildOrder.read(value.getAsJsonObject()) : null;
            if (order != null) orders.add(order);
        }
        return orders;
    }

    public static List<BuildOrder> search(OrderList list, String input) {
        String query = input.strip().toLowerCase(Locale.ROOT);
        return query.isEmpty() ? list.orders : list.orders.stream().filter(order -> order.searchText().contains(query)).toList();
    }

    private List<OrderList> openLists() {
        List<OrderList> lists = new ArrayList<>(byType.values());
        lists.add(all);
        return lists;
    }

    /** Shows the new state of an order in every list. */
    private void put(BuildOrder order) {
        for (OrderList list : openLists()) {
            boolean belongs = order.status() == BuildOrder.Status.OPEN && (list == all || byType.get(order.type()) == list);
            put(list, order, belongs && list.started);
        }
        put(given, order, isCustomer(order) && given.started);
        put(taken, order, isContractor(order) && taken.started);
        checkedAt.put(order.id(), System.currentTimeMillis());
    }

    private static void put(OrderList list, BuildOrder order, boolean belongs) {
        int place = -1;
        for (int i = 0; i < list.orders.size(); i++) if (list.orders.get(i).id().equals(order.id())) place = i;
        if (place >= 0 && belongs) list.orders.set(place, order);
        else if (place >= 0) list.orders.remove(place);
        else if (belongs) list.orders.addFirst(order);
    }

    private void forget(String id) {
        for (OrderList list : openLists()) list.orders.removeIf(order -> order.id().equals(id));
        given.orders.removeIf(order -> order.id().equals(id));
        taken.orders.removeIf(order -> order.id().equals(id));
    }

    // ---- One order -------------------------------------------------------------------------------------------

    /**
     * Asks for the current state of an order that was opened.
     *
     * @param done receives the order, or null and a problem. Without both the order is not available any more.
     */
    public void refresh(BuildOrder order, boolean force, BiConsumer<BuildOrder, String> done) {
        // The other player may have done something in the meantime, but the orders of strangers hardly change.
        if (!force && !isInvolved(order)
                && System.currentTimeMillis() - checkedAt.getOrDefault(order.id(), 0L) < ORDER_FRESH_MS) {
            return;
        }
        checkedAt.put(order.id(), System.currentTimeMillis());
        boolean signedIn = isInvolved(order);
        run(() -> OrderApi.order(order.id(), signedIn), (result, failure) -> {
            if (failure == null) finished(result, done);
            else if (isGone(failure)) {
                forget(order.id());
                done.accept(null, null);
            } else done.accept(null, describe(failure));
        });
    }

    private static boolean isGone(Throwable failure) {
        return failure instanceof OrderApi.RefusedException refused && refused.code.equals("order_not_found");
    }

    private void finished(JsonObject result, BiConsumer<BuildOrder, String> done) {
        BuildOrder changed = BuildOrder.read(result);
        if (changed != null) {
            put(changed);
            OrderAlerts.learn(changed);
        }
        done.accept(changed, changed == null ? Ui.t("market.error.invalid") : null);
    }

    /** Every method below reports the new state of the order, or null and what went wrong. */
    public void accept(BuildOrder order, BiConsumer<BuildOrder, String> done) {
        JsonObject body = new JsonObject();
        body.addProperty("revision", order.revision());
        act(order, "accept", body, done);
    }

    public void withdraw(BuildOrder order, String note, BiConsumer<BuildOrder, String> done) { act(order, "withdraw", note(note), done); }
    public void reopen(BuildOrder order, BiConsumer<BuildOrder, String> done) { act(order, "reopen", new JsonObject(), done); }
    public void confirm(BuildOrder order, BiConsumer<BuildOrder, String> done) { act(order, "confirm", new JsonObject(), done); }
    public void reject(BuildOrder order, String reason, BiConsumer<BuildOrder, String> done) { act(order, "reject", note(reason), done); }
    public void submit(BuildOrder order, String note, BiConsumer<BuildOrder, String> done) { act(order, "submit", note(note), done); }
    public void abandon(BuildOrder order, String note, BiConsumer<BuildOrder, String> done) { act(order, "abandon", note(note), done); }
    /** Only notes that the payment took place in the game. */
    public void paid(BuildOrder order, BiConsumer<BuildOrder, String> done) { act(order, "paid", new JsonObject(), done); }

    public void progress(BuildOrder order, int percent, String note, BiConsumer<BuildOrder, String> done) {
        JsonObject body = note(note);
        body.addProperty("progress", percent);
        act(order, "progress", body, done);
    }

    private static JsonObject note(String text) {
        JsonObject body = new JsonObject();
        body.addProperty("note", text.strip());
        return body;
    }

    private void act(BuildOrder order, String action, JsonObject body, BiConsumer<BuildOrder, String> done) {
        run(() -> OrderApi.act(order.id(), action, body), (result, failure) -> {
            if (failure == null) {
                finished(result, done);
                return;
            }
            if (isGone(failure)) forget(order.id());
            // Another player may have been faster, so the next look asks the server.
            checkedAt.remove(order.id());
            done.accept(null, describe(failure));
        });
    }

    // ---- Creating and editing --------------------------------------------------------------------------------

    /** The order becomes visible when all files have arrived. Unfinished ones are removed by the server. */
    public void create(Offer offer, List<Upload> uploads, BiConsumer<BuildOrder, String> done) {
        JsonObject body = offer.toJson();
        run(() -> {
            String id = MarketOffer.text(OrderApi.create(body), "id");
            if (id.isEmpty()) throw new IOException(Ui.t("market.error.invalid"));
            for (Upload upload : uploads) OrderApi.upload(id, upload.name(), upload.data());
            return OrderApi.act(id, "publish", new JsonObject());
        }, (result, failure) -> {
            if (failure == null) finished(result, done);
            else done.accept(null, describe(failure));
        });
    }

    /** @param removed files of the order that are not wanted any more */
    public void edit(BuildOrder order, Offer offer, List<BuildOrder.Attachment> removed, List<Upload> uploads,
                     BiConsumer<BuildOrder, String> done) {
        JsonObject body = offer.toJson();
        run(() -> {
            OrderApi.edit(order.id(), body);
            for (BuildOrder.Attachment file : removed) {
                try {
                    OrderApi.removeFile(order.id(), file.id());
                } catch (OrderApi.RefusedException e) {
                    // It is already gone when an earlier attempt stopped half way.
                    if (!e.code.equals("file_not_found")) throw e;
                }
            }
            for (Upload upload : uploads) OrderApi.upload(order.id(), upload.name(), upload.data());
            return OrderApi.order(order.id(), true);
        }, (result, failure) -> {
            if (failure == null) {
                finished(result, done);
                return;
            }
            checkedAt.remove(order.id());
            done.accept(null, describe(failure));
        });
    }

    /** Reads and checks a file of the player before it is attached. */
    public void prepare(Path path, BiConsumer<Upload, String> done) {
        run(() -> {
            String name = path.getFileName().toString();
            return ImageLoader.isImage(path) ? prepareImage(path, name) : prepareSchematic(path, name);
        }, (upload, failure) -> done.accept(upload, failure == null ? null : describeFile(failure)));
    }

    private static Upload prepareImage(Path path, String name) throws IOException {
        PixelImage image = ImageLoader.read(path);
        ImageEncoder.Encoded encoded = ImageEncoder.encode(image, UPLOAD_SIDE, MAX_IMAGE_BYTES);
        return new Upload(title(name) + (encoded.jpeg() ? ".jpg" : ".png"), encoded.data(), ImageTools.thumbnail(image, THUMBNAIL_SIDE), null);
    }

    private static Upload prepareSchematic(Path path, String name) throws IOException {
        SchematicFormat format = SchematicFormat.of(name);
        if (format == null) throw new IOException("Not a schematic");
        if (Files.size(path) > SchematicPreview.MAX_FILE_SIZE) throw new SchematicPreview.TooBigException();
        byte[] data = Files.readAllBytes(path);
        return new Upload(title(name) + format.extension, data, null, SchematicPreview.read(data, format));
    }

    /** File name without its ending, short enough for the server and free of characters that no system likes. */
    private static String title(String name) {
        String title = name.substring(0, name.lastIndexOf('.')).replaceAll("[\\p{Cntrl}§/\\\\:*?\"<>|]", "_").strip();
        if (title.length() > 60) title = title.substring(0, Character.isHighSurrogate(title.charAt(59)) ? 59 : 60).strip();
        return title.isEmpty() ? "Datei" : title;
    }

    private static String describeFile(Throwable failure) {
        if (failure instanceof OutOfMemoryError) return Ui.t("orders.file.no_memory");
        if (failure instanceof SchematicPreview.TooBigException) return Ui.t("orders.file.schematic_too_big");
        if (failure instanceof ImageLoader.TooBigException) return Ui.t("orders.file.image_too_big");
        return Ui.t("orders.file.damaged");
    }

    // ---- Files of orders -------------------------------------------------------------------------------------

    private static String fileKey(BuildOrder.Attachment file) { return MarketAuth.getApiBase() + "\n" + file.id(); }

    /** The file from an earlier visit, or null. */
    private static byte[] stored(BuildOrder.Attachment file) {
        byte[] data = FILES.get(fileKey(file));
        if (data != null) FILES.touch(fileKey(file));
        return data;
    }

    /** A small copy of a picture. May be called in every frame. */
    public Download<PixelImage> thumbnail(BuildOrder order, BuildOrder.Attachment file) {
        return thumbnails.computeIfAbsent(file.id(), id -> {
            Download<PixelImage> small = new Download<>();
            loadImage(order, file, small);
            return small;
        });
    }

    public Download<PixelImage> image(BuildOrder order, BuildOrder.Attachment file) {
        Download<PixelImage> known = images.get(file.id());
        if (known != null) return known;
        Download<PixelImage> small = thumbnails.computeIfAbsent(file.id(), id -> new Download<>());
        loadImage(order, file, small);
        return images.get(file.id());
    }

    /** Fills both sizes, because the server only has the large one. */
    private void loadImage(BuildOrder order, BuildOrder.Attachment file, Download<PixelImage> small) {
        Download<PixelImage> large = new Download<>();
        images.put(file.id(), large);
        boolean signedIn = needsAccount(order);
        run(() -> {
            PixelImage image;
            byte[] stored = stored(file), data = stored != null ? stored : OrderApi.file(order.id(), file.id(), signedIn);
            try {
                image = ImageLoader.decode(data, MAX_IMAGE_PIXELS);
                if (stored == null) FILES.put(fileKey(file), data);
            } catch (IOException e) {
                throw new IOException(Ui.t("orders.file.damaged"), null);
            }
            return new PixelImage[]{image, ImageTools.thumbnail(image, THUMBNAIL_SIDE)};
        }, (result, failure) -> {
            if (failure != null) large.problem = small.problem = describe(failure);
            else {
                large.content = result[0];
                small.content = result[1];
                small.problem = null;
            }
        });
    }

    /** The blocks of a schematic. May be called in every frame. */
    public Download<Model> model(BuildOrder order, BuildOrder.Attachment file) {
        return models.computeIfAbsent(file.id(), id -> loadModel(order, file));
    }

    /** A picture of a schematic from above one corner. May be called in every frame. */
    public Download<PixelImage> cover(BuildOrder order, BuildOrder.Attachment file, Function<BlockState, Look> lookSource) {
        return covers.get(file.id(), lookSource, () -> {
            Download<Model> opened = models.get(file.id());
            return opened != null && opened.problem == null ? opened : loadModel(order, file);
        });
    }

    private Download<Model> loadModel(BuildOrder order, BuildOrder.Attachment file) {
        Download<Model> model = new Download<>();
        boolean signedIn = needsAccount(order);
        byte[] known = schematics.get(file.id());
        run(() -> {
            SchematicFormat format = SchematicFormat.of(file.name());
            if (format == null) throw new IOException(Ui.t("orders.file.damaged"));
            byte[] stored = known != null ? known : stored(file), data = stored != null ? stored : OrderApi.file(order.id(), file.id(), signedIn);
            try {
                Model read = new Model(SchematicPreview.read(data, format), data);
                if (stored == null) FILES.put(fileKey(file), data);
                return read;
            } catch (SchematicPreview.TooBigException e) {
                throw new IOException(Ui.t("orders.file.schematic_too_big"), null);
            } catch (IOException e) {
                throw new IOException(Ui.t("orders.file.damaged"), null);
            }
        }, (result, failure) -> {
            if (failure == null) schematics.put(file.id(), result.file());
            model.finish(result, failure == null ? null : describe(failure));
        });
        return model;
    }

    /** Tries again to load a file that did not arrive. */
    public void retry(BuildOrder.Attachment file) {
        models.remove(file.id());
        images.remove(file.id());
        thumbnails.remove(file.id());
        covers.forget(file.id());
    }

    private boolean needsAccount(BuildOrder order) { return order.status() != BuildOrder.Status.OPEN && isInvolved(order); }

    /**
     * Writes the template of an order into a temporary file, so that the library can import it.
     *
     * @param done receives the file, or null when it could not be written. The file has to be deleted afterwards.
     */
    public void export(Model model, BuildOrder.Attachment file, Consumer<Path> done) {
        run(() -> {
            SchematicFormat format = SchematicFormat.of(file.name());
            Path folder = Files.createTempDirectory("opmatica");
            // The name comes from another player, so nothing of it may lead to another folder.
            return Files.write(folder.resolve(title(file.name()) + format.extension), model.file());
        }, (path, failure) -> done.accept(path));
    }
}
