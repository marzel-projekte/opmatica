package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.market.MapLayout;
import com.icecheat.opmatica.client.market.MarketOffer;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Puts maps from the inventory together to a bundle. They can lie anywhere and stick to each other at the edges. */
final class MapPicker {
    private static final float TILE = 74;
    private static final float GAP = 10;
    private static final float CANVAS_HEIGHT = 290;
    private static final float LARGEST_MAP = 88;
    private static final int UNIT = MapLayout.UNIT;
    /** How close a map has to be to a free place next to another one to jump there. */
    private static final float SNAP = UNIT * 0.5F;

    /** A map and its place in sixteenths of a map. */
    private record Placed(ItemStack map, int x, int y) {
        Placed at(int newX, int newY) { return new Placed(map, newX, newY); }
        boolean overlaps(int otherX, int otherY) { return Math.abs(x - otherX) < UNIT && Math.abs(y - otherY) < UNIT; }
    }

    /** From places to points on the screen. */
    private record View(float left, float top, float scale) {
        Rect map(float x, float y) { return new Rect(left + x * scale, top + y * scale, UNIT * scale, UNIT * scale); }
    }

    private final HubHost host;
    private final String id;
    private final List<Placed> placed = new ArrayList<>();
    private int selected = -1;
    /** Index of the map that hangs on the mouse, and where it was picked up. */
    private int held = -1;
    private float heldX, heldY;

    MapPicker(HubHost host, String id) {
        this.host = host;
        this.id = id;
    }

    /** From top to bottom and from left to right. */
    List<ItemStack> chosen() { return placed.stream().map(Placed::map).toList(); }

    MapLayout layout() {
        return new MapLayout(placed.stream().mapToInt(Placed::x).toArray(), placed.stream().mapToInt(Placed::y).toArray());
    }

    void clear() {
        placed.clear();
        selected = -1;
    }

    /** Returns the used height. */
    float render(Ui ui, String title, float x, float top, float width) {
        float y = top + 8;
        ui.textFit(title, TextStyle.HEADLINE, x, y, width - 60, Theme.TEXT);
        ui.textRight(placed.size() + " / " + MarketOffer.MAX_MAPS, TextStyle.LABEL, x + width, y, Theme.TEXT_SECONDARY);
        y += 18;
        Rect canvas = new Rect(x, y, width, Math.min(CANVAS_HEIGHT, Math.max(200, width * 0.8F)));
        View view = view(ui, canvas);
        renderCanvas(ui, canvas, view);
        y = canvas.bottom() + 10;

        float part = (width - 40 - 2 * GAP) / 2;
        boolean several = placed.size() > 1;
        if (ui.actionButton(id + "/row", new Rect(x, y, part, 30), null, Ui.t("market.picker.row"), several)) arrange(MapLayout.rows(placed.size(), placed.size()));
        if (ui.actionButton(id + "/square", new Rect(x + part + GAP, y, part, 30), null, Ui.t("market.picker.square"), several)) {
            arrange(MapLayout.square(placed.size()));
        }
        if (ui.iconButton(id + "/remove", new Rect(x + width - 40, y, 40, 30), Icon.TRASH, selected >= 0)) remove(selected);
        y += 46;
        y += ui.paragraph(Ui.t("market.picker.arrange"), TextStyle.CAPTION, x, y - 4, width, Theme.TEXT_SECONDARY) + 8;

        ui.textFit(Ui.t("market.picker.inventory"), TextStyle.HEADLINE, x, y + 6, width, Theme.TEXT);
        y += 24;
        List<ItemStack> maps = host.market().game().maps();
        if (maps.isEmpty()) {
            return y + ui.paragraph(Ui.t("market.picker.empty"), TextStyle.BODY, x, y + 6, width, Theme.TEXT_SECONDARY) - top;
        }
        int columns = Math.max(2, (int) ((width + GAP) / (TILE + GAP)));
        float tile = (width - (columns - 1) * GAP) / columns, row = tile + 26;
        Dragged dragged = null;
        for (int i = 0; i < maps.size(); i++) {
            Dragged moving = renderChoice(ui, new Rect(x + i % columns * (tile + GAP), y + i / columns * row, tile, tile), i, maps.get(i));
            if (moving != null) dragged = moving;
        }
        if (dragged != null) dragIn(ui, canvas, view, dragged);
        return y + (maps.size() + columns - 1) / columns * row - top;
    }

    // ---- Arranging -------------------------------------------------------------------------------------------

    /** Shows all maps with some room around them. Stands still while one of them is moved. */
    private View view(Ui ui, Rect canvas) {
        MapLayout layout = layout();
        float scale = Math.min(LARGEST_MAP / UNIT, Math.min((canvas.w() - 20) / (layout.width + UNIT), (canvas.h() - 20) / (layout.height + UNIT)));
        int left = placed.stream().mapToInt(Placed::x).min().orElse(0), top = placed.stream().mapToInt(Placed::y).min().orElse(0);
        float speed = held >= 0 ? 0 : 14;
        scale = ui.wholePixels(ui.animate(id + "/scale", scale * 100, speed) / 100 * UNIT) / UNIT;
        float centerX = ui.animate(id + "/x", left + layout.width / 2F, speed), centerY = ui.animate(id + "/y", top + layout.height / 2F, speed);
        return new View(ui.wholePixels(canvas.centerX() - centerX * scale), ui.wholePixels(canvas.centerY() - centerY * scale), scale);
    }

    private void renderCanvas(Ui ui, Rect canvas, View view) {
        ui.gradient(canvas, 14, Theme.PANE_TOP, Theme.COVER_BOTTOM);
        if (placed.isEmpty()) {
            ui.icon(Icon.MAP, canvas.centerX(), canvas.centerY() - 14, 60, 0xFF75757C);
            ui.textCentered(Ui.t("market.picker.start"), TextStyle.BODY, canvas.centerX(), canvas.centerY() + 38, canvas.w() - 30, Theme.TEXT_SECONDARY);
        }
        Ui.Grab grab = ui.grab(id + "/canvas", canvas);
        if (grab == null) {
            held = -1;
        } else if (held < 0 && !grab.moved()) {
            held = mapAt(canvas, view, grab.fromX(), grab.fromY());
            if (held >= 0) {
                Rect place = view.map(placed.get(held).x(), placed.get(held).y());
                heldX = canvas.x() + grab.fromX() * canvas.w() - place.x();
                heldY = canvas.y() + grab.fromY() * canvas.h() - place.y();
            }
        }
        boolean dragging = held >= 0 && grab.moved();
        for (int i = 0; i < placed.size(); i++) {
            if (!dragging || i != held) MapBundle.map(ui, host, view.map(placed.get(i).x(), placed.get(i).y()), placed.get(i).map());
        }
        if (!dragging && selected >= 0) {
            ui.outline(view.map(placed.get(selected).x(), placed.get(selected).y()), 2, 2.5F, ui.accent().light());
        }
        if (dragging) {
            float mouseX = canvas.x() + grab.x() * canvas.w(), mouseY = canvas.y() + grab.y() * canvas.h();
            // Below the canvas is the inventory.
            if (mouseY > canvas.bottom() + 20) {
                MapBundle.map(ui, host, new Rect(mouseX - heldX, mouseY - heldY, UNIT * view.scale(), UNIT * view.scale()), placed.get(held).map());
                if (grab.dropped()) remove(held);
            } else {
                int[] target = drag(ui, canvas, view, placed.get(held).map(), mouseX - heldX, mouseY - heldY, held);
                if (grab.dropped()) place(held, target);
            }
        } else if (grab != null && grab.dropped()) {
            selected = held;
        }
    }

    private int mapAt(Rect canvas, View view, float x, float y) {
        for (int i = placed.size() - 1; i >= 0; i--) {
            if (view.map(placed.get(i).x(), placed.get(i).y()).contains(canvas.x() + x * canvas.w(), canvas.y() + y * canvas.h())) return i;
        }
        return -1;
    }

    /** Draws a map at the mouse and the place where it would land. Returns this place. */
    private int[] drag(Ui ui, Rect canvas, View view, ItemStack map, float left, float top, int ignored) {
        float size = UNIT * view.scale();
        float insideX = Math.clamp(left, canvas.x(), canvas.right() - size), insideY = Math.clamp(top, canvas.y(), canvas.bottom() - size);
        int[] target = landing((insideX - view.left()) / view.scale(), (insideY - view.top()) / view.scale(), ignored);
        ui.outline(view.map(target[0], target[1]), 2, 2.5F, ui.accent().light());
        Rect moving = new Rect(left, top, size, size);
        ui.shadow(moving, 4, 14, 0x90000000);
        MapBundle.map(ui, host, moving, map);
        return target;
    }

    /** The place next to another map when one is close, or else exactly here. Maps never lie on top of each other. */
    private int[] landing(float x, float y, int ignored) {
        int[] here = {Math.round(x), Math.round(y)}, best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < placed.size(); i++) {
            if (i == ignored) continue;
            Placed other = placed.get(i);
            int[][] sides = {{other.x() - UNIT, other.y()}, {other.x() + UNIT, other.y()}, {other.x(), other.y() - UNIT}, {other.x(), other.y() + UNIT}};
            for (int[] side : sides) {
                double distance = Math.hypot(side[0] - x, side[1] - y);
                if (distance < bestDistance && isFree(side, ignored)) {
                    best = side;
                    bestDistance = distance;
                }
            }
        }
        return best == null || bestDistance > SNAP && isFree(here, ignored) ? here : best;
    }

    private boolean isFree(int[] place, int ignored) {
        int left = place[0], right = place[0], top = place[1], bottom = place[1];
        for (int i = 0; i < placed.size(); i++) {
            if (i == ignored) continue;
            Placed other = placed.get(i);
            if (other.overlaps(place[0], place[1])) return false;
            left = Math.min(left, other.x());
            right = Math.max(right, other.x());
            top = Math.min(top, other.y());
            bottom = Math.max(bottom, other.y());
        }
        return right - left + UNIT <= MapLayout.MAX_SIZE && bottom - top + UNIT <= MapLayout.MAX_SIZE;
    }

    private void place(int index, int[] target) {
        Placed moved = placed.get(index).at(target[0], target[1]);
        placed.set(index, moved);
        sort(moved);
    }

    private void sort(Placed marked) {
        placed.sort(Comparator.comparingInt(Placed::y).thenComparingInt(Placed::x));
        selected = placed.indexOf(marked);
    }

    private void arrange(MapLayout layout) {
        for (int i = 0; i < placed.size(); i++) placed.set(i, placed.get(i).at(layout.x(i), layout.y(i)));
    }

    // ---- Inventory -------------------------------------------------------------------------------------------

    /** A map on its way from the inventory to the canvas. */
    private record Dragged(ItemStack map, float mouseX, float mouseY, boolean dropped) {}

    private void dragIn(Ui ui, Rect canvas, View view, Dragged dragged) {
        float half = UNIT * view.scale() / 2;
        if (!canvas.contains(dragged.mouseX(), dragged.mouseY())) {
            Rect moving = new Rect(dragged.mouseX() - half, dragged.mouseY() - half, 2 * half, 2 * half);
            if (!dragged.dropped()) MapBundle.map(ui, host, moving, dragged.map());
            return;
        }
        int[] target = drag(ui, canvas, view, dragged.map(), dragged.mouseX() - half, dragged.mouseY() - half, -1);
        if (dragged.dropped()) add(dragged.map(), target);
    }

    private Dragged renderChoice(Ui ui, Rect tile, int index, ItemStack map) {
        int position = position(map);
        boolean full = position < 0 && placed.size() >= MarketOffer.MAX_MAPS;
        ui.gradient(tile, 5, Theme.COVER_TOP, Theme.COVER_BOTTOM);
        MapBundle.map(ui, host, tile, map);
        if (full) ui.rounded(tile, 0, 0x99000000);
        if (position >= 0) {
            ui.outline(tile, 3, 2.5F, ui.accent().light());
            Rect number = new Rect(tile.x() + 5, tile.y() + 5, 20, 20);
            ui.rounded(number, 10, ui.accent().base());
            ui.textCentered(String.valueOf(position + 1), TextStyle.LABEL, number.centerX(), number.centerY(), 18, Theme.WHITE);
        }
        ui.textFit(map.getName().getString(), TextStyle.CAPTION, tile.x() + 1, tile.bottom() + 11, tile.w() - 2, Theme.TEXT_SECONDARY);
        if (full) return null;
        String name = id + "/map/" + index;
        boolean clicked = ui.clickable(name, tile, 4);
        Ui.Grab grab = ui.grab(name, tile);
        if (grab != null && grab.moved()) {
            return position >= 0 ? null : new Dragged(map, tile.x() + grab.x() * tile.w(), tile.y() + grab.y() * tile.h(), grab.dropped());
        }
        if (clicked && position >= 0) remove(position);
        else if (clicked) append(map);
        return null;
    }

    /** Continues the row of the selected map, or of the last one. */
    private void append(ItemStack map) {
        if (placed.isEmpty()) {
            add(map, new int[]{0, 0});
            return;
        }
        Placed last = placed.get(selected >= 0 ? selected : placed.size() - 1);
        int right = placed.stream().filter(other -> Math.abs(other.y() - last.y()) < UNIT).mapToInt(Placed::x).max().orElse(last.x());
        int[] beside = {right + UNIT, last.y()};
        add(map, isFree(beside, -1) ? beside : landing(beside[0], beside[1], -1));
    }

    private void add(ItemStack map, int[] place) {
        Placed added = new Placed(map.copy(), place[0], place[1]);
        placed.add(added);
        sort(added);
    }

    private int position(ItemStack map) {
        for (int i = 0; i < placed.size(); i++) if (ItemStack.areItemsAndComponentsEqual(placed.get(i).map(), map)) return i;
        return -1;
    }

    private void remove(int index) {
        placed.remove(index);
        selected = Math.min(selected, placed.size() - 1);
    }
}
