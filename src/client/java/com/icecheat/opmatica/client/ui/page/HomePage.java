package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.easymarket.EasyPlaceMarket;
import com.icecheat.opmatica.client.history.Drafts;
import com.icecheat.opmatica.client.history.Drafts.Draft;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Placements.Placed;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.text.Text;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Overview: what can be done here, what stands in the world, recently used schematics and both helpers. */
public final class HomePage implements Page {
    /** Something the player may want to do. The texts are {@code opmatica.ui.home.task.<id>} and {@code .text} below it. */
    public record Task(String id, Icon icon, Runnable open) {}

    private static final float GAP = 12;
    private static final int MAX_PLACED = 3;

    private final HubHost host;
    private final List<Task> tasks;
    private final Runnable openTools;
    private final Consumer<UUID> openPlacement;
    private final Consumer<SchematicInfo> openSchematic;
    private final Consumer<Draft> openDraft, deleteDraft;

    /** @param openPlacement gets null to show all placements. */
    public HomePage(HubHost host, List<Task> tasks, Runnable openTools, Consumer<UUID> openPlacement, Consumer<SchematicInfo> openSchematic,
                    Consumer<Draft> openDraft, Consumer<Draft> deleteDraft) {
        this.host = host;
        this.tasks = tasks;
        this.openTools = openTools;
        this.openPlacement = openPlacement;
        this.openSchematic = openSchematic;
        this.openDraft = openDraft;
        this.deleteDraft = deleteDraft;
    }

    @Override public String id() { return "home"; }
    @Override public Icon icon() { return Icon.HOME; }

    @Override
    public float render(Ui ui, Rect area) {
        float y = area.y() + 4;
        int perRow = area.w() >= 660 ? 3 : 2;
        float taskWidth = (area.w() - (perRow - 1) * GAP) / perRow;
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            Rect card = new Rect(area.x() + i % perRow * (taskWidth + GAP), y + i / perRow * (72 + GAP), taskWidth, 72);
            String text = "home.task." + task.id();
            if (card(ui, "home/task/" + task.id(), card, task.icon(), Ui.t(text), Ui.t(text + ".text"), 12)) task.open().run();
        }
        y += (tasks.size() + perRow - 1) / perRow * (72 + GAP) + 14;

        List<Draft> drafts = Drafts.waiting();
        if (!drafts.isEmpty()) {
            y = headline(ui, area, y, "draft.title");
            for (Draft draft : drafts) {
                draftRow(ui, new Rect(area.x(), y, area.w(), 68), draft);
                y += 76;
            }
            y += 16;
        }

        List<Placed> placed = host.placements().placed();
        if (!placed.isEmpty()) {
            y = headline(ui, area, y, "page.placements");
            if (placed.size() > MAX_PLACED) {
                String all = Ui.t("home.all_placed", placed.size());
                float width = ui.textWidth(all, TextStyle.LABEL);
                Rect link = new Rect(area.right() - width - 12, y - 30, width + 12, 24);
                ui.textRight(all, TextStyle.LABEL, link.right() - 6, link.centerY(), ui.accent().light());
                if (ui.clickable("home/placed", link, 8)) openPlacement.accept(null);
            }
            for (Placed entry : placed.subList(0, Math.min(MAX_PLACED, placed.size()))) {
                if (PlacementsPage.row(ui, host, new Rect(area.x(), y, area.w(), 68), entry)) openPlacement.accept(entry.id());
                y += 76;
            }
            y += 16;
        }

        List<SchematicInfo> recent = host.library().recentEntries();
        if (!recent.isEmpty()) {
            y = headline(ui, area, y, "home.recent");
            int columns = SchematicTile.columns(area.w());
            float width = SchematicTile.width(area.w(), columns);
            for (int i = 0; i < Math.min(columns, recent.size()); i++) {
                Rect tile = new Rect(area.x() + i * (width + SchematicTile.GAP), y, width, SchematicTile.height(width));
                if (SchematicTile.render(ui, "home/recent/" + i, tile, host.library(), recent.get(i))) openSchematic.accept(recent.get(i));
            }
            y += SchematicTile.height(width) + 20;
        }

        float half = (area.w() - GAP) / 2, right = area.x() + half + GAP;
        y = headline(ui, area, y, "page.tools");
        boolean painting = SprayCanHandler.getSprayMode() == SprayCanHandler.SprayMode.PAINT;
        String color = painting ? " · " + Text.translatable("color.minecraft." + SprayCanHandler.getPaintColor()).getString() : "";
        if (toolCard(ui, "home/spray", new Rect(area.x(), y, half, 72), Icon.SPRAY_CAN, Ui.t("spray.title"),
                Ui.t(painting ? "spray.mode.paint" : "spray.mode.schematic") + color, SprayCanHandler.isEnabled())) {
            SprayCanHandler.setEnabled(!SprayCanHandler.isEnabled());
            host.saveConfig();
        }
        if (toolCard(ui, "home/easy", new Rect(right, y, half, 72), Icon.SHOPPING_BAG, Ui.t("easy.title"), Ui.t("easy.short"), EasyPlaceMarket.isEnabled())) {
            EasyPlaceMarket.setEnabled(!EasyPlaceMarket.isEnabled());
            host.saveConfig();
        }
        return y + 72 - area.y();
    }

    private void draftRow(Ui ui, Rect card, Draft draft) {
        String id = "home/draft/" + draft.time();
        ui.card(card);
        Rect cover = new Rect(card.x() + 10, card.y() + 10, card.h() - 20, card.h() - 20);
        SchematicTile.cover(ui, cover, host.library(), draft.info());
        float right = card.right() - 46;
        if (ui.quietButton(id + "/delete", new Rect(right, card.centerY() - 16, 32, 32), Icon.TRASH, Ui.t("draft.delete"), Theme.TEXT_SECONDARY, true)) {
            deleteDraft.accept(draft);
        }
        float width = ui.buttonWidth(Ui.t("draft.open"));
        right -= width + 6;
        if (ui.button(id + "/open", new Rect(right, card.centerY() - 16, width, 32), Ui.t("draft.open"), Ui.ButtonStyle.ACCENT)) openDraft.accept(draft);
        float x = cover.right() + 12;
        ui.textFit(draft.title(), TextStyle.HEADLINE, x, card.centerY() - 10, right - 12 - x, Theme.TEXT);
        ui.textFit(Ui.t(draft.place() == null ? "draft.editor" : "draft.player", SchematicTile.when(draft.time())), TextStyle.CAPTION, x, card.centerY() + 12,
                right - 12 - x, Theme.TEXT_SECONDARY);
    }

    /** Returns where the content below the headline begins. */
    private static float headline(Ui ui, Rect area, float y, String key) {
        ui.text(Ui.t(key), TextStyle.HEADLINE, area.x() + 2, y + 10, Theme.TEXT);
        return y + 28;
    }

    /** {@code space} is kept free on the right. */
    private static boolean card(Ui ui, String id, Rect card, Icon icon, String title, String text, float space) {
        boolean clicked = ui.cardButton(id, card);
        Rect tile = new Rect(card.x() + 14, card.centerY() - 19, 38, 38);
        ui.rounded(tile, 10, Theme.withAlpha(ui.accent().base(), 0.22F));
        ui.icon(icon, tile.centerX(), tile.centerY(), 20, ui.accent().light());
        float x = tile.right() + 12, width = card.right() - space - x;
        ui.textFit(title, TextStyle.HEADLINE, x, card.centerY() - 10, width, Theme.TEXT);
        ui.textFit(text, TextStyle.CAPTION, x, card.centerY() + 11, width, Theme.TEXT_SECONDARY);
        return clicked;
    }

    /** Opens the tools page when the card is clicked. Returns true when the switch was used. */
    private boolean toolCard(Ui ui, String id, Rect card, Icon icon, String title, String status, boolean enabled) {
        Rect toggle = new Rect(card.right() - 14 - Ui.TOGGLE_WIDTH, card.centerY() - Ui.TOGGLE_HEIGHT / 2, Ui.TOGGLE_WIDTH, Ui.TOGGLE_HEIGHT);
        boolean overToggle = ui.hovered(toggle);
        boolean opened = card(ui, id, card, icon, title, status, Ui.TOGGLE_WIDTH + 26) && !overToggle;
        boolean toggled = ui.toggle(id + "/toggle", toggle.x(), toggle.y(), enabled);
        if (opened) openTools.run();
        return toggled;
    }
}
