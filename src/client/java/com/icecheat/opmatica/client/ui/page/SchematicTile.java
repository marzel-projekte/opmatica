package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Optional;

/** Shows a schematic like an album: a square cover with its name below. */
public final class SchematicTile {
    static final float GAP = 18;
    private static final float MIN_WIDTH = 150;
    private static final float TEXT_HEIGHT = 46;

    static int columns(float width) { return Math.max(2, (int) ((width + GAP) / (MIN_WIDTH + GAP))); }
    static float width(float width, int columns) { return (width - (columns - 1) * GAP) / columns; }
    static float height(float tileWidth) { return tileWidth + TEXT_HEIGHT; }

    /** Returns true when the tile was clicked. */
    static boolean render(Ui ui, String id, Rect tile, SchematicLibrary library, SchematicInfo info) {
        return render(ui, id, tile, library, info, summary(info));
    }

    static boolean render(Ui ui, String id, Rect tile, SchematicLibrary library, SchematicInfo info, String caption) {
        Rect cover = new Rect(tile.x(), tile.y(), tile.w(), tile.w());
        cover(ui, cover, library, info);
        float hover = ui.animate(id + "/hover", ui.hovered(tile) ? 1 : 0, 16);
        if (hover > 0) ui.rounded(cover, cover.w() / 16, Theme.withAlpha(0x1FFFFFFF, hover));
        ui.textFit(info.title(), TextStyle.LABEL, tile.x() + 1, cover.bottom() + 15, tile.w() - 2, Theme.TEXT);
        ui.textFit(caption, TextStyle.CAPTION, tile.x() + 1, cover.bottom() + 32, tile.w() - 2,
                info.damaged() ? Theme.WARNING : Theme.TEXT_SECONDARY);
        return ui.clickable(id, tile, cover.w() / 16);
    }

    /** A folder with small pictures of what is in it. Returns true when it was clicked. */
    static boolean renderFolder(Ui ui, String id, Rect tile, SchematicLibrary library, String folder) {
        Rect cover = new Rect(tile.x(), tile.y(), tile.w(), tile.w());
        ui.rounded(cover, cover.w() / 16, Theme.CARD);
        ui.outline(cover, cover.w() / 16, 0.7F, Theme.EDGE);
        List<SchematicInfo> content = library.entriesBelow(folder);
        if (content.isEmpty()) {
            ui.icon(Icon.FOLDER, cover.centerX(), cover.centerY(), cover.w() * 0.36F, 0xFF75757C);
        } else {
            float padding = cover.w() * 0.07F, gap = cover.w() * 0.05F, size = (cover.w() - 2 * padding - gap) / 2;
            for (int i = 0; i < Math.min(4, content.size()); i++) {
                cover(ui, new Rect(cover.x() + padding + i % 2 * (size + gap), cover.y() + padding + i / 2 * (size + gap), size, size),
                        library, content.get(i));
            }
        }
        float hover = ui.animate(id + "/hover", ui.hovered(tile) ? 1 : 0, 16);
        if (hover > 0) ui.rounded(cover, cover.w() / 16, Theme.withAlpha(0x1FFFFFFF, hover));
        ui.icon(Icon.FOLDER, tile.x() + 8, cover.bottom() + 15, 14, Theme.TEXT_SECONDARY);
        ui.textFit(SchematicLibrary.name(folder), TextStyle.LABEL, tile.x() + 21, cover.bottom() + 15, tile.w() - 22, Theme.TEXT);
        ui.textFit(count(content.size()), TextStyle.CAPTION, tile.x() + 1, cover.bottom() + 32, tile.w() - 2, Theme.TEXT_SECONDARY);
        return ui.clickable(id, tile, cover.w() / 16);
    }

    static String count(int schematics) {
        return schematics == 0 ? Ui.t("library.folder_none") : schematics == 1 ? Ui.t("library.folder_one") : Ui.t("library.folder_many", schematics);
    }

    /**
     * The button in the corner of a tile that appears under the mouse. Draw it after the tile.
     *
     * @return where the menu should open, or null when the player does not want it
     */
    static Rect menuButton(Ui ui, String id, Rect tile) { return menuButton(ui, id, tile, Ui.t("library.actions")); }

    static Rect menuButton(Ui ui, String id, Rect tile, String tooltip) {
        Rect button = new Rect(tile.right() - 38, tile.y() + 8, 30, 30);
        float shown = ui.animate(id + "/hover", ui.hovered(tile) ? 1 : 0, 16);
        if (shown > 0) {
            ui.rounded(button, 9, Theme.withAlpha(ui.hovered(button) ? ui.accent().base() : 0xE62C2C2F, shown));
            ui.icon(Icon.MORE, button.centerX(), button.centerY(), 16, Theme.withAlpha(Theme.WHITE, shown));
        }
        ui.tooltip(id + "/menu", button, tooltip);
        return ui.clickable(id + "/menu", button, 9) || ui.secondaryClicked(tile) ? ui.inWindow(button) : null;
    }

    static void cover(Ui ui, Rect cover, SchematicLibrary library, SchematicInfo info) {
        ui.gradient(cover, cover.w() / 16, Theme.COVER_TOP, Theme.COVER_BOTTOM);
        Optional<PixelImage> preview = library.preview(info);
        if (preview == null) return;
        if (preview.isPresent()) {
            ui.image(preview.get(), cover);
        } else {
            ui.icon(info.damaged() ? Icon.ALERT : Icon.BOX, cover.centerX(), cover.centerY(), cover.w() * 0.36F, 0xFF75757C);
        }
    }

    static String summary(SchematicInfo info) {
        if (info.damaged()) return Ui.t("library.damaged");
        if (info.isMapart() && info.mapColumns() * info.mapRows() > 1) return maps(info);
        return size(info);
    }

    /** The day and the time in words. */
    public static String when(long time) {
        ZonedDateTime then = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault());
        LocalDate day = then.toLocalDate(), today = LocalDate.now();
        String clock = DateTimeFormatter.ofPattern("HH:mm").format(then);
        if (day.equals(today)) return Ui.t("history.today", clock);
        if (day.equals(today.minusDays(1))) return Ui.t("history.yesterday", clock);
        return Ui.t("history.day", DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day), clock);
    }

    static String size(SchematicInfo info) { return info.width() + " × " + info.height() + " × " + info.length(); }
    static String maps(SchematicInfo info) {
        return info.mapColumns() * info.mapRows() == 1 ? Ui.t("library.maps_one")
                : Ui.t("library.maps", info.mapColumns(), info.mapRows());
    }
    public static String number(long value) { return plainSpaces(NumberFormat.getIntegerInstance().format(value)); }

    /** Java formats numbers and times with narrow spaces that the bundled font does not contain. */
    static String plainSpaces(String text) { return text.replace('\u202F', ' '); }

    private SchematicTile() {}
}
