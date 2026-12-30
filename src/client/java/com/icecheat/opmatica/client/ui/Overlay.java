package com.icecheat.opmatica.client.ui;

import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.util.List;
import java.util.function.Function;

/** Everything that lies above the pages: one dialog or menu at a time and short messages at the bottom. */
public final class Overlay {
    private static final float DIALOG_WIDTH = 400;
    private static final float NOTICE_SECONDS = 4;
    private static final String INPUT_ID = "dialog/input";
    private static final float MENU_ROW = 34, MENU_PADDING = 6;

    /**
     * @param input     text field of the dialog, or null
     * @param condition text that has to be ticked before the dialog can be confirmed, or null
     * @param cancel    label of the button that only closes the dialog
     * @param onConfirm receives the entered text. Returns an error to keep the dialog open, or null to close it.
     */
    public record Dialog(String title, String text, String confirm, boolean dangerous, TextField input,
                         String condition, String cancel, Function<String, String> onConfirm) {
        public Dialog(String title, String text, String confirm, boolean dangerous, TextField input,
                      String condition, Function<String, String> onConfirm) {
            this(title, text, confirm, dangerous, input, condition, Ui.t("dialog.cancel"), onConfirm);
        }

        public Dialog(String title, String text, String confirm, boolean dangerous, TextField input,
                      Function<String, String> onConfirm) {
            this(title, text, confirm, dangerous, input, null, onConfirm);
        }
    }

    /** One line of a menu. */
    public record Action(Icon icon, String label, boolean dangerous, Runnable run) {
        public Action(Icon icon, String label, Runnable run) { this(icon, label, false, run); }
    }

    private Dialog dialog;
    private List<Action> menu;
    private Rect menuAnchor;
    private boolean opened;
    private String error;
    private boolean accepted;

    private String notice = "";
    private boolean noticeGood;
    private long noticeEnd;

    public void show(Dialog dialog) {
        this.dialog = dialog;
        error = null;
        accepted = false;
        opened = true;
    }

    /** @param anchor what the menu belongs to, in the window. The menu opens below or above it. */
    public void showMenu(Rect anchor, List<Action> actions) {
        menu = actions;
        menuAnchor = anchor;
        opened = true;
    }

    public boolean isOpen() { return dialog != null || menu != null; }

    public void close() {
        dialog = null;
        menu = null;
    }

    /**
     * Does something after which another schematic is open, or none. Before that the player agrees to leave the one in
     * which they are, and to lose unsaved changes.
     */
    public void replaceSchematic(HubHost host, Runnable action) {
        if (host.inside() == HubHost.Inside.NO) {
            discardChanges(host.workspace(), action);
            return;
        }
        show(new Dialog(Ui.t("inside.leave_title"), Ui.t("inside.leave_text", host.workspace().info().title()), Ui.t("inside.leave"), false, null, ignored -> {
            host.leaveCreative(() -> discardChanges(host.workspace(), action));
            return null;
        }));
    }

    /** Runs the action at once, or after the player has agreed to lose unsaved changes. */
    public void discardChanges(Workspace workspace, Runnable action) {
        if (!workspace.isChanged()) {
            action.run();
            return;
        }
        show(new Dialog(Ui.t("workspace.discard_title"), Ui.t("workspace.discard_text", workspace.info().title()),
                Ui.t("workspace.discard"), true, null, ignored -> {
            action.run();
            return null;
        }));
    }

    public void notice(String text, boolean good) {
        notice = text;
        noticeGood = good;
        noticeEnd = System.nanoTime() + (long) (NOTICE_SECONDS * 1_000_000_000L);
    }

    void render(Ui ui, Rect window) {
        renderNotice(ui, window);
        if (dialog != null) renderDialog(ui, window);
        else if (menu != null) renderMenu(ui, window);
    }

    private void renderMenu(Ui ui, Rect window) {
        List<Action> current = menu;
        // A quick click goes down and up in one frame and must not close the menu that it has opened.
        boolean fresh = opened;
        if (opened) {
            opened = false;
            ui.setAnimation("menu", 0);
            ui.focus("menu/0");
        }
        float width = 0;
        for (Action action : current) width = Math.max(width, ui.textWidth(action.label(), TextStyle.BODY) + 62);
        float height = current.size() * MENU_ROW + 2 * MENU_PADDING;
        float x = Math.clamp(menuAnchor.right() - width, window.x() + 8, window.right() - width - 8);
        float y = menuAnchor.bottom() + 6;
        if (y + height > window.bottom() - 8) y = Math.max(window.y() + 8, menuAnchor.y() - 6 - height);
        float shown = ui.animate("menu", 1, 22);
        Rect box = new Rect(x, y - (1 - shown) * 6, width, height);
        // Everything else only closes the menu.
        boolean outside = !fresh & ui.pointer("menu/outside", new Rect(0, 0, ui.width(), ui.height())).pressed() && !ui.hovered(box);
        ui.setAlpha(shown);
        ui.popup(box, 12, 20, 0x80000000);
        Action chosen = null;
        for (int i = 0; i < current.size(); i++) {
            Action action = current.get(i);
            Rect row = new Rect(box.x() + MENU_PADDING, box.y() + MENU_PADDING + i * MENU_ROW, width - 2 * MENU_PADDING, MENU_ROW);
            if (ui.hovered(row)) ui.rounded(row, 7, Theme.CONTROL_HOVER);
            ui.icon(action.icon(), row.x() + 17, row.centerY(), 16, action.dangerous() ? Theme.WARNING : Theme.TEXT_SECONDARY);
            ui.textFit(action.label(), TextStyle.BODY, row.x() + 34, row.centerY(), row.w() - 40, action.dangerous() ? Theme.WARNING : Theme.TEXT);
            if (ui.clickable("menu/" + i, row, 7)) chosen = action;
        }
        ui.setAlpha(1);
        if (outside || chosen != null) menu = null;
        if (chosen != null) chosen.run().run();
    }

    private void renderNotice(Ui ui, Rect window) {
        float visible = ui.animate("notice", noticeEnd - System.nanoTime() > 0 && !notice.isEmpty() ? 1 : 0, 14);
        if (visible <= 0) return;
        float textWidth = Math.min(ui.textWidth(notice, TextStyle.LABEL), window.w() - 120);
        float width = textWidth + 54;
        Rect box = new Rect(window.centerX() - width / 2, window.bottom() - 58 + (1 - visible) * 10, width, 38);
        ui.setAlpha(visible);
        ui.popup(box, 19, 16, 0x66000000);
        ui.icon(noticeGood ? Icon.CHECK : Icon.ALERT, box.x() + 23, box.centerY(), 16,
                noticeGood ? Theme.GOOD : Theme.WARNING);
        ui.textFit(notice, TextStyle.LABEL, box.x() + 37, box.centerY(), textWidth + 1, Theme.TEXT);
        ui.setAlpha(1);
    }

    private void renderDialog(Ui ui, Rect window) {
        Dialog current = dialog;
        if (opened) {
            opened = false;
            ui.setAnimation("dialog", 0);
            ui.focus(current.input() == null ? null : INPUT_ID);
        }
        float shown = ui.animate("dialog", 1, 18);
        ui.setAlpha(shown);
        ui.rounded(window, 18, 0xA0000000);

        float inner = DIALOG_WIDTH - 48;
        float textHeight = ui.paragraphHeight(current.text(), TextStyle.BODY, inner);
        float inputHeight = current.input() == null ? 0 : 46;
        float conditionHeight = current.condition() == null ? 0
                : Math.max(22, ui.paragraphHeight(current.condition(), TextStyle.BODY, inner - Ui.CHECKBOX_INDENT)) + 12;
        float errorHeight = error == null ? 0 : ui.paragraphHeight(error, TextStyle.CAPTION, inner) + 8;
        float height = 52 + textHeight + inputHeight + conditionHeight + errorHeight + 66;
        Rect box = new Rect(window.centerX() - DIALOG_WIDTH / 2,
                window.centerY() - height / 2 + (1 - shown) * 12, DIALOG_WIDTH, height);
        ui.popup(box, 16, 26, 0x80000000);

        float x = box.x() + 24;
        ui.textFit(current.title(), TextStyle.HEADLINE, x, box.y() + 30, inner, Theme.TEXT);
        float y = box.y() + 58;
        ui.paragraph(current.text(), TextStyle.BODY, x, y, inner, Theme.TEXT_SECONDARY);
        y += textHeight;
        boolean confirmed = false;
        if (current.input() != null) {
            confirmed = ui.textField(INPUT_ID, new Rect(x, y - 2, inner, 34), current.input(), null, "");
            y += inputHeight;
        }
        if (current.condition() != null) {
            accepted = ui.checkbox("dialog/condition", new Rect(x, y + 2, inner, conditionHeight - 12), current.condition(), accepted);
            y += conditionHeight;
        }
        if (error != null) ui.paragraph(error, TextStyle.CAPTION, x, y + 2, inner, Theme.WARNING);

        String cancel = current.cancel();
        float confirmWidth = ui.buttonWidth(current.confirm());
        float buttonY = box.bottom() - 52;
        if (cancel != null) {
            float cancelWidth = ui.buttonWidth(cancel);
            if (ui.button("dialog/cancel", new Rect(box.right() - 24 - confirmWidth - 8 - cancelWidth, buttonY, cancelWidth, 32),
                    cancel, Ui.ButtonStyle.NEUTRAL)) close();
        }
        Rect confirmArea = new Rect(box.right() - 24 - confirmWidth, buttonY, confirmWidth, 32);
        if (current.condition() != null && !accepted) {
            ui.rounded(confirmArea, 16, Theme.CONTROL);
            ui.textCentered(current.confirm(), TextStyle.LABEL, confirmArea.centerX(), confirmArea.centerY(), confirmWidth, 0xFF77777D);
            confirmed = false;
        } else {
            confirmed |= ui.button("dialog/confirm", confirmArea, current.confirm(),
                    current.dangerous() ? Ui.ButtonStyle.DANGER : Ui.ButtonStyle.ACCENT);
        }
        ui.setAlpha(1);

        if (confirmed && dialog == current) {
            String problem = current.onConfirm().apply(current.input() == null ? "" : current.input().text());
            if (problem != null) error = problem;
            else if (dialog == current) close();
        }
    }
}
