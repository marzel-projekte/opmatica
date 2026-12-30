package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.core.UiSettings;

import java.nio.file.Path;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** The folders and schematics as covers, the details of the one that was opened, and the choice of another folder for it. */
public final class LibraryPage implements Page {
    private enum Filter { ALL, RECENT, MAPART }

    private enum Sort {
        NEWEST(Comparator.comparingLong(SchematicInfo::modified).reversed()),
        NAME(Comparator.comparing(SchematicInfo::title, String.CASE_INSENSITIVE_ORDER)),
        BIGGEST(Comparator.comparingLong(LibraryPage::volume).reversed());

        final Comparator<SchematicInfo> order;

        Sort(Comparator<SchematicInfo> order) { this.order = order; }
    }

    private static final float ROW = 38;

    private final HubHost host;
    private final Overlay overlay;
    private final TextField search = new TextField(60);
    private Filter filter = Filter.ALL;
    private Sort sort;
    /** The folder that is shown, empty for the schematics folder itself. */
    private String folder = "";
    private List<SchematicInfo> matched;
    private List<Object> matchedFor;
    private SchematicInfo opened;
    /** The schematic that is looking for another folder. */
    private SchematicInfo moving;
    /** Goes back to the page that has asked for another folder, or null. */
    private Runnable afterMoving;
    /** A schematic is being read to paste it. */
    private boolean reading;
    private final Consumer<SchematicInfo> openViewer;
    private final Consumer<SchematicInfo> openEditor;
    private final Consumer<SchematicInfo> openPlayer;
    private final Consumer<SchematicInfo> openPlacement;

    public LibraryPage(HubHost host, Overlay overlay, Consumer<SchematicInfo> openViewer, Consumer<SchematicInfo> openEditor,
                       Consumer<SchematicInfo> openPlayer, Consumer<SchematicInfo> openPlacement) {
        this.openPlayer = openPlayer;
        this.openPlacement = openPlacement;
        this.openViewer = openViewer;
        this.openEditor = openEditor;
        this.host = host;
        this.overlay = overlay;
        sort = Arrays.stream(Sort.values()).filter(value -> value.name().equals(UiSettings.getLibrarySort()))
                .findFirst().orElse(Sort.NEWEST);
    }

    @Override public String id() { return "library"; }
    @Override public Icon icon() { return Icon.LIBRARY; }
    @Override
    public String heading() {
        if (moving != null) return Ui.t("library.move_heading", moving.title());
        return opened != null ? opened.title() : folder.isEmpty() ? title() : SchematicLibrary.name(folder);
    }

    @Override
    public String view() {
        if (moving != null) return id() + "/move";
        return id() + "/" + (opened != null ? opened.key() : folder);
    }

    /** The folder stays, so that the player finds the next schematic of it after a visit to the editor. */
    @Override
    public void reset() {
        opened = null;
        moving = null;
        afterMoving = null;
    }

    @Override
    public Runnable back() {
        if (moving != null) return this::stopMoving;
        if (opened != null) return () -> opened = null;
        return folder.isEmpty() ? null : () -> folder = SchematicLibrary.parent(folder);
    }

    @Override
    public void header(HeaderBar bar) {
        SchematicLibrary library = host.library();
        if (moving != null) {
            if (bar.icon("library/new_folder", Icon.PLUS, Ui.t("library.new_folder"), true)) askForFolder("", created -> {});
            return;
        }
        if (opened != null) {
            if (bar.button("library/manage", Ui.t("library.manage"), Ui.ButtonStyle.NEUTRAL)) overlay.showMenu(bar.last(), fileActions(opened));
            return;
        }
        if (bar.button("library/import", Ui.t("library.import"), Ui.ButtonStyle.ACCENT)) host.pickSchematics(this::importFiles);
        if (bar.icon("library/folder", Icon.FOLDER, Ui.t("library.open_folder"), true)) host.openFolder(library.path(folder));
        if (bar.icon("library/new_folder", Icon.PLUS, Ui.t("library.new_folder"), true)) askForFolder(folder, created -> folder = created);
        if (bar.icon("library/refresh", Icon.REFRESH, Ui.t("refresh"), !library.isLoading())) library.refresh();
    }

    public void show(SchematicInfo info) {
        opened = info;
        moving = null;
    }

    /** Lets the player choose a folder for the schematic. */
    public void chooseFolder(SchematicInfo info, Runnable afterwards) {
        moving = info;
        afterMoving = afterwards;
    }

    private void stopMoving() {
        Runnable afterwards = afterMoving;
        moving = null;
        afterMoving = null;
        if (afterwards != null) afterwards.run();
    }

    private static long volume(SchematicInfo info) { return (long) info.width() * info.height() * info.length(); }

    @Override
    public float render(Ui ui, Rect area) {
        if (moving != null) return renderFolders(ui, area, moving);
        if (opened != null) return renderDetails(ui, area, opened);
        // Another program may have removed the folder.
        while (!folder.isEmpty() && !host.library().isLoading() && !host.library().folders().contains(folder)) folder = SchematicLibrary.parent(folder);
        return renderList(ui, area);
    }

    // ---- List ------------------------------------------------------------------------------------------------

    private float renderList(Ui ui, Rect area) {
        SchematicLibrary library = host.library();
        float y = area.y() + 4;
        String[] sorts = labels("library.sort.", Sort.values());
        float sortWidth = 0;
        for (String label : sorts) sortWidth = Math.max(sortWidth, ui.textWidth(label, TextStyle.LABEL) + 48);
        float filterWidth = Math.min(236, area.w() - sortWidth - 10);
        // A narrow window gives the search a row of its own.
        boolean narrow = area.w() - filterWidth - sortWidth - 20 < 150;
        float searchX = narrow ? area.x() : area.x() + filterWidth + 10;
        ui.textField("library/search", new Rect(searchX, y, narrow ? area.w() : area.right() - sortWidth - 10 - searchX, 34), search, Icon.SEARCH,
                Ui.t("library.search"));
        if (narrow) y += 42;
        filter = Filter.values()[ui.segmented("library/filter", new Rect(area.x(), y, filterWidth, 34),
                labels("library.filter.", Filter.values()), filter.ordinal())];
        Rect sorting = new Rect(area.right() - sortWidth, y, sortWidth, 34);
        ui.tooltip("library/sort", sorting, Ui.t("library.sort"));
        if (ui.actionButton("library/sort", sorting, Icon.SORT, sorts[sort.ordinal()], filter != Filter.RECENT)) {
            sort = Sort.values()[(sort.ordinal() + 1) % sorts.length];
            UiSettings.setLibrarySort(sort.name());
            host.saveConfig();
        }
        y += 52;

        // Folders only make sense while nothing is searched for.
        boolean browsing = isBrowsing();
        List<String> folders = browsing ? library.folders().stream().filter(name -> SchematicLibrary.parent(name).equals(folder)).toList() : List.of();
        List<SchematicInfo> shown = matching(library);
        int count = folders.size() + shown.size();
        if (count == 0) return renderEmpty(ui, area, y, library) - area.y();
        int columns = SchematicTile.columns(area.w());
        float width = SchematicTile.width(area.w(), columns), height = SchematicTile.height(width);
        for (int i = 0; i < count; i++) {
            Rect tile = new Rect(area.x() + i % columns * (width + SchematicTile.GAP),
                    y + i / columns * (height + 10), width, height);
            if (!ui.visible(tile)) continue;
            if (i < folders.size()) {
                String name = folders.get(i), id = "library/folder/" + name;
                if (SchematicTile.renderFolder(ui, id, tile, library, name)) folder = name;
                Rect menu = SchematicTile.menuButton(ui, id, tile);
                if (menu != null) overlay.showMenu(menu, actions(name));
                continue;
            }
            SchematicInfo info = shown.get(i - folders.size());
            String id = "library/tile/" + info.key(), caption = SchematicTile.summary(info);
            if (!browsing && !info.folder().isEmpty()) caption = info.folder() + " · " + caption;
            if (SchematicTile.render(ui, id, tile, library, info, caption)) opened = info;
            Rect menu = SchematicTile.menuButton(ui, id, tile);
            if (menu != null) overlay.showMenu(menu, actions(info));
        }
        int rows = (count + columns - 1) / columns;
        return y + rows * (height + 10) - area.y();
    }

    private static String[] labels(String prefix, Enum<?>[] values) {
        return Arrays.stream(values).map(value -> Ui.t(prefix + value.name().toLowerCase(Locale.ROOT)))
                .toArray(String[]::new);
    }

    private boolean isBrowsing() { return filter == Filter.ALL && search.text().isBlank(); }

    private List<SchematicInfo> matching(SchematicLibrary library) {
        String query = search.text().strip().toLowerCase(Locale.ROOT);
        // The library makes a new list of its entries for every change, so comparing them is quick.
        List<Object> wanted = List.of(library.entries(), library.recentKeys(), filter, sort, query, folder);
        if (!wanted.equals(matchedFor)) {
            matched = match(library, query);
            matchedFor = wanted;
        }
        return matched;
    }

    private List<SchematicInfo> match(SchematicLibrary library, String query) {
        // Recently used schematics keep the order in which they were used.
        List<SchematicInfo> result = new ArrayList<>(filter == Filter.RECENT ? library.recentEntries() : library.entries());
        if (isBrowsing()) result.removeIf(info -> !info.folder().equals(folder));
        result.removeIf(info -> filter == Filter.MAPART && !info.isMapart()
                || !(info.key() + " " + info.author()).toLowerCase(Locale.ROOT).contains(query));
        if (filter != Filter.RECENT) result.sort(sort.order.thenComparing(Sort.NAME.order));
        return result;
    }

    private float renderEmpty(Ui ui, Rect area, float y, SchematicLibrary library) {
        String key = library.isLoading() ? "library.loading"
                : isBrowsing() && !folder.isEmpty() ? "library.empty_folder"
                : library.entries().isEmpty() ? "library.empty"
                : filter == Filter.RECENT && search.text().isBlank() ? "library.empty_recent" : "library.empty_search";
        ui.icon(Icon.LIBRARY, area.centerX(), y + 80, 56, 0xFF55555B);
        ui.textCentered(Ui.t(key), TextStyle.HEADLINE, area.centerX(), y + 136, area.w(), Theme.TEXT);
        if (key.equals("library.empty") || key.equals("library.empty_folder")) {
            ui.textCentered(Ui.t("library.empty_hint"), TextStyle.BODY, area.centerX(), y + 160, area.w(), Theme.TEXT_SECONDARY);
        }
        return y + 190;
    }

    public void importFiles(List<Path> files) {
        String target = folder;
        host.library().importFiles(files, target, result -> {
            int count = result.imported().size();
            if (!result.rejected().isEmpty()) {
                String name = result.rejected().getFirst();
                int others = result.rejected().size() - 1;
                overlay.notice(others == 0 ? Ui.t("library.import_failed", name)
                        : Ui.t("library.import_failed_more", name, others), false);
            } else if (!result.empty().isEmpty()) {
                overlay.notice(Ui.t("library.import_empty", result.empty().getFirst()), false);
            } else if (count == 1) {
                overlay.notice(Ui.t("library.imported_one", result.imported().getFirst().title()), true);
            } else {
                overlay.notice(Ui.t("library.imported", count), true);
            }
            if (count > 0) {
                opened = null;
                moving = null;
                folder = target;
                filter = Filter.ALL;
                search.set("");
            }
        });
    }

    // ---- Details ---------------------------------------------------------------------------------------------

    private float renderDetails(Ui ui, Rect area, SchematicInfo info) {
        float y = area.y() + 4;
        float coverSize = Math.min(300, area.w() * 0.42F);
        SchematicTile.cover(ui, new Rect(area.x(), y, coverSize, coverSize), host.library(), info);

        float x = area.x() + coverSize + 26, width = area.right() - x;
        List<String[]> facts = facts(info);
        Rect card = new Rect(x, y, width, facts.size() * ROW);
        ui.card(card);
        for (int i = 0; i < facts.size(); i++) {
            float center = card.y() + (i + 0.5F) * ROW;
            if (i > 0) ui.line(card.x() + 16, card.y() + i * ROW, card.w() - 32);
            String label = facts.get(i)[0];
            float labelWidth = ui.textWidth(label, TextStyle.BODY);
            ui.text(label, TextStyle.BODY, card.x() + 16, center, Theme.TEXT_SECONDARY);
            float space = card.w() - 44 - labelWidth;
            String value = facts.get(i)[1];
            ui.textFit(value, TextStyle.LABEL, card.right() - 16 - Math.min(space, ui.textWidth(value, TextStyle.LABEL)),
                    center, space + 1, Theme.TEXT);
        }

        float buttonY = card.bottom() + 16;
        float half = (width - 10) / 2;
        if (info.damaged()) {
            buttonY += ui.paragraph(Ui.t("library.damaged_text"), TextStyle.BODY, x, buttonY + 8, width, Theme.WARNING) + 8;
        } else {
            boolean inside = host.inside() == HubHost.Inside.BUILDER;
            if (inside) {
                if (ui.button("library/paste", new Rect(x, buttonY, width, 38), Ui.t("paste.start"), Ui.ButtonStyle.ACCENT)) paste(info);
                buttonY += 48;
            } else if (host.inside() == HubHost.Inside.GUEST) {
                buttonY += ui.paragraph(Ui.t("paste.guest"), TextStyle.CAPTION, x + 2, buttonY + 6, width - 4, Theme.TEXT_SECONDARY) + 10;
            }
            if (ui.button("library/load", new Rect(x, buttonY, width, 38), Ui.t("library.load"), inside ? Ui.ButtonStyle.NEUTRAL : Ui.ButtonStyle.ACCENT)) {
                load(info);
            }
            buttonY += 48;
            if (host.isPlaced(info)) {
                if (ui.actionButton("library/placement", new Rect(x, buttonY, width, 34), Icon.PIN, Ui.t("placed.manage"), true)) openPlacement.accept(info);
                buttonY += 42;
            }
            if (ui.actionButton("library/view", new Rect(x, buttonY, half, 34), Icon.EYE, Ui.t("library.view"), true)) {
                openViewer.accept(info);
            }
            if (ui.actionButton("library/edit", new Rect(x + half + 10, buttonY, half, 34), Icon.BOX, Ui.t("viewer.edit"), true)) {
                openEditor.accept(info);
            }
            buttonY += 42;
            if (ui.actionButton("library/player", new Rect(x, buttonY, width, 34), Icon.PERSON, Ui.t("library.player"), true)) openPlayer.accept(info);
            buttonY += 34;
        }
        return Math.max(buttonY, y + coverSize) - area.y();
    }

    private static List<String[]> facts(SchematicInfo info) {
        List<String[]> facts = new ArrayList<>();
        if (!info.damaged()) {
            facts.add(new String[]{Ui.t("library.size"), SchematicTile.size(info)});
            if (info.isMapart()) facts.add(new String[]{Ui.t("library.mapart"), SchematicTile.maps(info)});
            if (info.blocks() >= 0) facts.add(new String[]{Ui.t("library.blocks"), SchematicTile.number(info.blocks())});
        }
        if (!info.author().isBlank()) facts.add(new String[]{Ui.t("library.author"), info.author()});
        facts.add(new String[]{Ui.t("library.format"), info.format().label + " (" + info.format().extension + ")"});
        facts.add(new String[]{Ui.t("library.file_size"),
                info.fileSize() < 1 << 20 ? Math.max(1, info.fileSize() >> 10) + " KB"
                        : String.format(Locale.getDefault(), "%.1f MB", info.fileSize() / 1048576.0)});
        facts.add(new String[]{Ui.t("library.modified"),
                SchematicTile.plainSpaces(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(new Date(info.modified())))});
        if (!info.folder().isEmpty()) facts.add(new String[]{Ui.t("library.folder"), info.folder()});
        return facts;
    }

    /** Reads the schematic, and then lets the player choose a place for it in the one in which they are. */
    private void paste(SchematicInfo info) {
        if (reading) return;
        reading = true;
        overlay.notice(Ui.t("workspace.loading"), true);
        host.library().open(info, result -> {
            reading = false;
            if (result.document() == null) {
                overlay.notice(Ui.t(result.tooBig() ? "paste.too_big" : "workspace.failed"), false);
                return;
            }
            // The player may have done something else in the meantime.
            if (host.inside() != HubHost.Inside.BUILDER || overlay.isOpen()) return;
            Runnable start = () -> {
                host.library().markUsed(info);
                host.saveConfig();
                host.paste(info, result.document());
            };
            if (result.gap().isMissing()) VersionWarning.ask(overlay, info.title(), result.gap(), Ui.t("paste.anyway"), start);
            else start.run();
        });
    }

    /** Places the schematic in the world. */
    public void load(SchematicInfo info) {
        // Reading a big one takes a moment.
        overlay.notice(Ui.t("workspace.loading"), true);
        host.placeSchematic(info, position -> {
            if (position == null) {
                overlay.notice(Ui.t("library.load_failed", info.title()), false);
                return;
            }
            host.library().markUsed(info);
            host.saveConfig();
            Workspace workspace = host.workspace();
            boolean unsaved = workspace.isChanged() && workspace.info().path().equals(info.path());
            overlay.notice(unsaved ? Ui.t("library.loaded_unsaved")
                    : Ui.t("library.loaded", info.title(), position.getX(), position.getY(), position.getZ()), true);
            // Whoever has opened it already knows.
            if (workspace.isReady() && workspace.info().path().equals(info.path())) return;
            host.library().open(info, result -> {
                if (result.gap().isMissing() && !overlay.isOpen()) VersionWarning.show(overlay, info.title(), result.gap());
            });
        });
    }

    private void askForName(SchematicInfo info) {
        TextField name = new TextField(100);
        name.set(info.title());
        String text = Ui.t(host.isPlaced(info) ? "library.rename_text_placed" : "library.rename_text");
        overlay.show(new Overlay.Dialog(Ui.t("library.rename_title"), text, Ui.t("library.rename"), false, name, entered -> {
            SchematicLibrary.Problem problem = host.library().rename(info, entered, renamed -> {
                if (opened == info) opened = renamed;
                host.workspace().renamed(info, renamed);
            });
            if (problem == null) host.saveConfig();
            return problem == null ? null : describe(problem);
        }));
    }

    private void askToRemove(SchematicInfo info) { askToRemove(info, () -> {}); }

    /** @param afterwards runs once the file is gone */
    void askToRemove(SchematicInfo info, Runnable afterwards) {
        String text = Ui.t(host.isPlaced(info) ? "library.remove_text_placed" : "library.remove_text",
                info.title(), "opmatica/" + host.library().removedFolder().getFileName());
        overlay.show(new Overlay.Dialog(Ui.t("library.remove_title"), text, Ui.t("library.remove"), true, null, ignored -> {
            SchematicLibrary.Problem problem = host.library().remove(info);
            if (problem != null) return describe(problem);
            opened = null;
            afterwards.run();
            host.saveConfig();
            overlay.notice(Ui.t("library.removed", info.title()), true);
            return null;
        }));
    }

    // ---- Menus and folders -----------------------------------------------------------------------------------

    private List<Overlay.Action> actions(SchematicInfo info) {
        List<Overlay.Action> actions = new ArrayList<>();
        if (!info.damaged()) {
            if (host.inside() == HubHost.Inside.BUILDER) actions.add(new Overlay.Action(Icon.PLUS, Ui.t("paste.start"), () -> paste(info)));
            actions.add(new Overlay.Action(Icon.BOX, Ui.t("viewer.edit"), () -> openEditor.accept(info)));
            actions.add(new Overlay.Action(Icon.EYE, Ui.t("library.view"), () -> openViewer.accept(info)));
            actions.add(new Overlay.Action(Icon.PIN, Ui.t("library.load"), () -> load(info)));
            actions.add(new Overlay.Action(Icon.FILM, Ui.t("timelapse.title"), () -> host.openTimeLapse(info)));
        }
        actions.addAll(fileActions(info));
        return actions;
    }

    /** For pages that show schematics without their folders. */
    List<Overlay.Action> shortActions(SchematicInfo info) {
        return List.of(new Overlay.Action(Icon.PENCIL, Ui.t("library.rename"), () -> askForName(info)),
                new Overlay.Action(Icon.TRASH, Ui.t("library.remove"), true, () -> askToRemove(info)));
    }

    private List<Overlay.Action> fileActions(SchematicInfo info) {
        return List.of(new Overlay.Action(Icon.PENCIL, Ui.t("library.rename"), () -> askForName(info)),
                new Overlay.Action(Icon.FOLDER, Ui.t("library.move"), () -> moving = info),
                new Overlay.Action(Icon.LIBRARY, Ui.t("library.open_folder"), () -> host.openFolder(info.path().getParent())),
                new Overlay.Action(Icon.TRASH, Ui.t("library.remove"), true, () -> askToRemove(info)));
    }

    private List<Overlay.Action> actions(String directory) {
        return List.of(new Overlay.Action(Icon.PENCIL, Ui.t("library.rename"), () -> askForFolderName(directory)),
                new Overlay.Action(Icon.FOLDER, Ui.t("library.open_folder"), () -> host.openFolder(host.library().path(directory))),
                new Overlay.Action(Icon.TRASH, Ui.t("library.remove"), true, () -> askToRemoveFolder(directory)));
    }

    /** All folders as a tree. A click moves the schematic there. */
    private float renderFolders(Ui ui, Rect area, SchematicInfo info) {
        float y = area.y() + 4;
        y += ui.paragraph(Ui.t(host.isPlaced(info) ? "library.move_text_placed" : "library.move_text"), TextStyle.BODY, area.x(), y + 8, area.w(),
                host.isPlaced(info) ? Theme.WARNING : Theme.TEXT_SECONDARY) + 14;
        List<String> targets = new ArrayList<>(host.library().folders());
        targets.addFirst("");
        for (String target : targets) {
            Rect row = new Rect(area.x(), y, area.w(), ROW);
            y += ROW + 6;
            if (!ui.visible(row)) continue;
            boolean here = target.equals(info.folder());
            float x = row.x() + 16 + (target.isEmpty() ? 0 : 20 * (1 + target.chars().filter(c -> c == '/').count()));
            boolean chosen = false;
            if (here) ui.card(row);
            else chosen = ui.cardButton("library/target/" + target, row);
            ui.icon(target.isEmpty() ? Icon.LIBRARY : Icon.FOLDER, x + 8, row.centerY(), 17, here ? 0xFF75757C : ui.accent().light());
            String note = here ? Ui.t("library.move_here") : "";
            float noteWidth = ui.textWidth(note, TextStyle.CAPTION);
            ui.textRight(note, TextStyle.CAPTION, row.right() - 16, row.centerY(), Theme.TEXT_SECONDARY);
            ui.textFit(target.isEmpty() ? title() : SchematicLibrary.name(target), TextStyle.LABEL, x + 26, row.centerY(),
                    row.right() - x - 52 - noteWidth, here ? Theme.TEXT_SECONDARY : Theme.TEXT);
            if (chosen) move(info, target);
        }
        return y - area.y();
    }

    private void move(SchematicInfo info, String target) {
        SchematicLibrary.Problem problem = host.library().move(info, target, moved -> {
            if (opened == info) opened = moved;
            host.workspace().renamed(info, moved);
        });
        if (problem != null) {
            overlay.notice(describe(problem), false);
            return;
        }
        stopMoving();
        host.saveConfig();
        overlay.notice(Ui.t("library.moved", info.title(), target.isEmpty() ? title() : SchematicLibrary.name(target)), true);
    }

    private void askForFolder(String parent, Consumer<String> done) {
        overlay.show(new Overlay.Dialog(Ui.t("library.new_folder"), Ui.t("library.new_folder_text"), Ui.t("library.new_folder_confirm"), false,
                new TextField(100), entered -> {
            SchematicLibrary.Problem problem = host.library().createFolder(parent, entered, done);
            return problem == null ? null : describe(problem);
        }));
    }

    private boolean isAnyPlaced(String directory) { return host.library().entriesBelow(directory).stream().anyMatch(host::isPlaced); }

    private void askForFolderName(String directory) {
        TextField name = new TextField(100);
        name.set(SchematicLibrary.name(directory));
        String text = Ui.t(isAnyPlaced(directory) ? "library.rename_folder_text_placed" : "library.rename_text");
        overlay.show(new Overlay.Dialog(Ui.t("library.rename_folder_title"), text, Ui.t("library.rename"), false, name, entered -> {
            SchematicLibrary.Problem problem = host.library().renameFolder(directory, entered, host.workspace()::renamed);
            if (problem == null) host.saveConfig();
            return problem == null ? null : describe(problem);
        }));
    }

    private void askToRemoveFolder(String directory) {
        String text = Ui.t(isAnyPlaced(directory) ? "library.remove_folder_text_placed" : "library.remove_folder_text",
                SchematicLibrary.name(directory), SchematicTile.count(host.library().entriesBelow(directory).size()),
                "opmatica/" + host.library().removedFolder().getFileName());
        overlay.show(new Overlay.Dialog(Ui.t("library.remove_folder_title"), text, Ui.t("library.remove"), true, null, ignored -> {
            SchematicLibrary.Problem problem = host.library().removeFolder(directory);
            if (problem != null) return describe(problem);
            host.saveConfig();
            overlay.notice(Ui.t("library.removed", SchematicLibrary.name(directory)), true);
            return null;
        }));
    }

    static String describe(SchematicLibrary.Problem problem) {
        return Ui.t("library.problem." + problem.name().toLowerCase(Locale.ROOT));
    }
}
