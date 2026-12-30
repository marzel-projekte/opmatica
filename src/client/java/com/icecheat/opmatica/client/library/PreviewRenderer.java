package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.image.PixelImage;
import net.minecraft.block.BlockState;
import net.minecraft.block.MapColor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

/**
 * Draws small pictures of schematics on the processor, so it can run in the background. Blocks get their map
 * colour. Maparts are shown exactly like the finished map, everything else at an angle from above.
 */
final class PreviewRenderer {
    static final int SIZE = 256;
    private static final int SAMPLES = 2;
    /** Glass and similar blocks have no map colour. */
    private static final int COLORLESS = 0xFFB9C7CF;

    static PixelImage render(VoxelModel model, boolean mapart) {
        return mapart ? renderMap(model) : renderAngled(model);
    }

    private static MapColor mapColor(BlockState state) {
        return state == null ? MapColor.CLEAR : state.getMapColor(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
    }

    // ---- Map -------------------------------------------------------------------------------------------------

    private static PixelImage renderMap(VoxelModel model) {
        int width = model.width();
        int skipped = model.length() % 128;
        int length = model.length() - skipped;
        int[] colors = new int[width * length];
        for (int x = 0; x < width; x++) {
            int north = Integer.MIN_VALUE;
            for (int z = 0; z < model.length(); z++) {
                int y = model.height() - 1;
                MapColor color = MapColor.CLEAR;
                while (y >= 0 && (color = mapColor(model.get(x, y, z))) == MapColor.CLEAR) y--;
                if (z >= skipped) {
                    MapColor.Brightness brightness = north == Integer.MIN_VALUE || y == north ? MapColor.Brightness.NORMAL
                            : y > north ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW;
                    colors[(z - skipped) * width + x] = color.getRenderColor(brightness);
                }
                north = y;
            }
        }
        float pixel = Math.max(width, length) / (float) SIZE;
        float left = (SIZE - width / pixel) / 2, top = (SIZE - length / pixel) / 2;
        return sample((u, v) -> {
            int x = (int) Math.floor((u - left) * pixel), z = (int) Math.floor((v - top) * pixel);
            return x < 0 || z < 0 || x >= width || z >= length || !insideRounded(u, v) ? 0 : colors[z * width + x];
        });
    }

    /** Covers have rounded corners with a radius of a sixteenth of their size. */
    private static boolean insideRounded(float u, float v) {
        float radius = SIZE / 16F;
        float dx = Math.max(radius - Math.min(u, SIZE - u), 0), dy = Math.max(radius - Math.min(v, SIZE - v), 0);
        return dx * dx + dy * dy <= radius * radius;
    }

    // ---- Angled view -----------------------------------------------------------------------------------------

    private static PixelImage renderAngled(VoxelModel model) {
        // The camera looks from the south east and from above. Right and up span the picture plane.
        double down = Math.toRadians(32);
        double dx = -Math.cos(down) / Math.sqrt(2), dy = -Math.sin(down), dz = dx;
        double rx = 1 / Math.sqrt(2), rz = -rx;
        double ux = -Math.sin(down) / Math.sqrt(2), uy = Math.cos(down), uz = ux;

        double halfW = model.width() / 2.0, halfH = model.height() / 2.0, halfL = model.length() / 2.0;
        double spanRight = Math.abs(rx) * halfW + Math.abs(rz) * halfL;
        double spanUp = Math.abs(ux) * halfW + uy * halfH + Math.abs(uz) * halfL;
        double margin = SIZE * 0.08;
        double blocksPerPixel = 2 * Math.max(spanRight, spanUp) / (SIZE - 2 * margin);
        double back = halfW + halfH + halfL + 2;
        boolean edges = blocksPerPixel < 0.16;

        return sample((u, v) -> {
            double a = (u - SIZE / 2.0) * blocksPerPixel, b = (SIZE / 2.0 - v) * blocksPerPixel;
            return trace(model, halfW + rx * a + ux * b - dx * back, halfH + uy * b - dy * back,
                    halfL + rz * a + uz * b - dz * back, dx, dy, dz, edges);
        });
    }

    /** Follows a ray whose direction is negative on every axis and returns the colour of the first block. */
    private static int trace(VoxelModel model, double ox, double oy, double oz, double dx, double dy, double dz,
                             boolean edges) {
        double enterX = (model.width() - ox) / dx, enterY = (model.height() - oy) / dy, enterZ = (model.length() - oz) / dz;
        double enter = Math.max(enterX, Math.max(enterY, enterZ));
        double leave = Math.min(-ox / dx, Math.min(-oy / dy, -oz / dz));
        if (enter >= leave) return 0;

        int face = enter == enterY ? 1 : enter == enterX ? 0 : 2;
        double inside = enter + 1e-7;
        int x = Math.clamp((int) Math.floor(ox + dx * inside), 0, model.width() - 1);
        int y = Math.clamp((int) Math.floor(oy + dy * inside), 0, model.height() - 1);
        int z = Math.clamp((int) Math.floor(oz + dz * inside), 0, model.length() - 1);
        double nextX = (x - ox) / dx, nextY = (y - oy) / dy, nextZ = (z - oz) / dz;
        double distance = enter;
        while (true) {
            BlockState state = model.get(x, y, z);
            if (state != null) {
                float light = face == 1 ? 1F : face == 2 ? 0.8F : 0.62F;
                if (edges) {
                    double hx = ox + dx * distance - x, hy = oy + dy * distance - y, hz = oz + dz * distance - z;
                    double first = face == 0 ? hz : hx, second = face == 1 ? hz : hy;
                    double border = Math.min(Math.min(first, 1 - first), Math.min(second, 1 - second));
                    if (border < 0.05) light *= 0.84F;
                }
                MapColor color = mapColor(state);
                return shade(color == MapColor.CLEAR ? COLORLESS : 0xFF000000 | color.color, light);
            }
            if (nextX <= nextY && nextX <= nextZ) {
                distance = nextX;
                if (--x < 0) return 0;
                nextX = (x - ox) / dx;
                face = 0;
            } else if (nextY <= nextZ) {
                distance = nextY;
                if (--y < 0) return 0;
                nextY = (y - oy) / dy;
                face = 1;
            } else {
                distance = nextZ;
                if (--z < 0) return 0;
                nextZ = (z - oz) / dz;
                face = 2;
            }
        }
    }

    private static int shade(int color, float light) {
        int r = Math.round((color >> 16 & 0xFF) * light);
        int g = Math.round((color >> 8 & 0xFF) * light);
        int b = Math.round((color & 0xFF) * light);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    // ---- Sampling --------------------------------------------------------------------------------------------

    private interface Source {
        int at(float u, float v);
    }

    /** Averages several points per pixel for smooth edges. */
    private static PixelImage sample(Source source) {
        int[] pixels = new int[SIZE * SIZE];
        int count = SAMPLES * SAMPLES;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int solid = 0, r = 0, g = 0, b = 0;
                for (int i = 0; i < count; i++) {
                    int color = source.at(x + (i % SAMPLES + 0.5F) / SAMPLES, y + (i / SAMPLES + 0.5F) / SAMPLES);
                    if (color >>> 24 == 0) continue;
                    solid++;
                    r += color >> 16 & 0xFF;
                    g += color >> 8 & 0xFF;
                    b += color & 0xFF;
                }
                if (solid > 0) {
                    pixels[y * SIZE + x] = 255 * solid / count << 24 | r / solid << 16 | g / solid << 8 | b / solid;
                }
            }
        }
        return new PixelImage(SIZE, SIZE, pixels);
    }

    private PreviewRenderer() {}
}
