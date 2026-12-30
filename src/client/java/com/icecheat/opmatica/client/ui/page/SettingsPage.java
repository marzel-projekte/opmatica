package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.market.OrderAlerts;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.core.UiSettings;
import com.icecheat.opmatica.client.update.ModUpdate;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;

import java.util.List;
import java.util.Locale;

/** Look and updates, online functions and key bindings, each on a tab of its own. */
public final class SettingsPage implements Page {
    private enum Tab { GENERAL, ONLINE, KEYS }

    private static final float INSET = 20;
    private static final float ROW = 52;
    private static final float KEY_WIDTH = 150;

    private final HubHost host;
    private final List<Page> startPages;
    private KeyBinding capturing;
    private Tab tab = Tab.GENERAL;
    private boolean changelog;

    public SettingsPage(HubHost host, List<Page> startPages) {
        this.host = host;
        this.startPages = startPages;
    }

    @Override public String id() { return "settings"; }
    @Override public Icon icon() { return Icon.SETTINGS; }

    @Override public String view() { return id() + "/" + (changelog ? "changelog" : tab); }
    @Override public String heading() { return changelog ? Ui.t("changelog") : title(); }
    @Override public Runnable back() { return changelog ? () -> changelog = false : null; }

    @Override
    public void reset() {
        tab = Tab.GENERAL;
        changelog = false;
    }

    public void showOnline() { tab = Tab.ONLINE; }

    @Override
    public void header(HeaderBar bar) {
        if (changelog) return;
        Tab[] tabs = Tab.values();
        Tab chosen = tabs[bar.segmented("settings/tab", 286, EditorPage.labels("settings.tab.", tabs), tab.ordinal())];
        if (chosen != tab) cancelCapture();
        tab = chosen;
    }

    public boolean isCapturing() { return capturing != null; }
    public void cancelCapture() { capturing = null; }

    /** Assigns the key to the waiting binding. Returns false when none is waiting. */
    public boolean capture(InputUtil.Key key) {
        if (capturing == null) return false;
        host.bind(capturing, key);
        capturing = null;
        return true;
    }

    @Override
    public float render(Ui ui, Rect area) {
        if (changelog) return ChangelogSection.render(ui, area);
        return switch (tab) {
            case GENERAL -> renderGeneral(ui, area);
            case ONLINE -> OnlineSection.render(ui, new Rect(area.x(), area.y() + 4, area.w(), 0), () -> {
                host.saveConfig();
                OnlineSection.changed();
            }) - area.y();
            case KEYS -> renderKeys(ui, area);
        };
    }

    private float renderGeneral(Ui ui, Rect area) {
        float y = area.y() + 12;
        ui.text(Ui.t("settings.look"), TextStyle.HEADLINE, area.x(), y, Theme.TEXT);
        y += 18;
        Rect look = new Rect(area.x(), y, area.w(), 5 * ROW);
        ui.card(look);
        float right = look.right() - INSET;

        float center = row(ui, look, 0, Ui.t("settings.scale"));
        int percent = UiSettings.getScalePercent();
        if (ui.iconButton("settings/larger", new Rect(right - 28, center - 14, 28, 28), Icon.PLUS,
                percent < UiSettings.MAX_SCALE)) setScale(percent + UiSettings.SCALE_STEP);
        ui.textCentered(percent + " %", TextStyle.LABEL, right - 60, center, 56, Theme.TEXT);
        if (ui.iconButton("settings/smaller", new Rect(right - 120, center - 14, 28, 28), Icon.MINUS,
                percent > UiSettings.MIN_SCALE)) setScale(percent - UiSettings.SCALE_STEP);

        center = row(ui, look, 1, Ui.t("settings.animations"));
        if (ui.toggle("settings/animations", right - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2,
                UiSettings.isAnimations())) {
            UiSettings.setAnimations(!UiSettings.isAnimations());
            host.saveConfig();
        }

        center = row(ui, look, 2, Ui.t("settings.accent"));
        if (ui.isLinked()) ui.textRight(Ui.t("settings.accent_linked"), TextStyle.BODY, right, center, Theme.TEXT_SECONDARY);
        Theme.Accent[] accents = Theme.Accent.values();
        for (int i = 0; i < accents.length && !ui.isLinked(); i++) {
            float x = right - 11 - (accents.length - 1 - i) * 36;
            if (ui.swatch("settings/accent/" + i, x, center, 22, accents[i].base, accents[i] == UiSettings.getAccent())) {
                UiSettings.setAccent(accents[i]);
                host.saveConfig();
            }
        }

        center = row(ui, look, 3, Ui.t("settings.start_page"));
        int selected = 0;
        for (int i = 0; i < startPages.size(); i++) {
            if (startPages.get(i).id().equals(UiSettings.getStartPage())) selected = i;
        }
        int step = ui.selector("settings/start", new Rect(right - 210, center - 16, 210, 32), startPages.get(selected).title());
        if (step != 0) {
            UiSettings.setStartPage(startPages.get(Math.floorMod(selected + step, startPages.size())).id());
            host.saveConfig();
        }

        center = row(ui, look, 4, Ui.t("settings.order_alerts"));
        if (ui.toggle("settings/order_alerts", right - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2, OrderAlerts.isEnabled())) {
            OrderAlerts.setEnabled(!OrderAlerts.isEnabled());
            host.saveConfig();
        }

        return renderUpdates(ui, area, look.bottom() + 28) - area.y();
    }

    private float renderKeys(Ui ui, Rect area) {
        float y = area.y() + 12;
        ui.textFit(Ui.t("settings.keys_hint"), TextStyle.CAPTION, area.x(), y, area.w(), Theme.TEXT_SECONDARY);
        List<KeyBinding> bindings = host.keyBindings();
        Rect keys = new Rect(area.x(), y + 18, area.w(), bindings.size() * ROW);
        ui.card(keys);
        for (int i = 0; i < bindings.size(); i++) keyRow(ui, keys, i, bindings.get(i));
        return keys.bottom() - area.y();
    }

    /** Returns the bottom of the section. */
    private float renderUpdates(Ui ui, Rect area, float y) {
        ui.text(Ui.t("settings.updates"), TextStyle.HEADLINE, area.x(), y, Theme.TEXT);
        Rect card = new Rect(area.x(), y + 18, area.w(), 4 * ROW);
        ui.card(card);
        float right = card.right() - INSET;

        ModUpdate.Status status = ModUpdate.status();
        boolean allowed = ModUpdate.isAllowed();
        String action = !allowed ? null : switch (status.state()) {
            case AVAILABLE, INSTALL_FAILED -> Ui.t(ModUpdate.canInstall() ? "update.install" : "update.open_page");
            case UNKNOWN, CURRENT, CHECK_FAILED -> Ui.t("update.check_now");
            case BLOCKED, NOT_LOADED -> Ui.t("update.open_page");
            case CHECKING, INSTALLING, RESTART -> null;
        };
        float buttonWidth = action == null ? 0 : ui.buttonWidth(action);
        float center = card.y() + ROW / 2;
        float textWidth = card.w() - 2 * INSET - (action == null ? 0 : buttonWidth + 12);
        ui.textFit(Ui.t("update.installed", ModUpdate.installedLabel()), TextStyle.BODY, card.x() + INSET, center - 8, textWidth, Theme.TEXT);
        boolean problem = allowed && switch (status.state()) {
            case CHECK_FAILED, INSTALL_FAILED, BLOCKED, NOT_LOADED -> true;
            default -> false;
        };
        ui.textFit(!allowed ? Ui.t("update.not_allowed") : Ui.t("update.state." + status.state().name().toLowerCase(Locale.ROOT), status.version(), status.mods()), TextStyle.CAPTION,
                card.x() + INSET, center + 10, textWidth, problem ? Theme.WARNING : Theme.TEXT_SECONDARY);
        boolean offer = status.state() == ModUpdate.State.AVAILABLE;
        if (action != null && ui.button("settings/update", new Rect(right - buttonWidth, center - 16, buttonWidth, 32), action,
                offer ? Ui.ButtonStyle.ACCENT : Ui.ButtonStyle.NEUTRAL)) {
            switch (status.state()) {
                case AVAILABLE, INSTALL_FAILED -> {
                    if (ModUpdate.canInstall()) ModUpdate.install();
                    else ModUpdate.openPage();
                }
                case BLOCKED, NOT_LOADED -> ModUpdate.openPage();
                default -> ModUpdate.check();
            }
        }

        center = row(ui, card, 1, Ui.t("settings.update_check"));
        if (ui.toggle("settings/update_check", right - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2, ModUpdate.isChecking())) {
            ModUpdate.setChecking(!ModUpdate.isChecking());
            host.saveConfig();
        }

        center = row(ui, card, 2, Ui.t("settings.update_automatic"));
        if (ui.toggle("settings/update_automatic", right - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2, ModUpdate.isAutomatic())) {
            ModUpdate.setAutomatic(!ModUpdate.isAutomatic());
            host.saveConfig();
            if (ModUpdate.isAutomatic() && offer) ModUpdate.install();
        }

        center = row(ui, card, 3, Ui.t("changelog"));
        String open = Ui.t("changelog.open");
        float openWidth = ui.buttonWidth(open);
        if (ui.button("settings/changelog", new Rect(right - openWidth, center - 16, openWidth, 32), open, Ui.ButtonStyle.NEUTRAL)) changelog = true;
        return card.bottom();
    }

    private void setScale(int percent) {
        UiSettings.setScalePercent(percent);
        host.saveConfig();
    }

    private void keyRow(Ui ui, Rect card, int index, KeyBinding binding) {
        float center = row(ui, card, index, Text.translatable(binding.getId()).getString());
        boolean waiting = binding == capturing;
        Rect key = new Rect(card.right() - INSET - KEY_WIDTH, center - 16, KEY_WIDTH, 32);
        if (host.hasConflict(binding)) {
            ui.textRight(Ui.t("settings.key_conflict"), TextStyle.CAPTION, key.x() - 12, center, Theme.WARNING);
        }
        String label = waiting ? Ui.t("settings.key_waiting") : binding.getBoundKeyLocalizedText().getString();
        if (ui.button("settings/key/" + binding.getId(), key, label,
                waiting ? Ui.ButtonStyle.ACCENT : Ui.ButtonStyle.NEUTRAL)) {
            capturing = waiting ? null : binding;
        }
    }

    /** Draws the label and the separator of a row. Returns its vertical centre. */
    private static float row(Ui ui, Rect card, int index, String label) {
        float top = card.y() + index * ROW;
        if (index > 0) ui.line(card.x() + INSET, top, card.w() - 2 * INSET);
        ui.text(label, TextStyle.BODY, card.x() + INSET, top + ROW / 2, Theme.TEXT);
        return top + ROW / 2;
    }
}
