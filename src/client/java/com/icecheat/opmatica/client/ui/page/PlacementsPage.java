package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.SchematicLibrary.Problem;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Placements;
import com.icecheat.opmatica.client.ui.Placements.Loaded;
import com.icecheat.opmatica.client.ui.Placements.Option;
import com.icecheat.opmatica.client.ui.Placements.Placed;
import com.icecheat.opmatica.client.ui.Placements.Region;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** The schematics in the world: all placements with their settings, and what is loaded in memory. */
public final class PlacementsPage implements Page {
    private static final float ROW = 68, GAP = 8, OPTION = 44;

    /** What is shown of the opened placement. */
    private enum View { SETTINGS, MATERIALS, CHECK }

    private final HubHost host;
    private final Overlay overlay;
    private final Runnable openLibrary;
    private final Consumer<SchematicInfo> openEditor;
    private final SpotEditor spot = new SpotEditor();
    private boolean showsLoaded;
    private UUID opened;
    /** The opened part of the opened placement, or null. */
    private String region;
    private View view = View.SETTINGS;
    private final MaterialsView materialsView;
    private final CheckView checkView;

    public PlacementsPage(HubHost host, Overlay overlay, Runnable openLibrary, Consumer<SchematicInfo> openEditor) {
        this.host = host;
        this.overlay = overlay;
        this.openLibrary = openLibrary;
        this.openEditor = openEditor;
        materialsView = new MaterialsView(host);
        checkView = new CheckView(host);
    }

    @Override public String id() { return "placements"; }
    @Override public Icon icon() { return Icon.PIN; }

    @Override
    public String heading() {
        Placed placed = opened();
        return placed == null ? title() : region != null ? region : placed.name();
    }

    @Override public String view() { return opened == null ? id() + "/" + showsLoaded : id() + "/" + opened + "/" + (view == View.SETTINGS ? region : view); }

    @Override
    public void reset() {
        opened = null;
        region = null;
        view = View.SETTINGS;
        showsLoaded = false;
    }

    @Override
    public Runnable back() {
        if (opened == null) return null;
        return region != null || view != View.SETTINGS ? () -> show(opened) : () -> opened = null;
    }

    @Override
    public void header(HeaderBar bar) {
        if (opened != null && view == View.MATERIALS && bar.button("materials/copy", Ui.t("materials.copy"), Ui.ButtonStyle.NEUTRAL)) {
            Placed placed = opened();
            String text = placed == null ? null : materialsView.copy(placed);
            if (text != null) {
                host.copyText(text);
                overlay.notice(Ui.t("materials.copied"), true);
            }
        }
        if (opened == null && bar.button("placed/add", Ui.t("placed.add"), Ui.ButtonStyle.ACCENT)) openLibrary.run();
    }

    public void show(UUID placement) {
        opened = placement;
        region = null;
        view = View.SETTINGS;
        checkView.reset();
        spot.reset();
    }

    /** Opens the placement of a file. The selected one wins when there are several. */
    public void show(SchematicInfo info) {
        Placed found = null;
        for (Placed placed : host.placements().placed()) {
            if (info.path().equals(placed.file()) && (found == null || placed.selected())) found = placed;
        }
        if (found != null) show(found.id());
    }

    private Placed opened() {
        if (opened == null) return null;
        for (Placed placed : host.placements().placed()) if (placed.id().equals(opened)) return placed;
        // It was removed, or the player has changed the world.
        reset();
        return null;
    }

    @Override
    public float render(Ui ui, Rect area) {
        Placed placed = opened();
        if (placed == null) return renderList(ui, area);
        if (view == View.MATERIALS) return materialsView.render(ui, area, placed);
        if (view == View.CHECK) return checkView.render(ui, area, placed);
        if (region == null) return renderPlacement(ui, area, placed);
        for (Region part : host.placements().regions(placed.id())) if (part.name().equals(region)) return renderRegion(ui, area, placed, part);
        region = null;
        return renderPlacement(ui, area, placed);
    }

    // ---- Lists -----------------------------------------------------------------------------------------------

    private float renderList(Ui ui, Rect area) {
        List<Placed> placed = host.placements().placed();
        List<Loaded> loaded = host.placements().loaded();
        float y = area.y() + 4;
        String[] labels = {Ui.t("placed.tab.placed", placed.size()), Ui.t("placed.tab.loaded", loaded.size())};
        boolean shown = showsLoaded;
        showsLoaded = ui.segmented("placed/tab", new Rect(area.x(), y, Math.min(320, area.w()), 34), labels, showsLoaded ? 1 : 0) == 1;
        y += 50;
        if (shown ? loaded.isEmpty() : placed.isEmpty()) {
            ui.icon(shown ? Icon.LAYERS : Icon.PIN, area.centerX(), y + 74, 50, 0xFF4C4C52);
            ui.textCentered(Ui.t(shown ? "placed.none_loaded" : "placed.none"), TextStyle.HEADLINE, area.centerX(), y + 126, area.w(), Theme.TEXT);
            ui.textCentered(Ui.t("placed.none_hint"), TextStyle.BODY, area.centerX(), y + 150, area.w(), Theme.TEXT_SECONDARY);
            return y + 180 - area.y();
        }
        if (shown) {
            for (int i = 0; i < loaded.size(); i++) loadedRow(ui, new Rect(area.x(), y + i * (ROW + GAP), area.w(), ROW), i, loaded.get(i));
            return y + loaded.size() * (ROW + GAP) - area.y();
        }
        for (Placed entry : placed) {
            if (row(ui, host, new Rect(area.x(), y, area.w(), ROW), entry)) show(entry.id());
            y += ROW + GAP;
        }
        return y - area.y();
    }

    /** One placement with its two most important switches. Returns true when it was clicked. */
    static boolean row(Ui ui, HubHost host, Rect card, Placed placed) {
        String id = "placed/" + placed.id();
        boolean clicked = ui.cardButton(id, card);
        cover(ui, host, card, placed.file());
        float right = card.right() - 16;
        ui.icon(Icon.CHEVRON_RIGHT, right - 6, card.centerY(), 17, 0xFF6E6E75);
        right -= 28 + Ui.TOGGLE_WIDTH;
        ui.tooltip(id + "/enabled", new Rect(right, card.centerY() - 13, Ui.TOGGLE_WIDTH, 26), Ui.t("placed.option.enabled"));
        if (ui.toggle(id + "/enabled", right, card.centerY() - Ui.TOGGLE_HEIGHT / 2, placed.enabled())) {
            host.placements().toggle(placed.id(), null, Option.ENABLED);
        }
        right -= 42;
        if (ui.quietButton(id + "/visible", new Rect(right, card.centerY() - 16, 32, 32), placed.visible() ? Icon.EYE : Icon.EYE_OFF,
                Ui.t(placed.visible() ? "placed.hide" : "placed.show"), placed.visible() ? Theme.TEXT : 0xFF6E6E75, placed.enabled())) {
            host.placements().toggle(placed.id(), null, Option.VISIBLE);
        }
        float x = card.x() + 66, width = right - x - 12;
        String badge = Ui.t("placed.selected");
        float badgeWidth = placed.selected() ? ui.textWidth(badge, TextStyle.CAPTION) + 16 : 0;
        float nameWidth = Math.min(ui.textWidth(placed.name(), TextStyle.HEADLINE) + 1, width - (badgeWidth == 0 ? 0 : badgeWidth + 8));
        ui.textFit(placed.name(), TextStyle.HEADLINE, x, card.centerY() - 10, nameWidth, placed.enabled() ? Theme.TEXT : Theme.TEXT_SECONDARY);
        if (placed.selected()) {
            Rect pill = new Rect(x + nameWidth + 8, card.centerY() - 20, badgeWidth, 20);
            ui.rounded(pill, 10, Theme.withAlpha(ui.accent().base(), 0.28F));
            ui.text(badge, TextStyle.CAPTION, pill.x() + 8, pill.centerY(), ui.accent().light());
        }
        ui.textFit(summary(placed), TextStyle.CAPTION, x, card.centerY() + 12, width, Theme.TEXT_SECONDARY);
        return clicked;
    }

    private static String summary(Placed placed) {
        String text = text(placed.spot().origin());
        if (placed.spot().rotation() != BlockRotation.NONE) text += "  ·  " + placed.spot().rotation().ordinal() * 90 + "°";
        if (placed.spot().mirror() != BlockMirror.NONE) text += "  ·  " + Ui.t("editor.place_mirror." + placed.spot().mirror().asString());
        return placed.spot().locked() ? text + "  ·  " + Ui.t("placed.option.locked") : text;
    }

    private static String text(BlockPos position) { return position.getX() + ", " + position.getY() + ", " + position.getZ(); }

    private static void cover(Ui ui, HubHost host, Rect card, Path file) {
        Rect cover = new Rect(card.x() + 10, card.y() + 10, card.h() - 20, card.h() - 20);
        SchematicInfo info = info(host, file);
        if (info != null) SchematicTile.cover(ui, cover, host.library(), info);
        else {
            ui.rounded(cover, 8, Theme.CONTROL);
            ui.icon(Icon.BOX, cover.centerX(), cover.centerY(), 22, 0xFF75757C);
        }
    }

    /** The file in the library, or null when it lies somewhere else. */
    private static SchematicInfo info(HubHost host, Path file) {
        for (SchematicInfo info : host.library().entries()) if (info.path().equals(file)) return info;
        return null;
    }

    private void loadedRow(Ui ui, Rect card, int index, Loaded loaded) {
        if (!ui.visible(card)) return;
        String id = "loaded/" + index;
        ui.card(card);
        cover(ui, host, card, loaded.file());
        float right = card.right() - 12, top = card.centerY() - 16;
        right -= 34;
        if (ui.quietButton(id + "/unload", new Rect(right, top, 32, 32), Icon.CLOSE, Ui.t("placed.unload"), Theme.TEXT_SECONDARY, true)) askToUnload(loaded);
        right -= 34;
        if (ui.quietButton(id + "/save", new Rect(right, top, 32, 32), Icon.SAVE, Ui.t("placed.save"), Theme.TEXT_SECONDARY, true)) askToSave(loaded);
        right -= 34;
        if (ui.quietButton(id + "/reload", new Rect(right, top, 32, 32), Icon.REFRESH, Ui.t("placed.reload"), Theme.TEXT_SECONDARY, loaded.file() != null)) {
            host.placements().reload(loaded);
            // The covers show the old content otherwise.
            host.library().refresh();
            overlay.notice(Ui.t("placed.reloaded", loaded.name()), true);
        }
        String place = Ui.t("placed.place");
        right -= ui.buttonWidth(place) + 8;
        if (ui.button(id + "/place", new Rect(right, top, ui.buttonWidth(place), 32), place, Ui.ButtonStyle.NEUTRAL)) {
            host.placements().place(loaded);
            showsLoaded = false;
        }
        float x = card.x() + 66, width = right - x - 12;
        ui.textFit(loaded.name(), TextStyle.HEADLINE, x, card.centerY() - 10, width, Theme.TEXT);
        String text = loaded.placements() == 0 ? Ui.t("placed.count_none") : loaded.placements() == 1 ? Ui.t("placed.count_one")
                : Ui.t("placed.count", loaded.placements());
        if (!loaded.saved()) text += "  ·  " + Ui.t("placed.unsaved");
        ui.textFit(text, TextStyle.CAPTION, x, card.centerY() + 12, width, Theme.TEXT_SECONDARY);
    }

    /** The new file goes where the old one is, or into the schematics folder. */
    private void askToSave(Loaded loaded) {
        SchematicLibrary library = host.library();
        SchematicInfo info = info(host, loaded.file());
        String folder = info == null ? "" : info.folder(), free = loaded.name();
        for (int i = 2; library.checkNewName(free, folder) == Problem.EXISTS; i++) free = loaded.name() + " " + i;
        TextField name = new TextField(100);
        name.set(free);
        String place = folder.isEmpty() ? Ui.t("placed.save_text") : Ui.t("placed.save_text_folder", folder);
        overlay.show(new Overlay.Dialog(Ui.t("placed.save_title"), place, Ui.t("placed.save_confirm"), false, name, entered -> {
            Problem problem = library.checkNewName(entered, folder);
            if (problem != null) return LibraryPage.describe(problem);
            host.placements().save(loaded, library.path(folder), entered.strip(), saved -> {
                overlay.notice(Ui.t(saved ? "placed.saved" : "placed.save_failed", entered.strip()), saved);
                if (saved) library.refresh();
            });
            return null;
        }));
    }

    private void askToUnload(Loaded loaded) {
        if (loaded.placements() == 0 && loaded.saved()) {
            host.placements().unload(loaded);
            return;
        }
        String text = !loaded.saved() ? "placed.unload_text_unsaved" : "placed.unload_text";
        overlay.show(new Overlay.Dialog(Ui.t("placed.unload_title"), Ui.t(text, loaded.name(), loaded.placements()), Ui.t("placed.unload"), true, null, ignored -> {
            host.placements().unload(loaded);
            return null;
        }));
    }

    // ---- One placement ---------------------------------------------------------------------------------------

    private float renderPlacement(Ui ui, Rect area, Placed placed) {
        Placements placements = host.placements();
        float y = area.y() + 4;
        boolean beside = area.w() >= 560;
        float gap = 16, left = beside ? (area.w() - gap) / 2 : area.w();
        float bottom = spot.render(ui, "spot", area.x(), y, left, placed.spot(), player(), target(placed.id(), null));

        float x = beside ? area.x() + left + gap : area.x(), width = beside ? left : area.w(), top = beside ? y : bottom + 14;
        top = options(ui, x, top, width, placed.id(), null, new Option[]{Option.ENABLED, Option.VISIBLE, Option.LOCKED, Option.IGNORES_ENTITIES, Option.FRAMED},
                new boolean[]{placed.enabled(), placed.visible(), placed.spot().locked(), placed.ignoresEntities(), placed.framed()}, placed.enabled()) + 12;
        float half = (width - GAP) / 2;
        SchematicInfo info = info(host, placed.file());
        if (ui.actionButton("placed/materials", new Rect(x, top, half, 36), Icon.LIST, Ui.t("placed.materials"), true)) view = View.MATERIALS;
        if (ui.actionButton("placed/verify", new Rect(x + half + GAP, top, half, 36), Icon.VERIFY, Ui.t("placed.verify"), true)) view = View.CHECK;
        top += 36 + GAP;
        if (ui.actionButton("placed/rename", new Rect(x, top, half, 36), Icon.PENCIL, Ui.t("library.rename"), true)) askForName(placed);
        if (ui.actionButton("placed/edit", new Rect(x + half + GAP, top, half, 36), Icon.BOX, Ui.t("placed.edit"), info != null)) openEditor.accept(info);
        top += 36 + GAP;
        if (ui.actionButton("placed/select", new Rect(x, top, half, 36), Icon.CHECK, Ui.t(placed.selected() ? "placed.selected" : "placed.select"), !placed.selected())) {
            placements.select(placed.id());
        }
        if (ui.actionButton("placed/remove", new Rect(x + half + GAP, top, half, 36), Icon.TRASH, Ui.t("placed.remove"), !placed.spot().locked())) askToRemove(placed);
        y = Math.max(bottom, top + 36);
        return (placed.regions() > 1 || placed.regionsChanged() ? renderRegions(ui, area, y + 30, placed) : y) - area.y();
    }

    private void askForName(Placed placed) {
        TextField name = new TextField(100);
        name.set(placed.name());
        overlay.show(new Overlay.Dialog(Ui.t("placed.rename_title"), Ui.t("placed.rename_text"), Ui.t("library.rename"), false, name, entered -> {
            if (entered.isBlank()) return Ui.t("library.problem.name_empty");
            host.placements().rename(placed.id(), entered.strip());
            return null;
        }));
    }

    private void askToRemove(Placed placed) {
        overlay.show(new Overlay.Dialog(Ui.t("placed.remove_title"), Ui.t("placed.remove_text", placed.name()), Ui.t("placed.remove"), true, null, ignored -> {
            host.placements().remove(placed.id());
            opened = null;
            return null;
        }));
    }

    private BlockPos player() {
        Vec3d position = host.playerMode().player().position();
        return position == null ? null : BlockPos.ofFloored(position);
    }

    private SpotEditor.Target target(UUID id, String part) {
        Placements placements = host.placements();
        return new SpotEditor.Target() {
            @Override public void move(BlockPos origin) { placements.move(id, part, origin); }
            @Override public void turn(BlockRotation rotation, BlockMirror mirror) { placements.turn(id, part, rotation, mirror); }
            @Override public void lock(Direction.Axis axis, boolean locked) { placements.lockAxis(id, part, axis, locked); }
        };
    }

    /** A card with switches. Returns its bottom. */
    private float options(Ui ui, float x, float y, float width, UUID id, String part, Option[] options, boolean[] values, boolean enabled) {
        Rect card = new Rect(x, y, width, options.length * OPTION);
        ui.card(card);
        for (int i = 0; i < options.length; i++) {
            float center = y + (i + 0.5F) * OPTION;
            if (i > 0) ui.line(x + 16, y + i * OPTION, width - 32);
            // What is switched off can't be visible.
            boolean usable = options[i] != Option.VISIBLE || enabled;
            ui.textFit(Ui.t("placed.option." + options[i].name().toLowerCase(Locale.ROOT)), TextStyle.BODY, x + 16, center,
                    width - 48 - Ui.TOGGLE_WIDTH, usable ? Theme.TEXT : 0xFF636368);
            boolean used = ui.toggle("option/" + options[i], card.right() - 16 - Ui.TOGGLE_WIDTH, center - Ui.TOGGLE_HEIGHT / 2, values[i]);
            if (used && usable) host.placements().toggle(id, part, options[i]);
        }
        return card.bottom();
    }

    // ---- Regions ---------------------------------------------------------------------------------------------

    private float renderRegions(Ui ui, Rect area, float y, Placed placed) {
        Placements placements = host.placements();
        ui.text(Ui.t("placed.regions", placed.regions()), TextStyle.HEADLINE, area.x() + 2, y, Theme.TEXT);
        float right = area.right();
        String[] actions = {"reset", "all_off", "all_on"};
        for (String action : actions) {
            String label = Ui.t("placed.regions." + action);
            right -= ui.buttonWidth(label);
            boolean usable = !action.equals("reset") || placed.regionsChanged() && !placed.spot().locked();
            if (ui.actionButton("regions/" + action, new Rect(right, y - 15, ui.buttonWidth(label), 30), null, label, usable)) {
                if (action.equals("reset")) placements.reset(placed.id(), null);
                else placements.enableRegions(placed.id(), action.equals("all_on"));
            }
            right -= GAP;
        }
        y += 26;
        for (Region part : placements.regions(placed.id())) {
            Rect card = new Rect(area.x(), y, area.w(), 54);
            y += 54 + GAP;
            if (!ui.visible(card)) continue;
            String id = "region/" + part.name();
            boolean clicked = ui.cardButton(id, card);
            float edge = card.right() - 16;
            ui.icon(Icon.CHEVRON_RIGHT, edge - 6, card.centerY(), 17, 0xFF6E6E75);
            edge -= 28 + Ui.TOGGLE_WIDTH;
            if (ui.toggle(id + "/enabled", edge, card.centerY() - Ui.TOGGLE_HEIGHT / 2, part.enabled())) placements.toggle(placed.id(), part.name(), Option.ENABLED);
            ui.textFit(part.name(), TextStyle.LABEL, card.x() + 16, card.centerY() - 9, edge - card.x() - 30, part.enabled() ? Theme.TEXT : Theme.TEXT_SECONDARY);
            String text = text(part.spot().origin());
            ui.textFit(part.changed() ? text + "  ·  " + Ui.t("placed.changed") : text, TextStyle.CAPTION, card.x() + 16, card.centerY() + 10,
                    edge - card.x() - 30, Theme.TEXT_SECONDARY);
            if (clicked) {
                region = part.name();
                spot.reset();
            }
        }
        return y;
    }

    private float renderRegion(Ui ui, Rect area, Placed placed, Region part) {
        float y = area.y() + 4;
        boolean beside = area.w() >= 560;
        float gap = 16, left = beside ? (area.w() - gap) / 2 : area.w();
        float bottom = spot.render(ui, "spot", area.x(), y, left, part.spot(), player(), target(placed.id(), part.name()));
        float x = beside ? area.x() + left + gap : area.x(), width = beside ? left : area.w(), top = beside ? y : bottom + 14;
        top = options(ui, x, top, width, placed.id(), part.name(), new Option[]{Option.ENABLED, Option.VISIBLE, Option.IGNORES_ENTITIES},
                new boolean[]{part.enabled(), part.visible(), part.ignoresEntities()}, part.enabled()) + 12;
        if (ui.actionButton("region/reset", new Rect(x, top, width, 36), Icon.UNDO, Ui.t("placed.regions.reset"), part.changed() && !placed.spot().locked())) {
            host.placements().reset(placed.id(), part.name());
        }
        return Math.max(bottom, top + 36) - area.y();
    }
}
