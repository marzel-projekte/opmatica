package com.icecheat.opmatica.client.view3d;

/** A block texture with smaller versions of itself, so that distant blocks do not flicker. */
public final class Texture {
    public final int width, height;
    private final int[][] levels;

    public Texture(int width, int height, int[] pixels) {
        this.width = width;
        this.height = height;
        int count = 1;
        while (width >> count > 0 && height >> count > 0) count++;
        levels = new int[count][];
        levels[0] = pixels;
        for (int level = 1; level < count; level++) levels[level] = shrink(levels[level - 1], width >> level, height >> level,
                width >> level - 1);
    }

    private static int[] shrink(int[] source, int width, int height, int sourceWidth) {
        int[] result = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int a = 0, r = 0, g = 0, b = 0;
                for (int i = 0; i < 4; i++) {
                    int color = source[(y * 2 + i / 2) * sourceWidth + x * 2 + i % 2];
                    int alpha = color >>> 24;
                    a += alpha;
                    r += (color >> 16 & 0xFF) * alpha;
                    g += (color >> 8 & 0xFF) * alpha;
                    b += (color & 0xFF) * alpha;
                }
                if (a > 0) result[y * width + x] = a / 4 << 24 | r / a << 16 | g / a << 8 | b / a;
            }
        }
        return result;
    }

    int sample(float u, float v, int level) {
        int used = Math.clamp(level, 0, levels.length - 1);
        int w = width >> used, h = height >> used;
        int x = Math.clamp((int) (u * w), 0, w - 1), y = Math.clamp((int) (v * h), 0, h - 1);
        return levels[used][y * w + x];
    }

    public int pixel(int x, int y) { return levels[0][y * width + x]; }

    public static Texture plain(int color) { return new Texture(1, 1, new int[]{color}); }
}
