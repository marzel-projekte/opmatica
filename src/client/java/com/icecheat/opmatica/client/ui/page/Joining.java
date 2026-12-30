package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.net.Online;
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

/** The way into a room, wherever it begins. The schematic comes from the room, so nobody needs to have one open. */
final class Joining {
    private final HubHost host;
    private final Overlay overlay;

    Joining(HubHost host, Overlay overlay) {
        this.host = host;
        this.overlay = overlay;
    }

    /** Runs something that needs the server for building together, or asks for the permission first. */
    void whenAllowed(Runnable action) {
        if (Online.isAllowed(Online.Service.TOGETHER)) {
            action.run();
            return;
        }
        overlay.show(new Overlay.Dialog(Ui.t("online.together"), Ui.t("together.allow_text"), Ui.t("together.allow"), false, null, ignored -> {
            OnlineSection.allow(Online.Service.TOGETHER);
            action.run();
            return null;
        }));
    }

    void askForCode() {
        whenPossible(() -> overlay.show(new Overlay.Dialog(Ui.t("together.join_title"),
                Ui.t("together.join_text") + " " + Ui.t("creative.confirm_text"), Ui.t("together.enter"), false, new TextField(12),
                Ui.t("player.confirm_check"), entered -> {
            if (!Room.isCode(entered)) return describe(entered);
            host.joinTogether(entered);
            return null;
        })));
    }

    /** Enters a room whose code is already known. */
    void enter(String code) {
        if (!Room.isCode(code)) {
            if (code.isBlank()) overlay.notice(describe(code), false);
            else showFailure(code, describe(code));
            return;
        }
        whenPossible(() -> overlay.show(new Overlay.Dialog(Ui.t("creative.confirm_title"), Ui.t("creative.confirm_text"), Ui.t("together.enter"),
                false, null, Ui.t("player.confirm_check"), ignored -> {
            host.joinTogether(code);
            return null;
        })));
    }

    /** Enters a public room as a guest. */
    void enter(PublicRooms.Entry room) {
        whenPossible(() -> overlay.show(new Overlay.Dialog(Ui.t("together.public.enter_title", room.owner()), Ui.t("together.public.enter_text"),
                Ui.t("together.public.enter"), false, null, Ui.t("player.confirm_check"), ignored -> {
            host.joinTogether(room.door());
            return null;
        })));
    }

    /** Stays until the player has read it, and lets them try again with the same code or another one. */
    void showFailure(String code, String reason) {
        // A public room has none.
        if (code == null) {
            overlay.notice(reason, false);
            return;
        }
        TextField again = new TextField(12);
        again.set(code);
        overlay.show(new Overlay.Dialog(Ui.t("together.failed_title"), reason, Ui.t("together.try_again"), false, again, entered -> {
            if (!Room.isCode(entered)) return describe(entered);
            // The player has already agreed to everything else.
            whenPossible(() -> host.joinTogether(entered));
            return null;
        }));
    }

    private static String describe(String wrongCode) {
        return wrongCode.isBlank() ? Ui.t("together.code_missing") : Ui.t("together.no_code", wrongCode.strip());
    }

    private void whenPossible(Runnable action) {
        whenAllowed(() -> {
            if (host.playerMode().player().position() == null) overlay.notice(Ui.t("player.no_world"), false);
            else overlay.replaceSchematic(host, action);
        });
    }

    /** Shows that the schematic is on its way. Returns the used height. */
    float renderProgress(Ui ui, float x, float y, float width) {
        ui.text(Ui.t("together.joining"), TextStyle.BODY, x + 2, y + 8, Theme.TEXT_SECONDARY);
        if (ui.actionButton("together/cancel", new Rect(x, y + 22, width, 34), Icon.CLOSE, Ui.t("dialog.cancel"), true)) Room.cancelJoining();
        return 56;
    }
}
