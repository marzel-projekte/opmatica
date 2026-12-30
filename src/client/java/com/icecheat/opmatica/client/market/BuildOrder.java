package com.icecheat.opmatica.client.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A build order as the server describes it. Times are in seconds, and 0 stands for "never".
 *
 * @param contractorId         empty as long as nobody has taken the order
 * @param progress             from 0 to 100
 * @param progressNote         the last message of the contractor
 * @param statusNote           reason for a rejection or a cancellation
 * @param cancelledByCustomer  only meaningful for cancelled orders
 * @param revision             changes when the customer edits the offer, so that nobody accepts something else than they have read
 */
public record BuildOrder(String id, String customerId, String customer, String contractorId, String contractor, OrderType type,
                         String title, String description, String notes, int quantity, OrderType.PriceMode priceMode, long price,
                         long total, long deadline, Status status, int progress, String progressNote, String statusNote,
                         boolean cancelledByCustomer, int revision, long publishedAt, boolean customerPaid, boolean contractorPaid,
                         List<Attachment> files, String searchText) {

    public enum Status {
        OPEN, ACCEPTED, IN_PROGRESS, SUBMITTED, COMPLETED, CANCELLED, REJECTED;

        public String id() { return name().toLowerCase(Locale.ROOT); }
    }

    /** @param width size of the picture in pixels, or of the schematic in blocks */
    public record Attachment(String id, boolean image, String name, int size, int width, int height, int length) {}

    /** Returns null when this version of the mod does not understand the order. */
    static BuildOrder read(JsonObject json) {
        OrderType type = OrderType.of(text(json, "type"));
        Status status = null;
        for (Status value : Status.values()) if (value.id().equals(text(json, "status"))) status = value;
        String id = text(json, "id");
        if (type == null || status == null || id.isEmpty()) return null;
        List<Attachment> files = new ArrayList<>();
        if (json.has("files") && json.get("files").isJsonArray()) {
            for (JsonElement value : json.getAsJsonArray("files")) {
                if (!value.isJsonObject()) continue;
                JsonObject file = value.getAsJsonObject();
                files.add(new Attachment(text(file, "id"), text(file, "kind").equals("image"), text(file, "name"), (int) number(file, "size"),
                        (int) number(file, "width"), (int) number(file, "height"), (int) number(file, "length")));
            }
        }
        String title = text(json, "title"), customer = text(json, "customer_name"), contractor = text(json, "contractor_name");
        String description = text(json, "description");
        return new BuildOrder(id, text(json, "customer_id"), customer, text(json, "contractor_id"), contractor, type, title, description,
                text(json, "notes"), (int) number(json, "quantity"), OrderType.PriceMode.of(text(json, "price_mode")), number(json, "price"),
                number(json, "total"), number(json, "deadline"), status, (int) Math.clamp(number(json, "progress"), 0, 100),
                text(json, "progress_note"), text(json, "status_note"), text(json, "cancelled_by").equals("customer"),
                (int) number(json, "revision"), number(json, "published_at"), number(json, "customer_paid_at") > 0,
                number(json, "contractor_paid_at") > 0, List.copyOf(files),
                String.join("\n", title, customer, contractor, description).toLowerCase(Locale.ROOT));
    }

    /** Minecraft would read formatting codes in the texts of other players. */
    private static String text(JsonObject json, String key) { return MarketOffer.text(json, key).replaceAll("§.?", ""); }

    private static long number(JsonObject json, String key) {
        return MarketOffer.hasValue(json, key) && json.getAsJsonPrimitive(key).isNumber() ? json.get(key).getAsLong() : 0;
    }

    public Attachment schematic() { return files.stream().filter(file -> !file.image()).findFirst().orElse(null); }
    public List<Attachment> images() { return files.stream().filter(Attachment::image).toList(); }
}
