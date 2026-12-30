package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Camera;
import com.icecheat.opmatica.client.view3d.Look;
import com.icecheat.opmatica.client.view3d.Scene;

/**
 * Dragging with the left mouse button in the 3D picture of the editor. It either marks an area from one block to
 * another, or it pulls one side of the selection by its handle.
 */
final class EditorDrag {
    private static final float HANDLE_SIZE = 13, HANDLE_DISTANCE = 20;
    /** Direction of the sides, in the order of {@link Look}. */
    private static final int[][] SIDES = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};

    private final ScenePane pane;
    private Scene.Hit start;
    private Scene.Area marked;
    private int handle = -1;
    private Scene.Area before;
    private double grabbedAt;

    EditorDrag(ScenePane pane) { this.pane = pane; }

    /** The block where the dragging began, or null while nothing is dragged. */
    Scene.Hit start() { return marked == null ? null : start; }

    /** The area marked so far, or null while nothing is dragged. */
    Scene.Area marked() { return marked; }

    void cancel() {
        start = null;
        marked = null;
        handle = -1;
    }

    /**
     * Follows the mouse from block to block. Call it after the picture was drawn.
     *
     * @param before true to mark the places in front of the blocks instead of the blocks
     * @return true when the button was released, so that the marked area is final. Call {@link #cancel} after that.
     */
    boolean mark(BlockGrid grid, boolean before) {
        Ui.Pointer pointer = pane.pointer();
        if (pointer.pressed() && !pane.isOverButton() && handle < 0) start = pane.hovered();
        if (start == null) return false;
        if (pointer.dragged()) {
            int[] from = place(start, before);
            Scene.Hit hit = before ? null : pane.blockAtMouse();
            int[] to = hit != null ? place(hit, false) : onPlane(grid, before);
            if (to != null && grid.contains(from[0], from[1], from[2])) marked = Scene.Area.of(from[0], from[1], from[2], to[0], to[1], to[2]);
        }
        if (!pointer.dropped()) return false;
        if (marked != null) return true;
        cancel();
        return false;
    }

    private static int[] place(Scene.Hit hit, boolean before) {
        int[] side = SIDES[hit.face()];
        int step = before ? 1 : 0;
        return new int[]{hit.x() + side[0] * step, hit.y() + side[1] * step, hit.z() + side[2] * step};
    }

    /** The place below the mouse on the side of the first block, continued in all directions. */
    private int[] onPlane(BlockGrid grid, boolean before) {
        int[] side = SIDES[start.face()], from = place(start, before);
        Camera camera = pane.camera();
        double[] ray = pane.rayAtMouse(), eye = {camera.x(), camera.y(), camera.z()};
        int[] block = {start.x(), start.y(), start.z()}, size = {grid.width, grid.height, grid.length}, result = new int[3];
        int axis = side[0] != 0 ? 0 : side[1] != 0 ? 1 : 2;
        double distance = (block[axis] + (side[axis] > 0 ? 1 : 0) - eye[axis]) / ray[axis];
        if (!(distance > 0) || distance > 1e6) return null;
        for (int i = 0; i < 3; i++) {
            result[i] = i == axis ? from[i] : Math.clamp((int) Math.floor(eye[i] + ray[i] * distance), 0, size[i] - 1);
        }
        return result;
    }

    // ---- Handles ---------------------------------------------------------------------------------------------

    /** Draws a handle at every side of the selection. Returns the selection, changed while a handle is pulled. */
    Scene.Area handles(Ui ui, BlockGrid grid, Scene.Area selection) {
        Ui.Pointer pointer = pane.pointer();
        if (handle >= 0) {
            double at = alongAxis(before, handle);
            if (!Double.isNaN(at)) selection = pulled(grid, before, handle, (int) Math.round(at - grabbedAt));
            if (pointer.dropped()) cancel();
        }
        for (int side = 0; side < SIDES.length; side++) {
            Rect knob = knob(selection, side);
            if (knob == null) continue;
            boolean over = handle == side || handle < 0 && ui.hovered(knob.inset(-4)) && !pane.isOverButton();
            if (over && pointer.pressed()) {
                handle = side;
                before = selection;
                grabbedAt = alongAxis(selection, side);
            }
            Rect shown = over ? knob.inset(-2) : knob;
            ui.rounded(shown, shown.h() / 2, over ? Theme.WHITE : ui.accent().light());
            ui.outline(shown, shown.h() / 2, 1.5F, over ? ui.accent().base() : Theme.WHITE);
        }
        return selection;
    }

    boolean isPulling() { return handle >= 0; }

    private static double[] middle(Scene.Area area, int side) {
        double[] middle = {(area.x0() + area.x1() + 1) / 2.0, (area.y0() + area.y1() + 1) / 2.0, (area.z0() + area.z1() + 1) / 2.0};
        middle[0] += SIDES[side][0] * area.width() / 2.0;
        middle[1] += SIDES[side][1] * area.height() / 2.0;
        middle[2] += SIDES[side][2] * area.length() / 2.0;
        return middle;
    }

    /** Where the handle of a side is on the screen, or null when it can't be seen or points at the viewer. */
    private Rect knob(Scene.Area area, int side) {
        double[] point = middle(area, side);
        double[] on = pane.camera().project(point[0], point[1], point[2], pane.aspect());
        if (on == null) return null;
        double away = pane.pointSize(on[2]) * HANDLE_DISTANCE;
        double[] tip = pane.camera().project(point[0] + SIDES[side][0] * away, point[1] + SIDES[side][1] * away,
                point[2] + SIDES[side][2] * away, pane.aspect());
        if (tip == null) return null;
        Rect picture = pane.area();
        float x = picture.centerX() + (float) tip[0] * picture.w() / 2, y = picture.centerY() - (float) tip[1] * picture.h() / 2;
        double dx = (tip[0] - on[0]) * picture.w() / 2, dy = (tip[1] - on[1]) * picture.h() / 2;
        if (Math.hypot(dx, dy) < HANDLE_DISTANCE * 0.25 || !picture.inset(HANDLE_SIZE).contains(x, y)) return null;
        return new Rect(x - HANDLE_SIZE / 2, y - HANDLE_SIZE / 2, HANDLE_SIZE, HANDLE_SIZE);
    }

    /** How far out the mouse is on the line through the handle. NaN when that can't be said. */
    private double alongAxis(Scene.Area area, int side) {
        double[] point = middle(area, side), ray = pane.rayAtMouse();
        int[] out = SIDES[side];
        Camera camera = pane.camera();
        double wx = point[0] - camera.x(), wy = point[1] - camera.y(), wz = point[2] - camera.z();
        double same = out[0] * ray[0] + out[1] * ray[1] + out[2] * ray[2], rest = 1 - same * same;
        if (rest < 0.01) return Double.NaN;
        return (same * (ray[0] * wx + ray[1] * wy + ray[2] * wz) - (out[0] * wx + out[1] * wy + out[2] * wz)) / rest;
    }

    private static Scene.Area pulled(BlockGrid grid, Scene.Area area, int side, int steps) {
        return switch (side) {
            case Look.DOWN -> new Scene.Area(area.x0(), Math.clamp(area.y0() - steps, 0, area.y1()), area.z0(), area.x1(), area.y1(), area.z1());
            case Look.UP -> new Scene.Area(area.x0(), area.y0(), area.z0(), area.x1(), Math.clamp(area.y1() + steps, area.y0(), grid.height - 1), area.z1());
            case Look.NORTH -> new Scene.Area(area.x0(), area.y0(), Math.clamp(area.z0() - steps, 0, area.z1()), area.x1(), area.y1(), area.z1());
            case Look.SOUTH -> new Scene.Area(area.x0(), area.y0(), area.z0(), area.x1(), area.y1(), Math.clamp(area.z1() + steps, area.z0(), grid.length - 1));
            case Look.WEST -> new Scene.Area(Math.clamp(area.x0() - steps, 0, area.x1()), area.y0(), area.z0(), area.x1(), area.y1(), area.z1());
            default -> new Scene.Area(area.x0(), area.y0(), area.z0(), Math.clamp(area.x1() + steps, area.x0(), grid.width - 1), area.y1(), area.z1());
        };
    }
}
