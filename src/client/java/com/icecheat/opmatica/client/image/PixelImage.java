package com.icecheat.opmatica.client.image;

/** An immutable picture as ARGB pixels, row by row from the top. Its identity is used as the texture key. */
public final class PixelImage {
    private final int width;
    private final int height;
    private final int[] pixels;

    public PixelImage(int width, int height, int[] pixels) {
        if (width <= 0 || height <= 0 || pixels.length != width * height) {
            throw new IllegalArgumentException("Bad image size " + width + "x" + height);
        }
        this.width = width;
        this.height = height;
        this.pixels = pixels;
    }

    public int width() { return width; }
    public int height() { return height; }
    public int pixel(int x, int y) { return pixels[y * width + x]; }
}
