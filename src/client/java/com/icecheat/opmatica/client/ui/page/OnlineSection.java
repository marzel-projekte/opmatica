package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.market.PlayerList;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.net.Online.Service;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.update.ModUpdate;

/** A switch for every kind of request, with what is sent and to whom. Part of the question at the first start and of the settings. */
public final class OnlineSection {
    private static final float INSET = 20;

    private static float textWidth(float width) { return width - 2 * INSET - Ui.TOGGLE_WIDTH - 20; }

    private static String text(Service service) { return Ui.t("online." + service.id() + ".text"); }

    private static float rowHeight(Ui ui, Service service, float width) {
        return 45 + ui.paragraphHeight(text(service), TextStyle.CAPTION, textWidth(width));
    }

    public static float height(Ui ui, float width) {
        float height = 0;
        for (Service service : Service.values()) height += rowHeight(ui, service, width);
        return height;
    }

    /**
     * @param area      place and width, the height follows from the texts
     * @param onChanged called after a switch was used
     * @return the bottom of the card
     */
    public static float render(Ui ui, Rect area, Runnable onChanged) {
        Rect card = new Rect(area.x(), area.y(), area.w(), height(ui, area.w()));
        ui.card(card);
        float y = card.y(), x = card.x() + INSET, width = textWidth(card.w());
        for (Service service : Service.values()) {
            float height = rowHeight(ui, service, card.w());
            if (y > card.y()) ui.line(x, y, card.w() - 2 * INSET);
            ui.textFit(Ui.t("online." + service.id()), TextStyle.LABEL, x, y + 20, width, Theme.TEXT);
            ui.paragraph(text(service), TextStyle.CAPTION, x, y + 39, width, Theme.TEXT_SECONDARY);
            boolean on = Online.isChosen(service);
            if (ui.toggle("online/" + service.id(), card.right() - INSET - Ui.TOGGLE_WIDTH, y + (height - Ui.TOGGLE_HEIGHT) / 2, on)) {
                Online.choose(service, !on);
                onChanged.run();
            }
            y += height;
        }
        return card.bottom();
    }

    /** The player has agreed outside of the settings. */
    public static void allow(Service service) {
        Online.choose(service, true);
        Online.accept();
        ConfigManager.save();
        changed();
    }

    /** Lets the rest of the mod follow a new choice. */
    public static void changed() {
        if (Online.isAllowed(Service.UPDATES)) ModUpdate.permissionGiven();
        if (!Online.isAllowed(Service.TOGETHER)) Room.leave();
        if (!Online.isAllowed(Service.MARKET) && !Online.isAllowed(Service.ORDERS) && !Online.isAllowed(Service.TOGETHER)
                && !Online.isAllowed(Service.REPORTS) && !Online.isAllowed(Service.PLAYERS)) MarketAuth.forget();
        PlayerList.report();
    }

    private OnlineSection() {}
}
