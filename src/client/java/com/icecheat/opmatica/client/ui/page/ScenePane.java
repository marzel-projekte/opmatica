package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.mapart.MapartProject;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Camera;
import com.icecheat.opmatica.client.view3d.Look;
import com.icecheat.opmatica.client.view3d.Scene;
import com.icecheat.opmatica.client.view3d.SceneView;
import net.minecraft.block.BlockState;

/**
 * The opened schematic in 3D. Dragging turns it, dragging with another button moves it, the wheel zooms.
 * In the editor the left button belongs to the tools. There the right button turns and the middle one moves.
 */
final class ScenePane {
    private static final float FIELD_OF_VIEW = 45;
    private static final float DEGREES_PER_POINT = 0.45F;

    private final String id;
    private final boolean editing;
    private final SceneView view = new SceneView();
    private BlockGrid framed;
    private int framedWidth, framedHeight, framedLength;
    private double targetX, targetY, targetZ, distance;
    private float yaw, pitch;
    private Scene.Hit hovered;
    private Rect area;
    private Ui.Pointer pointer;
    private Camera camera;
    private Scene scene;
    private boolean overButton, gliding, moved;

    ScenePane(String id) { this(id, false); }

    ScenePane(String id, boolean editing) {
        this.id = id;
        this.editing = editing;
    }

    // What the last picture was drawn with, for the tools of the editor.
    Rect area() { return area; }
    Ui.Pointer pointer() { return pointer; }
    Camera camera() { return camera; }
    double aspect() { return area.w() / area.h(); }
    boolean isOverButton() { return overButton; }

    /** The block in the direction of the mouse, also while it is outside of the picture. */
    Scene.Hit blockAtMouse() { return scene.pick(pointer.x(), pointer.y(), aspect()); }

    double[] rayAtMouse() { return camera.ray(2 * pointer.x() - 1, 1 - 2 * pointer.y(), aspect()); }

    /** Size of one point of the screen in blocks at a distance. */
    double pointSize(double depth) { return 2 * Math.tan(Math.toRadians(FIELD_OF_VIEW / 2)) * depth / area.h(); }

    /** The block below the mouse, or null. */
    Scene.Hit hovered() { return hovered; }

    void resetCamera(BlockGrid grid) {
        targetX = grid.width / 2.0;
        targetY = grid.height / 2.0;
        targetZ = grid.length / 2.0;
        distance = fullDistance(grid);
        moved = false;
        // Flat pictures are shown from above with north at the top.
        boolean flat = grid.height * 6 < Math.min(grid.width, grid.length)
                || grid.width % MapartProject.MAP_SIZE == 0 && grid.length % MapartProject.MAP_SIZE == 1;
        yaw = flat ? 180 : 145;
        pitch = flat ? 68 : 28;
    }

    /** From here the whole grid fits into the picture. */
    private static double fullDistance(BlockGrid grid) {
        double radius = Math.sqrt((double) grid.width * grid.width + grid.height * grid.height + (double) grid.length * grid.length) / 2;
        return Math.max(3, radius / Math.sin(Math.toRadians(FIELD_OF_VIEW / 2)) * 1.06);
    }

    /** Draws the schematic and returns the block that was clicked, or null. */
    Scene.Hit render(Ui ui, Rect area, Workspace workspace, Scene.Area selection) {
        return render(ui, area, workspace.grid(), workspace.looks(), workspace.minLayer(), workspace.maxLayer(), selection);
    }

    /** Shows another grid from the same place. Until the player moves the picture, it glides so that everything fits. */
    void follow(BlockGrid grid, int dx, int dy, int dz) {
        targetX += dx;
        targetY += dy;
        targetZ += dz;
        gliding = true;
        frame(grid);
    }

    private void glide(BlockGrid grid, float seconds) {
        double part = 1 - Math.exp(-3 * seconds);
        targetX += (grid.width / 2.0 - targetX) * part;
        targetY += (grid.height / 2.0 - targetY) * part;
        targetZ += (grid.length / 2.0 - targetZ) * part;
        distance += (fullDistance(grid) - distance) * part;
    }

    private void frame(BlockGrid grid) {
        framed = grid;
        framedWidth = grid.width;
        framedHeight = grid.height;
        framedLength = grid.length;
    }

    Scene.Hit render(Ui ui, Rect area, BlockGrid grid, Look[] looks, int minLayer, int maxLayer, Scene.Area selection) {
        this.area = area;
        if (framed != grid) {
            // Small changes of the size, such as a new layer, keep the view.
            boolean similar = framed != null && Math.abs(framedWidth - grid.width) + Math.abs(framedHeight - grid.height)
                    + Math.abs(framedLength - grid.length) <= 1;
            if (!similar) resetCamera(grid);
            frame(grid);
        }
        Rect resetButton = new Rect(area.right() - 42, area.y() + 10, 32, 32);
        overButton = ui.hovered(resetButton);
        pointer = ui.pointer(id, area);
        boolean moves = !editing || pointer.middle();
        yaw = (yaw + (editing ? moves ? 0 : pointer.moveX() : pointer.turnX()) * DEGREES_PER_POINT) % 360;
        pitch = Math.clamp(pitch + (editing ? moves ? 0 : pointer.moveY() : pointer.turnY()) * DEGREES_PER_POINT, -89.9F, 89.9F);
        if (pointer.zoom() != 0) distance = Math.clamp(distance * Math.pow(0.86, pointer.zoom()), 1.5, 6000);
        if (moves && (pointer.moveX() != 0 || pointer.moveY() != 0)) move(pointer);

        moved |= pointer.zoom() != 0 || moves && (pointer.moveX() != 0 || pointer.moveY() != 0);
        if (gliding && !moved) glide(grid, ui.deltaSeconds());

        camera = Camera.orbit(targetX, targetY, targetZ, distance, yaw, pitch, FIELD_OF_VIEW);
        scene = new Scene(grid, looks, camera, minLayer, maxLayer, selection,
                ui.accent().light(), true, false);
        ui.gradient(area, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        PixelImage picture = view.update(scene, Math.round(area.w() * ui.scale()), Math.round(area.h() * ui.scale()));
        if (picture != null) ui.liveImage(id, picture, area);

        hovered = pointer.hovered() && !overButton ? scene.pick(pointer.x(), pointer.y(), aspect()) : null;
        if (hovered != null) renderLabel(ui, area, grid);
        if (editing) renderControls(ui, area);
        if (ui.iconButton(id + "/reset", resetButton, Icon.RESET_VIEW, true)) resetCamera(grid);
        return pointer.clicked() && !overButton ? hovered : null;
    }

    private static void renderControls(Ui ui, Rect area) {
        String text = Ui.t("editor.controls");
        float width = Math.min(ui.textWidth(text, TextStyle.CAPTION) + 20, area.w() - 62);
        Rect label = new Rect(area.x() + 10, area.y() + 14, width, 24);
        ui.rounded(label, 12, 0x80101012);
        ui.textFit(text, TextStyle.CAPTION, label.x() + 10, label.centerY(), width - 19, Theme.TEXT_SECONDARY);
    }

    private void renderLabel(Ui ui, Rect area, BlockGrid grid) {
        BlockState state = grid.get(hovered.x(), hovered.y(), hovered.z());
        if (state == null) return;
        String text = state.getBlock().getName().getString() + "  ·  " + hovered.x() + ", " + hovered.y() + ", " + hovered.z();
        float width = Math.min(ui.textWidth(text, TextStyle.CAPTION) + 20, area.w() - 20);
        Rect label = new Rect(area.x() + 10, area.bottom() - 34, width, 24);
        ui.rounded(label, 12, 0xB0101012);
        ui.textFit(text, TextStyle.CAPTION, label.x() + 10, label.centerY(), width - 19, Theme.TEXT);
    }

    private void move(Ui.Pointer pointer) {
        // One point of the mouse moves the schematic by one point of the picture.
        double size = pointSize(distance);
        double yawRadians = Math.toRadians(yaw), pitchRadians = Math.toRadians(pitch);
        double cos = Math.cos(yawRadians), sin = Math.sin(yawRadians);
        double right = -pointer.moveX() * size, up = pointer.moveY() * size;
        targetX += -cos * right - sin * Math.sin(pitchRadians) * up;
        targetY += Math.cos(pitchRadians) * up;
        targetZ += -sin * right + cos * Math.sin(pitchRadians) * up;
    }
}
