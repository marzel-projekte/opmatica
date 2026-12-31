package com.icecheat.opmatica.client.ui;

import com.icecheat.opmatica.client.history.Drafts;
import com.icecheat.opmatica.client.history.Drafts.Draft;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.core.UiSettings;
import com.icecheat.opmatica.client.ui.page.EditorPage;
import com.icecheat.opmatica.client.ui.page.HeaderBar;
import com.icecheat.opmatica.client.ui.page.HomePage;
import com.icecheat.opmatica.client.ui.page.LibraryPage;
import com.icecheat.opmatica.client.ui.page.MapartPage;
import com.icecheat.opmatica.client.ui.page.MarketPage;
import com.icecheat.opmatica.client.ui.page.OrdersPage;
import com.icecheat.opmatica.client.ui.page.Page;
import com.icecheat.opmatica.client.ui.page.PalettePage;
import com.icecheat.opmatica.client.ui.page.PlacementsPage;
import com.icecheat.opmatica.client.ui.page.PlayerPage;
import com.icecheat.opmatica.client.ui.page.PlotsPage;
import com.icecheat.opmatica.client.ui.page.ReportPage;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.ui.page.SettingsPage;
import com.icecheat.opmatica.client.ui.page.TogetherPage;
import com.icecheat.opmatica.client.ui.page.ToolsPage;
import com.icecheat.opmatica.client.ui.page.ViewerPage;
import com.icecheat.opmatica.client.update.ModUpdate;
import com.icecheat.opmatica.client.update.WorldEditDownload;
import net.minecraft.client.util.InputUtil;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The window with its sidebar and the current page. */
public final class HubView {
    private static final float MAX_WIDTH = 1080;
    private static final float MAX_HEIGHT = 660;
    private static final float SIDEBAR_WIDTH = 204;
    private static final float PADDING = 28;
    private static final float HEADER = 70;

    /** An entry of the sidebar. With several pages it opens the one that was used last. */
    private static final class Place {
        final String id;
        final Icon icon;
        final List<Page> pages;
        Page last;

        Place(String id, Icon icon, Page... pages) {
            this.id = id;
            this.icon = icon;
            this.pages = List.of(pages);
            last = pages[0];
        }

        Place(Page page) { this(page.id(), page.icon(), page); }
    }

    private final HubHost host;
    private final Overlay overlay = new Overlay();
    private final LibraryPage library;
    private final PlacementsPage placements;
    private final ViewerPage viewer;
    private final EditorPage editor;
    private final PlayerPage player;
    private final TogetherPage together;
    private final MapartPage mapart;
    private final OrdersPage orders;
    private final SettingsPage settings;
    private final ReportPage report = new ReportPage(overlay);
    /** The pages that show the opened schematic. They share one place in the sidebar and switch at the top. */
    private final Place workshop;
    private final List<Place> places;
    private Page current;
    private String shownView = "";
    private final Map<String, Float> contentHeights = new HashMap<>();

    public HubView(HubHost host) {
        this.host = host;
        ToolsPage tools = new ToolsPage(host);
        MarketPage market = new MarketPage(host, overlay);
        orders = new OrdersPage(host, overlay);
        library = new LibraryPage(host, overlay, info -> openSchematic(viewer(), info), info -> openSchematic(editor(), info),
                info -> openSchematic(player(), info), this::showPlacement);
        placements = new PlacementsPage(host, overlay, () -> open(library), info -> openSchematic(editor(), info));
        viewer = new ViewerPage(host, overlay, library);
        editor = new EditorPage(host, overlay, library, this::showPlacement);
        player = new PlayerPage(host, overlay, library);
        mapart = new MapartPage(host, overlay, info -> openSchematic(viewer(), info));
        PlotsPage plots = new PlotsPage(host, overlay, info -> openSchematic(editor(), info));
        PalettePage palette = new PalettePage(host, overlay, info -> {
            open(library);
            library.show(info);
        });
        together = new TogetherPage(host, overlay);
        HomePage home = new HomePage(host, List.of(
                new HomePage.Task("load", library.icon(), () -> open(library)),
                new HomePage.Task("edit", editor.icon(), () -> open(editor)),
                new HomePage.Task("player", player.icon(), () -> open(player)),
                new HomePage.Task("plot", plots.icon(), () -> open(plots)),
                new HomePage.Task("mapart", mapart.icon(), () -> open(mapart)),
                new HomePage.Task("market", market.icon(), () -> open(market))), () -> open(tools), placement -> {
            open(placements);
            if (placement != null) placements.show(placement);
        }, info -> {
            open(library);
            library.show(info);
        }, this::goOn, this::askToDelete);
        workshop = new Place("workshop", Icon.BOX, viewer, editor, player);
        places = List.of(new Place(home), new Place(library), new Place(placements), workshop, new Place(together),
                new Place("create", Icon.PLUS, plots, mapart, palette), new Place(tools), new Place("market", Icon.STORE, market, orders));
        List<Page> pages = places.stream().flatMap(place -> place.pages.stream()).toList();
        settings = new SettingsPage(host, pages);
        Page start = pages.stream().filter(page -> page.id().equals(UiSettings.getStartPage())).findFirst().orElse(home);
        remember(start);
        current = start;
    }

    /** Pixels per layout point. The window keeps a usable minimum size, whatever the player has chosen. */
    public static float scaleFor(int pixelWidth, int pixelHeight) {
        float fitting = Math.min(pixelWidth / 1160F, pixelHeight / 720F);
        float wanted = Math.max(1, fitting) * UiSettings.getScalePercent() / 100F;
        float largest = Math.min(pixelWidth / 740F, pixelHeight / 440F);
        return Math.clamp(wanted, 0.6F, Math.max(0.6F, largest));
    }

    // The pages open each other, so they are looked up when a button is used.
    private Page viewer() { return viewer; }
    private Page editor() { return editor; }
    private Page player() { return player; }

    /** Opens the placement of this schematic in the world. */
    private void showPlacement(SchematicInfo info) {
        open(placements);
        placements.show(info);
    }

    private void openSchematic(Page page, SchematicInfo info) {
        Workspace workspace = host.workspace();
        boolean same = workspace.info() != null && workspace.info().path().equals(info.path());
        Runnable action = () -> {
            workspace.open(info);
            open(page);
        };
        if (same) action.run();
        else overlay.replaceSchematic(host, action);
    }

    /** Shortcut for undo and redo in the editor. */
    public boolean undo(boolean redo) { return current == editor && host.inside() == HubHost.Inside.NO && !overlay.isOpen() && editor.undo(redo); }

    public void openPlayerPage() { open(player); }
    public void openLibrary() { open(library); }

    public void open(Page page) {
        page.reset();
        current = page;
        remember(page);
        settings.cancelCapture();
    }

    private void remember(Page page) {
        for (Place place : places) if (place.pages.contains(page)) place.last = page;
    }

    /** The pages of the workshop switch at the top, all others are listed below their entry while one of them is shown. */
    private boolean isUnfolded(Place place) { return place != workshop && place.pages.size() > 1 && place.pages.contains(current); }

    /** Files that were dropped onto the window. */
    public void filesDropped(List<Path> files) {
        if (overlay.isOpen() || current == orders && orders.drop(files)) return;
        Path picture = files.stream().filter(ImageLoader::isImage).findFirst().orElse(null);
        if (picture != null) {
            open(mapart);
            mapart.load(picture);
            return;
        }
        open(library);
        library.importFiles(files);
    }

    /** Closes the open dialog. Returns false when there is none. */
    public boolean closeDialog() {
        boolean open = overlay.isOpen();
        overlay.close();
        return open;
    }

    public boolean isCapturingKey() { return settings.isCapturing(); }
    public void cancelKeyCapture() { settings.cancelCapture(); }
    public boolean captureKey(InputUtil.Key key) { return settings.capture(key); }

    public void render(Ui ui) {
        if (!overlay.isOpen()) {
            Room.Failure failure = Room.takeFailure();
            if (failure != null) together.showFailure(failure);
        }
        if (!overlay.isOpen() && ModUpdate.takeOffer()) offerUpdate();
        if (!overlay.isOpen() && WorldEditDownload.takeOffer()) offerWorldEdit();
        if (!overlay.isOpen() && host.workspace().takeMoveOffer()) offerMove(host.workspace().info());
        if (!overlay.isOpen() && !host.library().isLoading() && host.inside() == HubHost.Inside.NO) {
            Draft draft = Drafts.takeOffer();
            if (draft != null) offerDraft(draft);
        }
        if (WorldEditDownload.takeNews()) {
            boolean good = WorldEditDownload.state() == WorldEditDownload.State.RESTART;
            overlay.notice(Ui.t(good ? "worldedit.installed" : "worldedit.failed"), good);
        }
        float w = Math.min(MAX_WIDTH, ui.width() - 24);
        float h = Math.min(MAX_HEIGHT, ui.height() - 24);
        Rect window = new Rect((ui.width() - w) / 2, (ui.height() - h) / 2, w, h);
        ui.window(window, 20);
        ui.setInputEnabled(!overlay.isOpen());
        renderSidebar(ui, new Rect(window.x() + 8, window.y() + 8, SIDEBAR_WIDTH, window.h() - 16));

        // A click may open another page or view while this one is still being drawn.
        Page page = current;
        String view = page.view();
        if (!view.equals(shownView)) {
            ui.setAnimation("page", 0);
            shownView = view;
        }
        float shown = ui.animate("page", 1, 14);

        float contentX = window.x() + 8 + SIDEBAR_WIDTH;
        Rect viewport = new Rect(contentX, window.y() + HEADER, window.right() - contentX, window.h() - HEADER - 1);
        Rect area = new Rect(contentX + PADDING, viewport.y(), viewport.w() - 2 * PADDING, viewport.h());

        ui.setAlpha(shown);
        float titleY = window.y() + 37;
        HeaderBar bar = new HeaderBar(ui, window.right() - 48, titleY);
        if (workshop.pages.contains(page)) {
            String[] labels = workshop.pages.stream().map(Page::title).toArray(String[]::new);
            Page chosen = workshop.pages.get(bar.segmented("workshop", Math.min(286, area.w() * 0.58F), labels, workshop.pages.indexOf(page)));
            if (chosen != page) open(chosen);
        }
        // A page without permission is not even asked, because it would start loading.
        boolean allowed = page.service() == null || Online.isAllowed(page.service());
        if (allowed) page.header(bar);
        float titleX = area.x();
        Runnable back = allowed ? page.back() : null;
        if (back != null) {
            if (ui.iconButton("back", new Rect(titleX - 4, titleY - 15, 30, 30), Icon.CHEVRON_LEFT, true)) back.run();
            titleX += 38;
        }
        float titleWidth = bar.left() - titleX - 8;
        // Whoever has opened something already knows what the page is for.
        boolean explained = back == null;
        ui.textFit(allowed ? page.heading() : page.title(), TextStyle.LARGE_TITLE, titleX, explained ? titleY - 8 : titleY, titleWidth, Theme.TEXT);
        if (explained) ui.textFit(page.hint(), TextStyle.CAPTION, titleX, titleY + 15, titleWidth, Theme.TEXT_SECONDARY);
        float scroll = ui.scrollArea("page/" + view, viewport, contentHeights.getOrDefault(view, 0F));
        ui.clip(viewport);
        ui.setOffsetY((1 - shown) * 14 - scroll);
        contentHeights.put(view, (allowed ? page.render(ui, area) : renderNotAllowed(ui, area)) + page.bottomPadding());
        ui.setOffsetY(0);
        ui.unclip();
        ui.setAlpha(1);

        if (ui.quietButton("close", new Rect(window.right() - 46, window.y() + 22, 30, 30), Icon.CLOSE, Ui.t("close"), Theme.TEXT_SECONDARY, true)) {
            host.closeInterface();
        }
        ui.setInputEnabled(true);
        overlay.render(ui, window);
        ui.outline(window, 20, 0.7F, Theme.EDGE);
        ui.renderTooltip();
    }

    /** Shown instead of a page whose requests are switched off. Returns the used height. */
    private float renderNotAllowed(Ui ui, Rect area) {
        float width = Math.min(400, area.w()), y = area.y() + area.h() * 0.26F;
        ui.icon(Icon.LOCK, area.centerX(), y, 34, Theme.TEXT_SECONDARY);
        ui.textCentered(Ui.t("online.off_title"), TextStyle.HEADLINE, area.centerX(), y + 40, width, Theme.TEXT);
        String text = Ui.t("online.off_text"), button = Ui.t("online.open_settings");
        float textWidth = Math.min(width, ui.textWidth(text, TextStyle.BODY) + 1);
        float textHeight = ui.paragraph(text, TextStyle.BODY, area.centerX() - textWidth / 2, y + 66, textWidth, Theme.TEXT_SECONDARY);
        float buttonWidth = ui.buttonWidth(button), buttonY = y + 66 + textHeight + 8;
        if (ui.button("online/settings", new Rect(area.centerX() - buttonWidth / 2, buttonY, buttonWidth, 34), button, Ui.ButtonStyle.ACCENT)) {
            open(settings);
            settings.showOnline();
        }
        return buttonY + 34 - area.y();
    }

    /** Asks whether a plot that has just been saved belongs into another folder. The player returns to the same page afterwards. */
    private void offerMove(SchematicInfo info) {
        Page before = current;
        overlay.show(new Overlay.Dialog(Ui.t("plots.move_title"), Ui.t("plots.move_text", info.title(), info.folder()),
                Ui.t("library.move"), false, null, null, Ui.t("plots.move_stay"), ignored -> {
            open(library);
            library.chooseFolder(info, () -> open(before));
            return null;
        }));
    }

    private void offerDraft(Draft draft) {
        overlay.show(new Overlay.Dialog(Ui.t("draft.offer_title"), Ui.t("draft.offer_text", draft.title(), SchematicTile.when(draft.time())),
                Ui.t("draft.open"), false, null, null, Ui.t("draft.later"), ignored -> {
            goOn(draft);
            return null;
        }));
    }

    /** Opens what was not saved before the game ended, in the place where the player was. */
    private void goOn(Draft draft) {
        // Until then nobody knows the file to which the changes belong.
        if (host.library().isLoading()) return;
        overlay.replaceSchematic(host, () -> {
            overlay.notice(Ui.t("workspace.loading"), true);
            Drafts.open(draft, opened -> {
                if (!opened) {
                    overlay.notice(Ui.t("draft.failed"), false);
                    return;
                }
                overlay.notice(Ui.t("draft.opened"), true);
                open(draft.place() == null ? editor : player);
                if (draft.place() != null) player.goOn(draft.place());
            });
        });
    }

    private void askToDelete(Draft draft) {
        overlay.show(new Overlay.Dialog(Ui.t("draft.delete_title"), Ui.t("draft.delete_text", draft.title()), Ui.t("draft.delete"), true, null, ignored -> {
            Drafts.delete(draft);
            return null;
        }));
    }

    private void offerWorldEdit() {
        overlay.show(new Overlay.Dialog(Ui.t("worldedit.offer_title"), Ui.t("worldedit.offer_text", WorldEditDownload.VERSION),
                Ui.t("worldedit.install"), false, null, ignored -> {
            WorldEditDownload.start();
            return null;
        }));
    }

    private void offerUpdate() {
        boolean install = ModUpdate.canInstall();
        overlay.show(new Overlay.Dialog(Ui.t("update.offer_title", ModUpdate.status().version()),
                Ui.t(install ? "update.offer_text" : "update.offer_text_page", ModUpdate.installedLabel()),
                Ui.t(install ? "update.install" : "update.open_page"), false, null, ignored -> {
            if (install) ModUpdate.install();
            else ModUpdate.openPage();
            open(settings);
            return null;
        }));
    }

    private void renderSidebar(Ui ui, Rect bar) {
        ui.text("OPMatica", TextStyle.TITLE, bar.x() + 18, bar.y() + 29, Theme.TEXT);
        ui.rounded(new Rect(bar.right() - 1, bar.y() - 8, 1, bar.h() + 16), 0, Theme.HAIRLINE);

        int items = places.stream().mapToInt(place -> isUnfolded(place) ? 1 + place.pages.size() : 1).sum();
        float y = bar.y() + 54, step = Math.min(38, (bar.bottom() - 134 - y) / items), height = Math.min(34, step - 1);
        for (Place place : places) {
            boolean single = place.pages.size() == 1, unfolded = isUnfolded(place);
            Rect item = new Rect(bar.x() + 8, y, bar.w() - 18, height);
            sidebarItem(ui, item, place.last, !unfolded && place.pages.contains(current), single ? place.last.icon() : place.icon,
                    single ? place.last.title() : Ui.t("place." + place.id));
            if (!single && !unfolded && place != workshop) ui.icon(Icon.CHEVRON_RIGHT, item.right() - 14, item.centerY(), 13, Theme.TEXT_SECONDARY);
            y += step;
            if (!unfolded) continue;
            for (Page page : place.pages) {
                sidebarItem(ui, new Rect(bar.x() + 26, y, bar.w() - 36, height), page, page == current, page.icon(), page.title());
                y += step;
            }
        }
        sidebarItem(ui, new Rect(bar.x() + 8, bar.bottom() - 130, bar.w() - 18, 33), report, report == current, report.icon(), report.title());
        sidebarItem(ui, new Rect(bar.x() + 8, bar.bottom() - 96, bar.w() - 18, 33), settings, settings == current, settings.icon(), settings.title());
        renderAccount(ui, new Rect(bar.x() + 8, bar.bottom() - 50, bar.w() - 18, 46));
    }

    private void sidebarItem(Ui ui, Rect item, Page page, boolean selected, Icon icon, String title) {
        String id = "nav/" + title;
        float chosen = ui.animate(id, selected ? 1 : 0, 18), hover = ui.animate(id + "/hover", ui.hovered(item) ? 1 : 0, 18);
        // Lyricly marks what is chosen in grey.
        boolean plain = ui.isLinked();
        float radius = plain ? item.h() / 2 : 9;
        int mark = plain ? 0x2CFFFFFF : Theme.withAlpha(ui.accent().base(), 0.24F);
        ui.rounded(item, radius, Theme.mix(Theme.withAlpha(Theme.CARD_HOVER, hover), mark, chosen));
        ui.icon(icon, item.x() + 19, item.centerY(), 17, Theme.mix(Theme.TEXT_SECONDARY, plain ? Theme.WHITE : ui.accent().light(), chosen));
        ui.textFit(title, selected ? TextStyle.LABEL : TextStyle.BODY, item.x() + 37, item.centerY(), item.w() - 46,
                Theme.mix(0xFFD0D0D5, Theme.TEXT, chosen));
        if (ui.clickable(id, item, radius)) open(page);
    }

    private void renderAccount(Ui ui, Rect row) {
        ui.line(row.x() + 8, row.y() - 5, row.w() - 16);
        String name = host.playerName();
        Rect avatar = new Rect(row.x() + 8, row.centerY() - 15, 30, 30);
        PixelImage head = host.playerHead();
        if (head != null) {
            ui.face(head, avatar, 8);
        } else {
            ui.gradient(avatar, 8, ui.accent().light(), ui.accent().base());
            ui.textCentered(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT),
                    TextStyle.HEADLINE, avatar.centerX(), avatar.centerY(), 28, Theme.WHITE);
        }
        float textX = avatar.right() + 10;
        float textWidth = row.right() - textX - 6;
        ui.textFit(name, TextStyle.LABEL, textX, row.centerY() - 8, textWidth, Theme.TEXT);
        ui.textFit(Ui.t(MarketAuth.isLoggedIn() ? "account.signed_in"
                        : MarketAuth.isBusy() ? "account.signing_in" : "account.player"),
                TextStyle.CAPTION, textX, row.centerY() + 9, textWidth, Theme.TEXT_SECONDARY);
    }
}
