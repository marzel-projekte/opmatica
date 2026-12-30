package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.market.ReportApi;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.report.ReportDetails;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.List;

/** Sends a description of a problem, and with it the log if the player wants that. Shows beforehand exactly what is sent. */
public final class ReportPage implements Page {
    private static final int MIN_LENGTH = 10, MAX_LENGTH = 2000;
    private static final float LINE = 15;

    private final Overlay overlay;
    private final TextField description = new TextField(MAX_LENGTH, true);
    private boolean withDetails = true, collecting, sending;
    /** What is sent besides the description. Null until it has been read. */
    private String details;
    private List<String> lines = List.of();
    private int lineLength;

    public ReportPage(Overlay overlay) { this.overlay = overlay; }

    @Override public String id() { return "report"; }
    @Override public Icon icon() { return Icon.BUG; }

    /** The log has grown since the last visit. */
    @Override
    public void reset() {
        if (sending) return;
        details = null;
        lines = List.of();
    }

    @Override
    public float render(Ui ui, Rect area) {
        collect();
        float y = area.y() + 12, x = area.x(), width = area.w();
        ui.text(Ui.t("report.what"), TextStyle.HEADLINE, x + 2, y, Theme.TEXT);
        ui.textArea("report/text", new Rect(x, y + 16, width, 110), description, Ui.t("report.what_hint"));
        y += 142;

        ui.textFit(Ui.t("report.details"), TextStyle.HEADLINE, x + 2, y + 13, width - Ui.TOGGLE_WIDTH - 20, Theme.TEXT);
        if (ui.toggle("report/details", x + width - Ui.TOGGLE_WIDTH, y, withDetails) && !sending) withDetails = !withDetails;
        y += 34;
        y += ui.paragraph(Ui.t(withDetails ? "report.details_text" : "report.no_details_text"), TextStyle.CAPTION, x + 2, y + 6, width - 4, Theme.TEXT_SECONDARY) + 8;
        if (withDetails) {
            Rect card = new Rect(x, y, width, Math.max(140, area.bottom() - y - 90));
            renderDetails(ui, card);
            y = card.bottom() + 14;
        }
        return renderSend(ui, area, y) - area.y();
    }

    private void renderDetails(Ui ui, Rect card) {
        ui.card(card);
        Rect view = card.inset(10);
        if (details == null) {
            ui.textCentered(Ui.t("report.collecting"), TextStyle.BODY, card.centerX(), card.centerY(), view.w(), Theme.TEXT_SECONDARY);
            return;
        }
        // Even the widest letters fit, so that nothing of what is sent stays hidden.
        int fitting = Math.max(20, (int) ((view.w() - 10) / 6.6F));
        if (fitting != lineLength || lines.isEmpty()) {
            lineLength = fitting;
            lines = wrap(details, fitting);
        }
        float scrolled = ui.listArea("report/lines", view, lines.size() * LINE);
        ui.clipList(view, scrolled);
        int first = Math.max(0, (int) (scrolled / LINE)), last = Math.min(lines.size(), (int) ((scrolled + view.h()) / LINE) + 1);
        for (int i = first; i < last; i++) ui.textFit(lines.get(i), TextStyle.CAPTION, view.x(), view.y() + (i + 0.5F) * LINE, view.w() - 10, Theme.TEXT_SECONDARY);
        ui.unclipList(scrolled);
    }

    private static List<String> wrap(String text, int length) {
        List<String> lines = new ArrayList<>();
        for (String line : text.replace("\t", "    ").split("\n")) {
            for (int from = 0; from == 0 || from < line.length(); from += length) lines.add(line.substring(from, Math.min(line.length(), from + length)));
        }
        return lines;
    }

    /** Returns where it ends. */
    private float renderSend(Ui ui, Rect area, float y) {
        boolean allowed = Online.isAllowed(Online.Service.REPORTS), ready = description.text().strip().length() >= MIN_LENGTH && !sending && (!withDetails || details != null);
        String label = Ui.t(sending ? "report.sending" : allowed ? "report.send" : "report.allow_send");
        float width = ui.buttonWidth(label) + 24;
        Rect button = new Rect(area.right() - width, y, width, 36);
        ui.paragraph(Ui.t("report.privacy"), TextStyle.CAPTION, area.x() + 2, y + 8, area.w() - width - 24, Theme.TEXT_SECONDARY);
        if (ui.mainButton("report/send", button, label, ready)) send();
        return button.bottom() + 12;
    }

    private void collect() {
        if (details != null || collecting || !withDetails) return;
        collecting = true;
        ReportDetails.collect(MinecraftClient.getInstance(), found -> {
            collecting = false;
            details = found;
            lines = List.of();
        });
    }

    private void send() {
        if (!Online.isAllowed(Online.Service.REPORTS)) OnlineSection.allow(Online.Service.REPORTS);
        sending = true;
        String text = description.text().strip(), attached = withDetails ? details : "";
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            String problem = ReportApi.send(text, attached);
            MinecraftClient.getInstance().execute(() -> {
                sending = false;
                if (problem == null) description.set("");
                overlay.notice(problem == null ? Ui.t("report.sent") : problem, problem == null);
            });
        });
    }
}
