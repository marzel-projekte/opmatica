package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.config.ConfigData.KnownRoom;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.together.KnownRooms;
import com.icecheat.opmatica.client.together.PublicRooms;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;

/** Entering a room with its code, and all rooms in which the player has been before. */
public final class TogetherPage implements Page {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault());
    private static final float ROW = 62, CODE_WIDTH = 220;

    private final HubHost host;
    private final Overlay overlay;
    private final Joining joining;
    private final TextField code = new TextField(12);

    public TogetherPage(HubHost host, Overlay overlay) {
        this.host = host;
        this.overlay = overlay;
        joining = new Joining(host, overlay);
    }

    @Override public String id() { return "together"; }
    @Override public Icon icon() { return Icon.USER; }

    @Override
    public float render(Ui ui, Rect area) {
        float y = area.y() + 4;
        ui.text(Ui.t("together.join_title"), TextStyle.HEADLINE, area.x() + 2, y + 10, Theme.TEXT);
        y += 26;
        y += ui.paragraph(Ui.t("together.page_text"), TextStyle.BODY, area.x() + 2, y + 8, area.w() - 4, Theme.TEXT_SECONDARY) + 12;
        if (Room.isJoining()) {
            y += joining.renderProgress(ui, area.x(), y, CODE_WIDTH);
        } else {
            boolean entered = ui.textField("together/code", new Rect(area.x(), y, CODE_WIDTH, 38), code, null, Ui.t("together.code_hint"));
            String label = Ui.t("together.enter");
            entered |= ui.button("together/enter", new Rect(area.x() + CODE_WIDTH + 10, y, ui.buttonWidth(label), 38), label, Ui.ButtonStyle.ACCENT);
            if (entered) joining.enter(code.text());
            y += 38;
        }
        y = renderPublic(ui, area, y + 30) + 22;

        ui.text(Ui.t("together.rooms"), TextStyle.HEADLINE, area.x() + 2, y + 10, Theme.TEXT);
        y += 26;
        List<KnownRoom> rooms = List.copyOf(KnownRooms.all());
        y += ui.paragraph(Ui.t(rooms.isEmpty() ? "together.no_rooms" : "together.rooms_text"), TextStyle.BODY, area.x() + 2, y + 8, area.w() - 4,
                Theme.TEXT_SECONDARY) + 12;
        for (KnownRoom room : rooms) {
            Rect card = new Rect(area.x(), y, area.w(), ROW);
            if (ui.visible(card)) renderRoom(ui, card, room);
            y += ROW + 8;
        }
        return y - area.y();
    }

    /** Returns where it ends. */
    private float renderPublic(Ui ui, Rect area, float y) {
        boolean allowed = Online.isAllowed(Online.Service.TOGETHER);
        ui.text(Ui.t("together.public.title"), TextStyle.HEADLINE, area.x() + 2, y + 10, Theme.TEXT);
        if (allowed) {
            PublicRooms.load(false);
            Rect refresh = new Rect(area.right() - 34, y - 5, 30, 30);
            if (ui.quietButton("public/refresh", refresh, Icon.REFRESH, Ui.t("together.public.refresh"), Theme.TEXT_SECONDARY, !PublicRooms.isLoading())) PublicRooms.load(true);
        }
        y += 26;
        List<PublicRooms.Entry> rooms = PublicRooms.all();
        String text = !allowed ? "off" : !rooms.isEmpty() ? "text" : PublicRooms.isLoading() ? "loading" : PublicRooms.hasFailed() ? "failed" : "none";
        y += ui.paragraph(Ui.t("together.public." + text), TextStyle.BODY, area.x() + 2, y + 8, area.w() - 4, Theme.TEXT_SECONDARY) + 12;
        if (!allowed) {
            String label = Ui.t("together.allow");
            if (ui.button("public/allow", new Rect(area.x(), y, ui.buttonWidth(label), 34), label, Ui.ButtonStyle.NEUTRAL)) joining.whenAllowed(() -> {});
            return y + 42;
        }
        for (PublicRooms.Entry room : rooms) {
            Rect card = new Rect(area.x(), y, area.w(), ROW);
            if (ui.visible(card)) renderPublic(ui, card, room);
            y += ROW + 8;
        }
        return y;
    }

    private void renderPublic(Ui ui, Rect card, PublicRooms.Entry room) {
        ui.card(card);
        String label = Ui.t("together.public.enter");
        float width = ui.buttonWidth(label), x = card.x() + 16;
        Rect enter = new Rect(card.right() - 14 - width, card.centerY() - 16, width, 32);
        ui.textFit(room.title().isEmpty() ? room.owner() : room.title(), TextStyle.LABEL, x, card.centerY() - 10, enter.x() - x - 12, Theme.TEXT);
        ui.textFit(Ui.t("together.room_of", room.owner()) + " · " + Ui.t("together.public.players", room.players(), room.places()), TextStyle.CAPTION, x,
                card.centerY() + 11, enter.x() - x - 12, Theme.TEXT_SECONDARY);
        if (ui.button("public/" + room.id(), enter, label, Ui.ButtonStyle.NEUTRAL) && !Room.isJoining()) joining.enter(room);
    }

    /** Says why the room could not be entered. The code can be corrected right there. */
    public void showFailure(Room.Failure failure) { joining.showFailure(failure.code(), failure.reason().getString()); }

    private void renderRoom(Ui ui, Rect card, KnownRoom room) {
        ui.card(card);
        String id = "together/" + room.code, label = Ui.t("together.go_in");
        Rect trash = new Rect(card.right() - 44, card.centerY() - 15, 30, 30);
        float width = ui.buttonWidth(label);
        Rect enter = new Rect(trash.x() - 8 - width, card.centerY() - 16, width, 32);
        float x = card.x() + 16, space = enter.x() - x - 12;
        ui.textFit(room.title, TextStyle.LABEL, x, card.centerY() - 10, space, Theme.TEXT);
        String owner = room.owned ? Ui.t("together.own_room") : room.owner == null ? "" : Ui.t("together.room_of", room.owner);
        ui.textFit(room.code + (owner.isEmpty() ? "" : " · " + owner) + " · " + DAY.format(Instant.ofEpochMilli(room.used)), TextStyle.CAPTION, x,
                card.centerY() + 11, space, Theme.TEXT_SECONDARY);
        if (ui.button(id + "/enter", enter, label, Ui.ButtonStyle.NEUTRAL) && !Room.isJoining()) joining.enter(room.code);
        if (ui.quietButton(id + "/remove", trash, Icon.TRASH, Ui.t(room.owned ? "together.delete" : "together.forget"), Theme.TEXT_SECONDARY, true)) {
            if (room.owned) askToDelete(room);
            else KnownRooms.forget(room.code);
        }
    }

    private void askToDelete(KnownRoom room) {
        joining.whenAllowed(() -> overlay.show(new Overlay.Dialog(Ui.t("together.delete_title"), Ui.t("together.delete_text", room.title),
                Ui.t("together.delete"), true, null, ignored -> {
            KnownRooms.delete(room.code, deleted -> overlay.notice(Ui.t(deleted ? "together.deleted" : "together.not_deleted"), deleted));
            return null;
        })));
    }
}
