package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.palette.BlockCatalog;
import com.icecheat.opmatica.client.palette.Matcher;
import com.icecheat.opmatica.client.palette.PaletteBlock;
import com.icecheat.opmatica.client.palette.PaletteStudio;
import com.icecheat.opmatica.client.palette.PaletteStudio.Filter;
import com.icecheat.opmatica.client.palette.PaletteStudio.Pick;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.Overlay;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Finds blocks that fit to a block or a colour, and gradients between two of them. */
public final class PalettePage implements Page {
    private static final float MIN_HEIGHT = 520;
    private static final float SLOT = 46, TILE = 44, GAP = 8;
    /** Shows through glass and between leaves. */
    private static final int BEHIND = 0xFF8FA9C4;
    private static final int PICKER = 48;

    /** Describes a picture, so that it is only made again when it would look different. */
    private record Drawn(List<Object> content, int columns, int rows, int cell) {}

    private interface Cells { PixelImage at(int column, int row); }

    private final HubHost host;
    private final Overlay overlay;
    private final Consumer<SchematicInfo> saved;
    private int slot;
    private PaletteBlock chosen;
    private final TextField search = new TextField(50);
    private String searched;
    private int searchedBlocks;
    private List<Workspace.Material> found = List.of();

    private final TextField hex = new TextField(7);
    /** The colour that the text field and the picker show. */
    private int shownColor;
    private float hue, saturation, brightness;
    private PixelImage shades, hues;
    private float shadesHue = -1;

    private Drawn drawn;
    private PixelImage picture;

    public PalettePage(HubHost host, Overlay overlay, Consumer<SchematicInfo> saved) {
        this.host = host;
        this.overlay = overlay;
        this.saved = saved;
    }

    @Override public String id() { return "palette"; }
    @Override public Icon icon() { return Icon.SWATCHES; }
    @Override public float bottomPadding() { return 0; }

    @Override
    public void header(HeaderBar bar) {
        PaletteStudio studio = host.palette();
        PaletteStudio.Mode[] modes = PaletteStudio.Mode.values();
        studio.mode = modes[bar.segmented("palette/mode", 270, EditorPage.labels("palette.mode.", modes), studio.mode.ordinal())];
    }

    @Override
    public float render(Ui ui, Rect area) {
        PaletteStudio studio = host.palette();
        BlockCatalog catalog = studio.catalog();
        WorkspacePage.Split split = WorkspacePage.split(new Rect(area.x(), area.y() + 2, area.w(), Math.max(MIN_HEIGHT, area.h() - 28)));
        if (!catalog.load()) {
            float width = Math.min(260, area.w()), y = area.y() + area.h() * 0.38F;
            ui.textCentered(Ui.t("palette.loading"), TextStyle.HEADLINE, area.centerX(), y, area.w(), Theme.TEXT);
            Rect bar = new Rect(area.centerX() - width / 2, y + 24, width, 6);
            ui.rounded(bar, 3, Theme.CONTROL_HOVER);
            ui.rounded(new Rect(bar.x(), bar.y(), Math.max(6, bar.w() * catalog.progress()), bar.h()), 3, ui.accent().base());
            return split.height() + 2;
        }
        if (studio.mode == PaletteStudio.Mode.SIMILAR) {
            slot = 0;
            renderSimilar(ui, split.pane(), studio);
        } else {
            renderGradient(ui, split.pane(), studio);
        }
        renderPanel(ui, split.panel(), studio);
        return split.height() + 2;
    }

    // ---- Similar blocks --------------------------------------------------------------------------------------

    private void renderSimilar(Ui ui, Rect area, PaletteStudio studio) {
        PaletteStudio.Similar similar = studio.similar();
        boolean floor = studio.filter().floor();
        Rect pane = new Rect(area.x(), area.y(), area.w(), 128);
        PixelImage own = look(studio, 0);
        PixelImage other = chosen == null ? own : chosen.face(floor).picture();
        int cell = Math.max(4, (int) ((pane.h() - 16) * ui.scale() / 5));
        // The middle shows how both look mixed, the sides show them alone.
        int columns = (int) ((pane.w() - 16) * ui.scale() / cell);
        drawBlocks(ui, pane, new Drawn(List.of(studio.pick(0), floor, chosen == null ? "" : chosen), columns, 5, cell), (x, y) -> {
            float side = (x + 0.5F) / columns;
            return side < 0.3F || side < 0.7F && PaletteStudio.noise(x, y) < 0.5F ? own : other;
        });
        float y = pane.bottom() + 8;
        if (chosen == null) {
            ui.textFit(Ui.t("palette.choose"), TextStyle.CAPTION, area.x() + 2, y + 16, area.w() - 4, Theme.TEXT_SECONDARY);
        } else {
            String label = Ui.t("palette.to_gradient");
            float width = ui.buttonWidth(label);
            if (ui.button("palette/to_gradient", new Rect(area.right() - width, y, width, 32), label, Ui.ButtonStyle.NEUTRAL)) {
                studio.setPick(1, new Pick(chosen.block(), studio.pick(1).color(), true));
                studio.mode = PaletteStudio.Mode.GRADIENT;
            }
            ui.textFit(Ui.t("palette.together", name(studio, 0), chosen.name()), TextStyle.LABEL, area.x() + 2, y + 16, area.w() - width - 14, Theme.TEXT);
        }
        y += 42;

        Rect list = new Rect(area.x(), y, area.w(), area.bottom() - y);
        List<List<PaletteBlock>> groups = List.of(similar.same(), similar.lighter(), similar.darker(), similar.contrast());
        String[] titles = {"similar", "lighter", "darker", "contrast"};
        int across = Math.max(1, (int) ((list.w() - 12 + GAP) / (150 + GAP)));
        float width = (list.w() - 12 - (across - 1) * GAP) / across, content = 0;
        for (List<PaletteBlock> group : groups) if (!group.isEmpty()) content += 28 + (group.size() + across - 1) / across * (TILE + GAP) + 8;
        float scrolled = ui.listArea("palette/list", list, content);
        ui.clipList(list, scrolled);
        Matcher matcher = studio.matcher();
        Matcher.Target target = studio.target(0);
        for (int i = 0; i < groups.size(); i++) {
            List<PaletteBlock> group = groups.get(i);
            if (group.isEmpty()) continue;
            ui.text(Ui.t("palette." + titles[i]), TextStyle.HEADLINE, list.x() + 2, y + 12, Theme.TEXT);
            y += 28;
            for (int j = 0; j < group.size(); j++) {
                Rect tile = new Rect(list.x() + j % across * (width + GAP), y + j / across * (TILE + GAP), width, TILE);
                // How similar they are only says something about the first group.
                if (ui.visible(tile)) blockTile(ui, tile, group.get(j), floor, i == 0 ? matcher.percent(group.get(j), target) + " %" : null);
            }
            y += (group.size() + across - 1) / across * (TILE + GAP) + 8;
        }
        ui.unclipList(scrolled);
    }

    private void blockTile(Ui ui, Rect tile, PaletteBlock block, boolean floor, String detail) {
        String id = "palette/tile/" + Registries.BLOCK.getId(block.block());
        boolean selected = block == chosen;
        ui.rounded(tile, 10, selected ? 0x33FFFFFF : ui.hovered(tile) ? Theme.CARD_HOVER : Theme.CARD);
        ui.face(block.face(floor).picture(), new Rect(tile.x() + 6, tile.y() + 6, 32, 32), 6);
        float x = tile.x() + 46, width = tile.right() - x - 6;
        ui.textFit(block.name(), TextStyle.LABEL, x, tile.centerY() - (detail == null ? 0 : 8), width, Theme.TEXT);
        if (detail != null) ui.textFit(detail, TextStyle.CAPTION, x, tile.centerY() + 9, width, Theme.TEXT_SECONDARY);
        if (ui.clickable(id, tile, 10)) chosen = selected ? null : block;
    }

    // ---- Gradient --------------------------------------------------------------------------------------------

    private void renderGradient(Ui ui, Rect area, PaletteStudio studio) {
        List<PaletteBlock> blocks = studio.gradient();
        boolean floor = studio.filter().floor(), usable = blocks.size() > 1;
        float bottom = area.bottom() - 36;
        String[] blends = EditorPage.labels("palette.blend.", PaletteStudio.Blend.values());
        float third = (area.w() - 2 * GAP) / 3;
        studio.blend = PaletteStudio.Blend.values()[ui.segmented("palette/blend", new Rect(area.x(), bottom, third, 36), blends, studio.blend.ordinal())];
        if (ui.actionButton("palette/copy", new Rect(area.x() + third + GAP, bottom, third, 36), Icon.LIST, Ui.t("palette.copy"), usable)) copy(blocks);
        if (ui.actionButton("palette/save", new Rect(area.x() + 2 * (third + GAP), bottom, third, 36), Icon.SAVE, Ui.t("palette.save"), usable)) askForName(studio);

        bottom -= 54;
        studio.setSteps(slider(ui, "steps", "steps", new Rect(area.x(), bottom, third, 42), studio.steps(), PaletteStudio.MIN_STEPS, PaletteStudio.MAX_STEPS));
        studio.setHeight(slider(ui, "height", floor ? "length" : "height", new Rect(area.x() + third + GAP, bottom, third, 42), studio.height(), studio.steps(), PaletteStudio.MAX_SIZE));
        studio.setWidth(slider(ui, "width", "width", new Rect(area.x() + 2 * (third + GAP), bottom, third, 42), studio.width(), 1, PaletteStudio.MAX_SIZE));

        float size = usable ? Math.min(52, (area.w() - (blocks.size() - 1) * 6) / blocks.size()) : 40;
        bottom -= 26;
        String hint = !usable ? "" : blocks.size() < studio.steps() ? Ui.t("palette.fewer", blocks.size()) : Ui.t("palette.hint");
        ui.textCentered(hint, TextStyle.CAPTION, area.centerX(), bottom + 8, area.w(), Theme.TEXT_SECONDARY);
        bottom -= size + 6;
        float left = area.centerX() - (blocks.size() * (size + 6) - 6) / 2;
        for (int i = 0; usable && i < blocks.size(); i++) {
            Rect tile = new Rect(left + i * (size + 6), bottom, size, size);
            PaletteBlock block = blocks.get(i);
            boolean end = i == 0 || i == blocks.size() - 1;
            ui.face(block.face(floor).picture(), tile, 8);
            if (ui.hovered(tile)) ui.outline(tile.inset(-2), 10, 2, 0xB0FFFFFF);
            ui.tooltip("palette/step" + i, tile, end ? block.name() : Ui.t("palette.exchange", block.name()));
            if (!ui.clickable("palette/step" + i, tile, 8)) continue;
            if (end) slot = i == 0 ? 0 : 1;
            else studio.exchange(i);
        }

        Rect pane = new Rect(area.x(), area.y(), area.w(), bottom - 12 - area.y());
        if (!usable) {
            OrderPreview.message(ui, pane, Icon.SWATCHES, Ui.t("palette.same"), "");
            return;
        }
        int rows = studio.height(), columns = studio.width();
        int cell = Math.max(1, (int) Math.min((pane.h() - 16) * ui.scale() / rows, (pane.w() - 16) * ui.scale() / columns));
        List<PaletteBlock> shown = studio.gradient();
        drawBlocks(ui, pane, new Drawn(List.of(List.copyOf(shown), floor, studio.blend), columns, rows, cell),
                (x, y) -> shown.get(studio.stepAt(x, rows - 1 - y, shown.size())).face(floor).picture());
    }

    private static int slider(Ui ui, String id, String label, Rect r, int value, int min, int max) {
        ui.text(Ui.t("palette." + label), TextStyle.BODY, r.x() + 2, r.y() + 8, Theme.TEXT);
        ui.textRight(String.valueOf(value), TextStyle.LABEL, r.right() - 2, r.y() + 8, Theme.TEXT);
        return ui.slider("palette/" + id, new Rect(r.x(), r.y() + 20, r.w(), 22), value, min, max);
    }

    private void copy(List<PaletteBlock> blocks) {
        host.copyText(blocks.stream().map(PaletteBlock::name).collect(Collectors.joining("\n")));
        overlay.notice(Ui.t("palette.copied"), true);
    }

    private void askForName(PaletteStudio studio) {
        SchematicLibrary library = host.library();
        TextField name = new TextField(100);
        String title = Ui.t("palette.name"), free = title;
        for (int i = 2; library.checkNewName(free, "") == SchematicLibrary.Problem.EXISTS; i++) free = title + " " + i;
        name.set(free);
        String text = Ui.t("palette.name_text", studio.width(), studio.height());
        overlay.show(new Overlay.Dialog(Ui.t("palette.name_title"), text, Ui.t("palette.name_confirm"), false, name, entered -> {
            SchematicLibrary.Problem problem = library.checkNewName(entered, "");
            if (problem != null) return LibraryPage.describe(problem);
            library.save(studio.create(host.playerName()), entered.strip(), "", null, this::finished);
            return null;
        }));
    }

    private void finished(SchematicInfo info, SchematicLibrary.Problem problem) {
        if (info == null) {
            overlay.notice(problem == SchematicLibrary.Problem.FAILED ? Ui.t("editor.save_failed") : LibraryPage.describe(problem), false);
            return;
        }
        host.library().markUsed(info);
        host.saveConfig();
        overlay.notice(Ui.t("palette.saved", info.title()), true);
        saved.accept(info);
    }

    // ---- Choosing blocks and colours -------------------------------------------------------------------------

    private void renderPanel(Ui ui, Rect panel, PaletteStudio studio) {
        float x = panel.x(), y = panel.y(), width = panel.w();
        if (studio.mode == PaletteStudio.Mode.SIMILAR) {
            renderSlot(ui, new Rect(x, y, width, SLOT), studio, 0, "start", false);
            y += SLOT + GAP;
        } else {
            // The end is above the beginning, like in the picture.
            boolean floor = studio.filter().floor();
            renderSlot(ui, new Rect(x, y, width - 38, SLOT), studio, 1, floor ? "north" : "to", slot == 1);
            renderSlot(ui, new Rect(x, y + SLOT + 6, width - 38, SLOT), studio, 0, floor ? "south" : "from", slot == 0);
            Rect swap = new Rect(x + width - 32, y + SLOT + 3 - 16, 32, 32);
            if (ui.quietButton("palette/swap", swap, Icon.SORT, Ui.t("palette.swap"), Theme.TEXT_SECONDARY, true)) studio.swap();
            y += 2 * SLOT + 6 + GAP;
        }
        Pick pick = studio.pick(slot);
        String[] kinds = {Ui.t("palette.by_block"), Ui.t("palette.by_color")};
        boolean byBlock = ui.segmented("palette/kind", new Rect(x, y, width, 30), kinds, pick.byBlock() ? 0 : 1) == 0;
        if (byBlock != pick.byBlock()) studio.setPick(slot, new Pick(pick.block(), pick.color(), byBlock));
        y += 30 + GAP;

        float options = panel.bottom() - 150;
        Rect chooser = new Rect(x, y, width, options - 10 - y);
        if (byBlock) renderBlocks(ui, chooser, studio);
        else renderColors(ui, chooser, studio);

        Filter filter = studio.filter();
        String[] surfaces = {Ui.t("palette.surface.wall"), Ui.t("palette.surface.floor")};
        boolean onFloor = ui.segmented("palette/surface", new Rect(x, options, width, 30), surfaces, filter.floor() ? 1 : 0) == 1;
        ui.text(Ui.t("palette.also"), TextStyle.CAPTION, x + 2, options + 46, Theme.TEXT_SECONDARY);
        boolean changes = option(ui, "changes", "palette.changes_hint", x, options + 58, width, filter.changes());
        boolean seeThrough = option(ui, "see_through", null, x, options + 89, width, filter.seeThrough());
        boolean special = option(ui, "special", "palette.special_hint", x, options + 120, width, filter.special());
        studio.setFilter(new Filter(onFloor, changes, seeThrough, special));
    }

    private static boolean option(Ui ui, String id, String hint, float x, float y, float width, boolean value) {
        ui.textFit(Ui.t("palette." + id), TextStyle.BODY, x + 2, y + 15, width - Ui.TOGGLE_WIDTH - 10, Theme.TEXT);
        if (hint != null) ui.tooltip("palette/" + id + "/hint", new Rect(x, y, width - Ui.TOGGLE_WIDTH - 10, 30), Ui.t(hint));
        return ui.toggle("palette/" + id, x + width - Ui.TOGGLE_WIDTH, y + 2, value) != value;
    }

    private void renderSlot(Ui ui, Rect r, PaletteStudio studio, int index, String label, boolean selected) {
        String id = "palette/slot" + index;
        ui.rounded(r, 12, selected ? 0x2CFFFFFF : ui.hovered(r) ? Theme.CARD_HOVER : Theme.CARD);
        Rect sample = new Rect(r.x() + 8, r.y() + 8, 30, 30);
        PaletteBlock block = studio.block(index);
        if (block == null) ui.rounded(sample, 6, studio.pick(index).color());
        else ui.face(block.face(studio.filter().floor()).picture(), sample, 6);
        ui.textFit(Ui.t("palette." + label), TextStyle.CAPTION, r.x() + 48, r.y() + 15, r.w() - 92, Theme.TEXT_SECONDARY);
        ui.textFit(name(studio, index), TextStyle.LABEL, r.x() + 48, r.y() + 31, r.w() - 92, Theme.TEXT);
        Rect hand = new Rect(r.right() - 38, r.centerY() - 16, 32, 32);
        if (ui.quietButton(id + "/hand", hand, Icon.HAND, Ui.t("palette.hand"), Theme.TEXT_SECONDARY, true)) takeFromHand(studio, index);
        else if (!ui.hovered(hand) && ui.clickable(id, r, 12)) slot = index;
    }

    private void takeFromHand(PaletteStudio studio, int index) {
        Block held = host.heldBlock();
        if (held == null || studio.catalog().get(held) == null) {
            overlay.notice(Ui.t(held == null ? "palette.hand_empty" : "palette.hand_not_full"), false);
            return;
        }
        slot = index;
        choose(studio, held);
    }

    private void choose(PaletteStudio studio, Block block) {
        studio.setPick(slot, new Pick(block, studio.pick(slot).color(), true));
        if (chosen != null && chosen.block() == block) chosen = null;
    }

    private void renderBlocks(Ui ui, Rect area, PaletteStudio studio) {
        ui.textField("palette/search", new Rect(area.x(), area.y(), area.w(), 32), search, Icon.SEARCH, Ui.t("editor.search"));
        List<PaletteBlock> all = studio.catalog().blocks();
        String query = search.text().strip().toLowerCase(Locale.ROOT);
        if (!query.equals(searched) || searchedBlocks != all.size()) {
            searched = query;
            searchedBlocks = all.size();
            found = all.stream().map(PaletteBlock::block)
                    .filter(block -> block.getName().getString().toLowerCase(Locale.ROOT).contains(query) || Registries.BLOCK.getId(block).getPath().contains(query))
                    .map(block -> new Workspace.Material(block, block.getDefaultState(), -1)).toList();
        }
        Rect list = new Rect(area.x(), area.y() + 40, area.w(), area.h() - 40);
        Workspace.Material clicked = WorkspacePage.blockList(ui, "palette/blocks", list, host.workspace(), found, studio.pick(slot).block().getDefaultState());
        if (clicked != null) choose(studio, clicked.block());
    }

    private void renderColors(Ui ui, Rect area, PaletteStudio studio) {
        Pick pick = studio.pick(slot);
        if (hues == null || shownColor != pick.color()) show(pick.color());
        Rect field = new Rect(area.x(), area.y(), area.w(), area.h() - 72);
        if (shadesHue != hue) {
            shadesHue = hue;
            int[] pixels = new int[PICKER * PICKER];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = rgb(hue, (i % PICKER) / (PICKER - 1F), 1 - (i / PICKER) / (PICKER - 1F));
            }
            shades = new PixelImage(PICKER, PICKER, pixels);
        }
        ui.liveImage("palette/shades", shades, field);
        Ui.Grab grab = ui.grab("palette/shades", field);
        if (grab != null) {
            saturation = Math.clamp(grab.x(), 0, 1);
            brightness = 1 - Math.clamp(grab.y(), 0, 1);
        }
        marker(ui, field.x() + saturation * field.w(), field.y() + (1 - brightness) * field.h(), rgb(hue, saturation, brightness));

        Rect bar = new Rect(area.x(), field.bottom() + 10, area.w(), 18);
        ui.image(hues, bar);
        Ui.Grab hueGrab = ui.grab("palette/hue", bar);
        // The last hue would be the same red as the first one.
        if (hueGrab != null) hue = Math.clamp(hueGrab.x(), 0, 0.9999F);
        marker(ui, bar.x() + hue * bar.w(), bar.centerY(), rgb(hue, 1, 1));
        if (grab != null || hueGrab != null) {
            shownColor = rgb(hue, saturation, brightness);
            hex.set(text(shownColor));
            studio.setPick(slot, new Pick(pick.block(), shownColor, false));
        }

        ui.textField("palette/hex", new Rect(area.x(), area.bottom() - 32, area.w(), 32), hex, null, "#4C6FA5");
        Integer typed = color(hex.text());
        if (typed != null && typed != shownColor) {
            String entered = hex.text();
            show(typed);
            // Without this, the cursor would jump while somebody is typing.
            if (!entered.equals(hex.text()) && !entered.startsWith("#")) hex.set(entered);
            studio.setPick(slot, new Pick(pick.block(), typed, false));
        }
    }

    private void show(int color) {
        shownColor = color;
        int red = color >> 16 & 0xFF, green = color >> 8 & 0xFF, blue = color & 0xFF;
        int most = Math.max(red, Math.max(green, blue)), range = most - Math.min(red, Math.min(green, blue));
        // Grey has no hue of its own, so the picker stays where it is.
        if (range > 0) {
            float part = most == red ? (float) (green - blue) / range : most == green ? 2 + (float) (blue - red) / range : 4 + (float) (red - green) / range;
            hue = (part + 6) % 6 / 6;
        }
        saturation = most == 0 ? 0 : (float) range / most;
        brightness = most / 255F;
        if (!Integer.valueOf(color).equals(color(hex.text()))) hex.set(text(color));
        if (hues != null) return;
        int[] pixels = new int[256 * 18];
        for (int i = 0; i < pixels.length; i++) pixels[i] = rgb(i % 256 / 256F, 1, 1);
        hues = new PixelImage(256, 18, pixels);
    }

    private static void marker(Ui ui, float x, float y, int color) {
        ui.rounded(new Rect(x - 8, y - 8, 16, 16), 8, Theme.WHITE);
        ui.rounded(new Rect(x - 6, y - 6, 12, 12), 6, color);
    }

    private static int rgb(float hue, float saturation, float brightness) { return 0xFF000000 | MathHelper.hsvToRgb(hue, saturation, brightness); }

    private static String text(int color) { return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF); }

    /** Null as long as the text is no complete colour. */
    private static Integer color(String text) {
        String digits = text.strip().startsWith("#") ? text.strip().substring(1) : text.strip();
        return digits.matches("[0-9a-fA-F]{6}") ? 0xFF000000 | Integer.parseInt(digits, 16) : null;
    }

    // ---- Pictures --------------------------------------------------------------------------------------------

    private static String name(PaletteStudio studio, int index) {
        PaletteBlock block = studio.block(index);
        return block == null ? text(studio.pick(index).color()) : block.name();
    }

    private static PixelImage look(PaletteStudio studio, int index) {
        PaletteBlock block = studio.block(index);
        return block == null ? new PixelImage(1, 1, new int[]{studio.pick(index).color()}) : block.face(studio.filter().floor()).picture();
    }

    /** Draws a wall of blocks in the middle of the pane. Every pixel of a texture stays sharp. */
    private void drawBlocks(Ui ui, Rect pane, Drawn wanted, Cells cells) {
        ui.gradient(pane, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        int width = wanted.columns() * wanted.cell(), height = wanted.rows() * wanted.cell(), cell = wanted.cell();
        if (!wanted.equals(drawn)) {
            int[] pixels = new int[width * height];
            for (int row = 0; row < wanted.rows(); row++) {
                for (int column = 0; column < wanted.columns(); column++) {
                    PixelImage block = cells.at(column, row);
                    for (int y = 0; y < cell; y++) {
                        int start = (row * cell + y) * width + column * cell, line = y * block.height() / cell;
                        for (int x = 0; x < cell; x++) pixels[start + x] = solid(block.pixel(x * block.width() / cell, line));
                    }
                }
            }
            picture = new PixelImage(width, height, pixels);
            drawn = wanted;
        }
        float w = width / ui.scale(), h = height / ui.scale();
        ui.liveImage("palette/wall", picture, new Rect(pane.centerX() - w / 2, pane.centerY() - h / 2, w, h));
    }

    private static int solid(int color) {
        int alpha = color >>> 24;
        return alpha == 255 ? color : 0xFF000000 | Theme.mix(BEHIND, 0xFF000000 | color, alpha / 255F);
    }
}
