package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.image.PixelImage;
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

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * Shows the schematic of an order or planned plots from all sides. Only for looking: the camera circles around the
 * building and never gets into it, and there is no way to select or change blocks.
 */
final class OrderPreview {
    private static final float FIELD_OF_VIEW = 45;
    private static final float DEGREES_PER_POINT = 0.45F;
    private static final float TURN_PER_SECOND = 9;
    private static final long LOOK_NANOS_PER_FRAME = 5_000_000L;
    /** Blocks between the building and the camera, however far the player zooms in. */
    private static final double CLEARANCE = 1.5;

    private enum View {
        CORNER("corner", 145, 28), FRONT("front", 180, 0), SIDE("side", 90, 0), BACK("back", 0, 0), TOP("top", 180, 89.9F);

        final String key;
        final float yaw, pitch;

        View(String key, float yaw, float pitch) {
            this.key = key;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    private final String id;
    private final Function<BlockState, Look> lookSource;
    private final SceneView view = new SceneView();
    private BlockGrid shown;
    private Look[] looks = new Look[1];
    private double targetX, targetY, targetZ, distance;
    private float yaw, pitch;
    /** Whether every grid is a new version of the same thing, which stays visible from the same side. */
    private final boolean samePlace;
    /** Whether everything turns slowly by itself until the player takes over. */
    private boolean turning;

    OrderPreview(String id, Function<BlockState, Look> lookSource) { this(id, lookSource, false); }

    OrderPreview(String id, Function<BlockState, Look> lookSource, boolean samePlace) {
        this.id = id;
        this.samePlace = turning = samePlace;
        this.lookSource = lookSource;
    }

    void render(Ui ui, Rect area, BlockGrid grid) {
        if (shown != grid) {
            boolean another = shown == null || !samePlace;
            shown = grid;
            looks = new Look[1];
            view.clear();
            if (another) look(View.CORNER);
            else frame();
        }
        String[] labels = Arrays.stream(View.values()).map(value -> Ui.t("orders.view." + value.key)).toArray(String[]::new);
        Rect bar = new Rect(area.x(), area.bottom() - 32, area.w(), 32);
        Rect picture = new Rect(area.x(), area.y(), area.w(), area.h() - 40);

        Ui.Pointer pointer = ui.pointer(id, picture);
        if (pointer.pressed()) turning = false;
        if (turning) yaw += ui.deltaSeconds() * TURN_PER_SECOND;
        yaw = (yaw + pointer.turnX() * DEGREES_PER_POINT) % 360;
        pitch = Math.clamp(pitch + pointer.turnY() * DEGREES_PER_POINT, -89.9F, 89.9F);
        if (pointer.zoom() != 0) distance *= Math.pow(0.86, pointer.zoom());
        if (pointer.moveX() != 0 || pointer.moveY() != 0) move(pointer, picture.h());
        distance = Math.clamp(distance, nearest(), 4 * wholeBuilding());

        Camera camera = Camera.orbit(targetX, targetY, targetZ, distance, yaw, pitch, FIELD_OF_VIEW);
        Scene scene = new Scene(grid, looks(), camera, 0, grid.height - 1, null, ui.accent().light(), false, false);
        ui.gradient(picture, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        PixelImage image = view.update(scene, Math.round(picture.w() * ui.scale()), Math.round(picture.h() * ui.scale()));
        if (image != null) ui.liveImage(id, image, picture);
        label(ui, picture.x() + 10, picture.y() + 10, picture.w() - 20, Ui.t("orders.view.controls"));
        label(ui, picture.x() + 10, picture.bottom() - 34, picture.w() - 20, grid.width + " × " + grid.height + " × " + grid.length);

        float gap = 6, width = (bar.w() - gap * (labels.length - 1)) / labels.length;
        for (int i = 0; i < labels.length; i++) {
            Rect button = new Rect(bar.x() + i * (width + gap), bar.y(), width, bar.h());
            if (ui.actionButton(id + "/" + i, button, null, labels[i], true)) {
                turning = false;
                look(View.values()[i]);
            }
        }
    }

    /** Placeholder of the same size while there is nothing to show. */
    static void message(Ui ui, Rect area, Icon icon, String title, String text) {
        ui.gradient(area, 14, Theme.PANE_TOP, Theme.PANE_BOTTOM);
        ui.icon(icon, area.centerX(), area.centerY() - 26, 44, 0xFF75757C);
        ui.textCentered(title, TextStyle.LABEL, area.centerX(), area.centerY() + 14, area.w() - 30, Theme.TEXT);
        if (text.isEmpty()) return;
        float width = Math.min(area.w() - 40, ui.textWidth(text, TextStyle.CAPTION) + 2);
        ui.paragraph(text, TextStyle.CAPTION, area.centerX() - width / 2, area.centerY() + 34, width, Theme.TEXT_SECONDARY);
    }

    private static void label(Ui ui, float x, float y, float space, String text) {
        float width = Math.min(ui.textWidth(text, TextStyle.CAPTION) + 20, space);
        Rect label = new Rect(x, y, width, 24);
        ui.rounded(label, 12, 0x80101012);
        ui.textFit(text, TextStyle.CAPTION, label.x() + 10, label.centerY(), width - 19, Theme.TEXT_SECONDARY);
    }

    /** Turns to one side with the whole building in view. */
    private void look(View side) {
        yaw = side.yaw;
        pitch = side.pitch;
        frame();
    }

    private void frame() {
        targetX = shown.width / 2.0;
        targetY = shown.height / 2.0;
        targetZ = shown.length / 2.0;
        // Planned plots are flat, so they fill less of the picture than a building.
        distance = wholeBuilding() * (samePlace ? 0.82 : 1);
    }

    /** Distance from which everything can be seen, whichever way the building is turned. */
    private double wholeBuilding() {
        double radius = Math.sqrt((double) shown.width * shown.width + (double) shown.height * shown.height + (double) shown.length * shown.length) / 2;
        return radius / Math.sin(Math.toRadians(FIELD_OF_VIEW) / 2) + CLEARANCE;
    }

    /** The shortest distance at which the camera is still outside of the building. */
    private double nearest() {
        double[] forward = new Camera(0, 0, 0, yaw, pitch, FIELD_OF_VIEW).ray(0, 0, 1);
        return Math.min(leaves(targetX, -forward[0], shown.width),
                Math.min(leaves(targetY, -forward[1], shown.height), leaves(targetZ, -forward[2], shown.length)));
    }

    /** How far a ray that starts inside travels along one axis until it is clear of the building. */
    private static double leaves(double from, double direction, int size) {
        if (Math.abs(direction) < 1e-6) return Double.POSITIVE_INFINITY;
        return direction > 0 ? (size + CLEARANCE - from) / direction : (-CLEARANCE - from) / direction;
    }

    private void move(Ui.Pointer pointer, float height) {
        // One point of the mouse moves the building by one point of the picture. Its middle never leaves the building.
        double size = 2 * distance * Math.tan(Math.toRadians(FIELD_OF_VIEW) / 2) / height;
        double yawRadians = Math.toRadians(yaw), pitchRadians = Math.toRadians(pitch);
        double cos = Math.cos(yawRadians), sin = Math.sin(yawRadians);
        double right = -pointer.moveX() * size, up = pointer.moveY() * size;
        targetX = Math.clamp(targetX - cos * right - sin * Math.sin(pitchRadians) * up, 0, shown.width);
        targetY = Math.clamp(targetY + Math.cos(pitchRadians) * up, 0, shown.height);
        targetZ = Math.clamp(targetZ - sin * right + cos * Math.sin(pitchRadians) * up, 0, shown.length);
    }

    /** Loads a few block models per frame, so that opening an order does not hold up the game. */
    private Look[] looks() {
        List<BlockState> palette = shown.palette();
        if (looks.length >= palette.size()) return looks;
        // Pictures that are being drawn keep the old array.
        Look[] grown = Arrays.copyOf(looks, palette.size());
        int known = looks.length;
        long end = System.nanoTime() + LOOK_NANOS_PER_FRAME;
        do grown[known] = lookSource.apply(palette.get(known));
        while (++known < grown.length && System.nanoTime() < end);
        return looks = Arrays.copyOf(grown, known);
    }
}
