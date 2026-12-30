package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.update.Changelog;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** The changelogs of all versions from Modrinth. */
final class ChangelogSection {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault());
    private static final float INSET = 20;
    private static final float BULLET = 14;

    /** Returns the used height. */
    static float render(Ui ui, Rect area) {
        boolean allowed = Changelog.isAllowed();
        if (allowed && Changelog.state() == Changelog.State.NONE) Changelog.load();
        if (Changelog.state() != Changelog.State.READY) return renderMissing(ui, area, allowed);
        float y = area.y() + 12;
        for (Changelog.Entry entry : Changelog.entries()) {
            ui.text("OPMatica " + entry.version(), TextStyle.HEADLINE, area.x(), y, Theme.TEXT);
            ui.textRight(DATE.format(entry.published()), TextStyle.CAPTION, area.right(), y, Theme.TEXT_SECONDARY);
            Rect card = new Rect(area.x(), y + 18, area.w(), lines(ui, entry, area, 0, false));
            ui.card(card);
            lines(ui, entry, area, card.y(), true);
            y = card.bottom() + 28;
        }
        return y - 28 - area.y();
    }

    /** Says why there is nothing to read and offers what helps. */
    private static float renderMissing(Ui ui, Rect area, boolean allowed) {
        boolean failed = Changelog.state() == Changelog.State.FAILED;
        String text = Ui.t(!allowed ? "changelog.not_allowed" : failed ? "changelog.failed" : "changelog.loading");
        float y = area.y() + 12;
        ui.paragraph(text, TextStyle.BODY, area.x(), y, area.w(), Theme.TEXT_SECONDARY);
        y += ui.paragraphHeight(text, TextStyle.BODY, area.w()) + 8;
        if (allowed && !failed) return y - area.y();
        String action = Ui.t(allowed ? "changelog.retry" : "changelog.allow");
        if (ui.button("changelog/action", new Rect(area.x(), y, ui.buttonWidth(action), 32), action, Ui.ButtonStyle.NEUTRAL)) {
            if (allowed) Changelog.load();
            else OnlineSection.allow(Online.Service.MODRINTH);
        }
        return y + 32 - area.y();
    }

    /** Draws the lines from the top on, or only measures them. Returns their height. */
    private static float lines(Ui ui, Changelog.Entry entry, Rect area, float top, boolean draw) {
        float y = top + 24;
        boolean first = true;
        for (Changelog.Line line : entry.lines()) {
            boolean heading = line.kind() == Changelog.Kind.HEADING, bullet = line.kind() == Changelog.Kind.BULLET;
            if (heading && !first) y += 9;
            first = false;
            float x = area.x() + INSET + (bullet ? BULLET : 0), width = area.right() - INSET - x;
            TextStyle style = heading ? TextStyle.LABEL : TextStyle.BODY;
            if (draw) {
                if (bullet) ui.text("•", style, x - BULLET, y, Theme.TEXT_SECONDARY);
                ui.paragraph(line.text(), style, x, y, width, heading ? Theme.TEXT : Theme.TEXT_SECONDARY);
            }
            y += ui.paragraphHeight(line.text(), style, width) + 5;
        }
        return y - top;
    }

    private ChangelogSection() {}
}
