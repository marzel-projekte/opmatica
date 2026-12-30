package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EmptyBlockView;
import net.minecraft.world.debug.gizmo.Gizmo;
import net.minecraft.world.debug.gizmo.GizmoDrawing;

import java.util.ArrayList;
import java.util.List;

/**
 * A see-through picture of a schematic that shows where it will be. Neighbouring faces of one colour are drawn as one,
 * and a big schematic is drawn with bigger cubes, so that it costs no more than a small one.
 */
final class Ghost {
    private static final int MAX_FACES = 6000, MAX_CELLS = 4 << 20;
    private static final int OPACITY = 0x99000000, OUTLINE = 0xFFFFFFFF, CLEAR_BLOCK = 0xDCE8F0;
    /** Keeps the faces apart from those of the blocks they touch. */
    private static final double GAP = 0.01;
    /** Which of the three axes goes through the faces: x, y or z. */
    private static final int AXES = 3;

    /** A face in blocks. {@code from} and {@code to} are opposite corners. */
    private record Face(int[] from, int[] to, int axis, boolean front, int color) {}

    private final int[] size;
    private final List<Face> faces;
    private BlockPos shownAt;
    private Gizmo shown;

    private Ghost(int[] size, List<Face> faces) {
        this.size = size;
        this.faces = faces;
    }

    /** Takes a moment for big schematics, so call it in the background. */
    static Ghost of(BlockGrid grid) {
        int[] size = {grid.width, grid.height, grid.length};
        int cube = 1;
        while (cells(size, cube) > MAX_CELLS) cube *= 2;
        while (true) {
            List<Face> faces = faces(colors(grid, cube), size, cube);
            if (faces != null) return new Ghost(size, faces);
            cube *= 2;
        }
    }

    private static int count(int size, int cube) { return (size + cube - 1) / cube; }
    private static long cells(int[] size, int cube) { return (long) count(size[0], cube) * count(size[1], cube) * count(size[2], cube); }

    /** The colour of every cube, 0 where there is nothing. The highest block decides, because players mostly look from above. */
    private static int[] colors(BlockGrid grid, int cube) {
        int[] palette = new int[grid.palette().size()];
        for (int i = 1; i < palette.length; i++) palette[i] = color(grid.palette().get(i));
        int width = count(grid.width, cube), length = count(grid.length, cube);
        int[] colors = new int[width * count(grid.height, cube) * length];
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                int row = (y / cube * length + z / cube) * width;
                for (int x = 0; x < grid.width; x++) {
                    int index = grid.index(x, y, z);
                    if (index != 0) colors[row + x / cube] = palette[index];
                }
            }
        }
        return colors;
    }

    private static int color(BlockState state) {
        int color = state.getMapColor(EmptyBlockView.INSTANCE, BlockPos.ORIGIN).color;
        return OPACITY | (color == 0 ? CLEAR_BLOCK : color);
    }

    /** All faces with nothing in front of them, or null when there are too many. */
    private static List<Face> faces(int[] colors, int[] size, int cube) {
        int[] counts = {count(size[0], cube), count(size[1], cube), count(size[2], cube)};
        int[] steps = {1, counts[0] * counts[2], counts[0]};
        List<Face> faces = new ArrayList<>();
        for (int axis = 0; axis < AXES; axis++) {
            int across = (axis + 1) % AXES, along = (axis + 2) % AXES;
            int[] open = new int[counts[across] * counts[along]];
            for (int side = 0; side < 2; side++) {
                boolean front = side == 1;
                for (int layer = 0; layer < counts[axis]; layer++) {
                    boolean edge = layer == (front ? counts[axis] - 1 : 0);
                    for (int b = 0; b < counts[along]; b++) {
                        for (int a = 0; a < counts[across]; a++) {
                            int cell = layer * steps[axis] + a * steps[across] + b * steps[along];
                            open[b * counts[across] + a] = edge || colors[cell + (front ? steps[axis] : -steps[axis])] == 0 ? colors[cell] : 0;
                        }
                    }
                    for (int b = 0; b < counts[along]; b++) {
                        for (int a = 0; a < counts[across]; a++) {
                            int color = open[b * counts[across] + a];
                            if (color == 0) continue;
                            if (faces.size() == MAX_FACES) return null;
                            int a1 = a + 1, b1 = b + 1;
                            while (a1 < counts[across] && open[b * counts[across] + a1] == color) a1++;
                            while (b1 < counts[along] && isRow(open, b1 * counts[across] + a, a1 - a, color)) b1++;
                            for (int row = b; row < b1; row++) for (int i = a; i < a1; i++) open[row * counts[across] + i] = 0;
                            int[] from = new int[AXES], to = new int[AXES];
                            from[axis] = to[axis] = Math.min(size[axis], (front ? layer + 1 : layer) * cube);
                            from[across] = a * cube;
                            from[along] = b * cube;
                            to[across] = Math.min(size[across], a1 * cube);
                            to[along] = Math.min(size[along], b1 * cube);
                            faces.add(new Face(from, to, axis, front, shade(color, axis, front)));
                        }
                    }
                }
            }
        }
        return faces;
    }

    private static boolean isRow(int[] open, int start, int length, int color) {
        for (int i = start; i < start + length; i++) if (open[i] != color) return false;
        return true;
    }

    /** Minecraft also makes the sides of blocks darker. */
    private static int shade(int color, int axis, boolean front) {
        float light = axis == 1 ? front ? 1 : 0.5F : axis == 2 ? 0.8F : 0.65F;
        int red = Math.round((color >> 16 & 0xFF) * light), green = Math.round((color >> 8 & 0xFF) * light), blue = Math.round((color & 0xFF) * light);
        return color & 0xFF000000 | red << 16 | green << 8 | blue;
    }

    /** Shows it until the next tick. */
    void show(BlockPos corner) {
        if (!corner.equals(shownAt)) {
            shownAt = corner;
            shown = at(corner);
        }
        GizmoDrawing.collect(shown);
        GizmoDrawing.box(new Box(Vec3d.of(corner), Vec3d.of(corner.add(size[0], size[1], size[2]))).expand(2 * GAP), DrawStyle.stroked(OUTLINE, 2)).ignoreOcclusion();
    }

    private Gizmo at(BlockPos corner) {
        Vec3d[] corners = new Vec3d[faces.size() * 4];
        int[] colors = new int[faces.size()];
        for (int i = 0; i < colors.length; i++) {
            Face face = faces.get(i);
            int across = (face.axis() + 1) % AXES;
            int[] second = face.from().clone(), last = face.to().clone();
            second[across] = face.to()[across];
            last[across] = face.from()[across];
            // The front of a face is where its corners go round against the clock.
            corners[4 * i] = place(corner, face, face.from());
            corners[4 * i + 1] = place(corner, face, face.front() ? second : last);
            corners[4 * i + 2] = place(corner, face, face.to());
            corners[4 * i + 3] = place(corner, face, face.front() ? last : second);
            colors[i] = face.color();
        }
        return (drawer, opacity) -> {
            for (int i = 0; i < colors.length; i++) {
                drawer.addQuad(corners[4 * i], corners[4 * i + 1], corners[4 * i + 2], corners[4 * i + 3], colors[i]);
            }
        };
    }

    private static Vec3d place(BlockPos corner, Face face, int[] point) {
        double gap = face.front() ? GAP : -GAP;
        return new Vec3d(corner.getX() + point[0] + (face.axis() == 0 ? gap : 0), corner.getY() + point[1] + (face.axis() == 1 ? gap : 0),
                corner.getZ() + point[2] + (face.axis() == 2 ? gap : 0));
    }
}
