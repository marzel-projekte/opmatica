package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Placements;
import com.icecheat.opmatica.client.ui.Placements.Check;
import com.icecheat.opmatica.client.ui.Placements.CheckState;
import com.icecheat.opmatica.client.ui.Placements.Difference;
import com.icecheat.opmatica.client.ui.Placements.Mistake;
import com.icecheat.opmatica.client.ui.Placements.Placed;
import com.icecheat.opmatica.client.ui.Placements.Side;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Compares one placement with the world and lists everything that is different. */
final class CheckView {
    private static final float ROW = 50, GAP = 8;

    private final HubHost host;
    /** Only this kind is listed, or null for all of them. */
    private Mistake filter;

    CheckView(HubHost host) { this.host = host; }

    void reset() { filter = null; }

    private static String text(String key, Object... values) { return Ui.t("check." + key, values); }
    private static String text(Mistake mistake) { return text(mistake.name().toLowerCase(Locale.ROOT)); }

    /** Returns the used height. */
    float render(Ui ui, Rect area, Placed placed) {
        Check check = host.placements().check(placed.id());
        if (check == null) return 0;
        float y = area.y() + 4;
        if (check.state() == CheckState.NEW) return start(ui, area, y, placed, check) - area.y();
        y = summary(ui, area, y, placed, check) + 14;
        if (check.differences().isEmpty()) {
            if (!check.flawless()) return y - area.y();
            ui.icon(Icon.CHECK, area.centerX(), y + 50, 40, Theme.GOOD);
            ui.textCentered(text("flawless"), TextStyle.HEADLINE, area.centerX(), y + 92, area.w(), Theme.TEXT);
            return y + 120 - area.y();
        }
        if (filter != null && !check.counts().containsKey(filter)) filter = null;
        y = kinds(ui, area, y, check) + 14;
        y = marking(ui, area, y, placed, check) + 10;
        List<Difference> shown = filter == null ? check.differences() : check.differences().stream().filter(difference -> difference.mistake() == filter).toList();
        Rect card = new Rect(area.x(), y, area.w(), shown.size() * ROW);
        ui.card(card);
        for (int i = 0; i < shown.size(); i++) {
            Rect row = new Rect(card.x() + 18, y + i * ROW, card.w() - 30, ROW);
            if (ui.visible(row)) row(ui, row, "difference/" + i, placed, shown.get(i), i > 0);
        }
        return card.bottom() - area.y();
    }

    private float start(Ui ui, Rect area, float y, Placed placed, Check check) {
        float width = Math.min(area.w() - 36, 460), height = ui.paragraphHeight(text("intro"), TextStyle.BODY, width);
        Rect card = new Rect(area.x(), y, area.w(), 200 + height);
        ui.card(card);
        ui.icon(Icon.VERIFY, card.centerX(), y + 40, 38, Theme.TEXT_SECONDARY);
        ui.paragraph(text("intro"), TextStyle.BODY, card.centerX() - width / 2, y + 84, width, Theme.TEXT_SECONDARY);
        y += 94 + height;
        layers(ui, card.centerX() - width / 2, card.centerX() + width / 2, y + 12, placed, check);
        String label = text("start");
        float button = ui.buttonWidth(label) + 24;
        if (placed.enabled()) {
            if (ui.button("check/start", new Rect(card.centerX() - button / 2, y + 46, button, 36), label, Ui.ButtonStyle.ACCENT)) host.placements().startCheck(placed.id());
        } else ui.textCentered(text("disabled"), TextStyle.BODY, card.centerX(), y + 64, card.w() - 36, Theme.WARNING);
        return card.bottom();
    }

    private void layers(Ui ui, float left, float right, float centerY, Placed placed, Check check) {
        float toggle = right - Ui.TOGGLE_WIDTH;
        ui.textFit(text("layers"), TextStyle.BODY, left, centerY, toggle - left - 12, Theme.TEXT);
        if (ui.toggle("check/layers", toggle, centerY - Ui.TOGGLE_HEIGHT / 2, check.layers())) host.placements().checkLayers(placed.id(), !check.layers());
    }

    private float summary(Ui ui, Rect area, float y, Placed placed, Check check) {
        Placements placements = host.placements();
        boolean waiting = check.state() != CheckState.DONE;
        float x = area.x() + 18, right = area.right() - 18;
        String hint = waiting ? text("walk") : "";
        float hintHeight = waiting ? ui.paragraphHeight(hint, TextStyle.CAPTION, right - x) + 6 : 0;
        Rect card = new Rect(area.x(), y, area.w(), 156 + hintHeight);
        ui.card(card);
        int wrong = check.counts().values().stream().mapToInt(Integer::intValue).sum();
        String title = switch (check.state()) {
            case RUNNING -> text("running");
            case PAUSED -> text("paused");
            default -> check.flawless() ? text("flawless") : text("wrong", SchematicTile.number(wrong));
        };
        String percent = (int) (100 * check.part()) + " %";
        float percentWidth = waiting ? ui.textWidth(percent, TextStyle.TITLE) : 0;
        if (waiting) ui.text(percent, TextStyle.TITLE, right - percentWidth, y + 26, ui.accent().light());
        ui.textFit(title, TextStyle.HEADLINE, x, y + 26, right - percentWidth - x - 12, Theme.TEXT);
        MaterialsView.bar(ui, "check/bar", new Rect(x, y + 46, right - x, 8), check.part(), check.flawless());
        String details = text("chunks", check.seen(), check.chunks()) + "  ·  " + text("correct", SchematicTile.number(check.correct()));
        ui.textFit(details, TextStyle.CAPTION, x, y + 74, right - x, Theme.TEXT_SECONDARY);
        y += 92;
        if (waiting) ui.paragraph(hint, TextStyle.CAPTION, x, y, right - x, Theme.TEXT_SECONDARY);
        y += hintHeight;

        float next = x;
        String main = text(check.state() == CheckState.RUNNING ? "pause" : check.state() == CheckState.PAUSED ? "resume" : "again");
        for (String action : new String[]{main, text("end")}) {
            Rect button = new Rect(next, y + 6, ui.buttonWidth(action), 34);
            boolean first = action.equals(main);
            if (ui.button(first ? "check/main" : "check/end", button, action, Ui.ButtonStyle.NEUTRAL)) {
                if (!first) placements.endCheck(placed.id());
                else if (check.state() == CheckState.RUNNING) placements.pauseCheck(placed.id());
                else placements.startCheck(placed.id());
            }
            next = button.right() + GAP;
        }
        layers(ui, Math.max(next + 12, right - 230), right, y + 23, placed, check);
        return card.bottom();
    }

    /** One tile for every kind of mistake that was found. A click lists only this kind. */
    private float kinds(Ui ui, Rect area, float y, Check check) {
        List<Mistake> kinds = Arrays.stream(Mistake.values()).filter(check.counts()::containsKey).toList();
        float width = (area.w() - (kinds.size() - 1) * GAP) / kinds.size(), x = area.x();
        for (Mistake kind : kinds) {
            Rect tile = new Rect(x, y, width, 62);
            if (ui.cardButton("check/" + kind, tile)) filter = filter == kind ? null : kind;
            if (filter == kind) ui.outline(tile, 12, 1.5F, ui.accent().light());
            ui.textFit(SchematicTile.number(check.counts().get(kind)), TextStyle.TITLE, x + 14, y + 22, width - 28, color(kind));
            ui.textFit(text(kind), TextStyle.CAPTION, x + 14, y + 45, width - 28, Theme.TEXT_SECONDARY);
            x += width + GAP;
        }
        return y + 62;
    }

    /** The colors that Litematica uses for the marks in the world. */
    private static int color(Mistake mistake) {
        return switch (mistake) {
            case MISSING -> 0xFF4FC3F7;
            case WRONG_BLOCK -> 0xFFFF5B52;
            case WRONG_STATE -> Theme.WARNING;
            case EXTRA -> 0xFFE879F9;
            case SIMILAR_BLOCK -> 0xFFFFE066;
        };
    }

    private float marking(Ui ui, Rect area, float y, Placed placed, Check check) {
        Set<Mistake> listed = filter == null ? EnumSet.copyOf(check.counts().keySet()) : EnumSet.of(filter);
        boolean marked = check.marked().containsAll(listed);
        String label = text(marked ? "unmark_all" : "mark_all");
        Rect button = new Rect(area.x(), y, ui.buttonWidth(label) + 20, 34);
        if (ui.actionButton("check/mark", button, Icon.TARGET, label, true)) host.placements().mark(placed.id(), listed, !marked);
        if (check.ignored() > 0) {
            String forget = text("forget_ignored", check.ignored());
            float width = ui.buttonWidth(forget) + 20;
            if (ui.actionButton("check/ignored", new Rect(area.right() - width, y, width, 34), Icon.EYE, forget, true)) host.placements().forgetIgnored(placed.id());
        }
        return button.bottom();
    }

    private void row(Ui ui, Rect row, String id, Placed placed, Difference difference, boolean line) {
        if (line) ui.line(row.x(), row.y(), row.w() - 6);
        float right = row.right() - 32;
        if (ui.quietButton(id + "/ignore", new Rect(right, row.centerY() - 16, 32, 32), Icon.EYE_OFF, text("ignore"), Theme.TEXT_SECONDARY, true)) {
            host.placements().ignore(placed.id(), difference);
        }
        right -= 34;
        int color = difference.marked() ? ui.accent().light() : Theme.TEXT_SECONDARY;
        if (ui.quietButton(id + "/mark", new Rect(right, row.centerY() - 16, 32, 32), Icon.TARGET, text(difference.marked() ? "unmark" : "mark"), color, true)) {
            host.placements().mark(placed.id(), difference);
        }
        right -= 12;
        String count = SchematicTile.number(difference.count());
        ui.textRight(count, TextStyle.LABEL, right, row.centerY(), color(difference.mistake()));
        right -= Math.max(44, ui.textWidth(count, TextStyle.LABEL) + 12);
        float x = row.x();
        switch (difference.mistake()) {
            // Only one side of these is a block.
            case MISSING -> side(ui, x, right, row, difference.expected(), text("missing"));
            case EXTRA -> side(ui, x, right, row, difference.found(), text("extra"));
            default -> {
                float half = (right - x - 28) / 2;
                boolean state = difference.mistake() == Mistake.WRONG_STATE;
                side(ui, x, x + half, row, difference.expected(), text("expected") + (state ? ": " + difference.expected().state() : ""));
                ui.icon(Icon.CHEVRON_RIGHT, x + half + 10, row.centerY(), 16, 0xFF6E6E75);
                side(ui, x + half + 28, right, row, difference.found(), text("found") + (state ? ": " + difference.found().state() : ""));
            }
        }
    }

    private static void side(Ui ui, float x, float right, Rect row, Side side, String caption) {
        if (side.stack().isEmpty()) ui.icon(Icon.BOX, x + 13, row.centerY(), 20, 0xFF75757C);
        else ui.item(side.stack(), x + 13, row.centerY(), 26);
        ui.textFit(side.name(), TextStyle.LABEL, x + 36, row.centerY() - 8, right - x - 40, Theme.TEXT);
        ui.textFit(caption, TextStyle.CAPTION, x + 36, row.centerY() + 10, right - x - 40, Theme.TEXT_SECONDARY);
    }
}
