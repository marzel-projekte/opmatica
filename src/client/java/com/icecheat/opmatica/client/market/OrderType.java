package com.icecheat.opmatica.client.market;

import com.icecheat.opmatica.client.ui.core.Icon;

import java.util.List;

/**
 * The kinds of build orders and how they may be paid. To add a kind, add it here and to ORDER_TYPES in the server,
 * and its texts under {@code opmatica.ui.orders.type.<id>} and {@code opmatica.ui.orders.quantity.<id>}.
 */
public enum OrderType {
    MAPART("mapart", Icon.MAP, PriceMode.PER_MAP),
    SCHEMATIC("schematic", Icon.BOX, PriceMode.FIXED, PriceMode.PER_PIECE),
    GENERAL("general", Icon.HAMMER, PriceMode.TOTAL);

    public enum PriceMode {
        PER_MAP("per_map", true),
        FIXED("fixed", false),
        PER_PIECE("per_piece", true),
        TOTAL("total", false);

        public final String id;
        /** The price is multiplied with the quantity. */
        public final boolean perUnit;

        PriceMode(String id, boolean perUnit) {
            this.id = id;
            this.perUnit = perUnit;
        }

        public long total(long price, long quantity) { return perUnit ? price * quantity : price; }

        static PriceMode of(String id) {
            for (PriceMode mode : values()) if (mode.id.equals(id)) return mode;
            return TOTAL;
        }
    }

    public final String id;
    public final Icon icon;
    public final List<PriceMode> priceModes;

    OrderType(String id, Icon icon, PriceMode... priceModes) {
        this.id = id;
        this.icon = icon;
        this.priceModes = List.of(priceModes);
    }

    /** Null for a kind that only a newer version of the mod knows. */
    static OrderType of(String id) {
        for (OrderType type : values()) if (type.id.equals(id)) return type;
        return null;
    }
}
