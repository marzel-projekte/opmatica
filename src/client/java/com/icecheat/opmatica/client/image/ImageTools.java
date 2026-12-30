package com.icecheat.opmatica.client.image;

/** Scaling and colour changes. Everything returns a new picture. */
public final class ImageTools {

    /**
     * Scales a part of a picture and fills transparent places with a colour.
     *
     * @param x left edge of the part in pixels of the source. The part may reach beyond the picture, which counts as transparent.
     */
    public static PixelImage scale(PixelImage source, double x, double y, double partWidth, double partHeight,
                                   int width, int height, int background) {
        double stepX = partWidth / width, stepY = partHeight / height;
        int[] pixels = new int[width * height];
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                pixels[row * width + column] = average(source, x + column * stepX, y + row * stepY, stepX, stepY, background);
            }
        }
        return new PixelImage(width, height, pixels);
    }

    /** Average colour of an area. Areas smaller than a pixel are widened, which blends neighbouring pixels smoothly. */
    private static int average(PixelImage source, double left, double top, double width, double height, int background) {
        if (width < 1) {
            left += (width - 1) / 2;
            width = 1;
        }
        if (height < 1) {
            top += (height - 1) / 2;
            height = 1;
        }
        double right = left + width, bottom = top + height;
        double red = 0, green = 0, blue = 0, covered = 0;
        int lastX = source.width() - 1, lastY = source.height() - 1;
        for (int y = (int) Math.floor(top); y < bottom; y++) {
            double partY = Math.min(bottom, y + 1) - Math.max(top, y);
            // Half a pixel beyond the edge still belongs to the picture, so that the border does not fade out.
            if (partY <= 0 || y < -1 || y > lastY + 1 || (y < 0 || y > lastY) && height > 1) continue;
            for (int x = (int) Math.floor(left); x < right; x++) {
                double part = (Math.min(right, x + 1) - Math.max(left, x)) * partY;
                if (part <= 0 || x < -1 || x > lastX + 1 || (x < 0 || x > lastX) && width > 1) continue;
                int pixel = source.pixel(Math.clamp(x, 0, lastX), Math.clamp(y, 0, lastY));
                double weight = part * (pixel >>> 24) / 255;
                red += (pixel >> 16 & 0xFF) * weight;
                green += (pixel >> 8 & 0xFF) * weight;
                blue += (pixel & 0xFF) * weight;
                covered += weight;
            }
        }
        double rest = Math.max(0, 1 - covered / (width * height)), area = width * height;
        return 0xFF000000 | channel(red / area + rest * (background >> 16 & 0xFF)) << 16
                | channel(green / area + rest * (background >> 8 & 0xFF)) << 8 | channel(blue / area + rest * (background & 0xFF));
    }

    /** Repeats every pixel, so that it stays a sharp square when it is drawn bigger. */
    public static PixelImage enlarge(PixelImage source, int factor) {
        if (factor <= 1) return source;
        int width = source.width() * factor, height = source.height() * factor;
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) pixels[y * width + x] = source.pixel(x / factor, y / factor);
        }
        return new PixelImage(width, height, pixels);
    }

    /** Smaller copy for showing on the screen. Transparency is kept. */
    public static PixelImage thumbnail(PixelImage source, int longestSide) {
        int longest = Math.max(source.width(), source.height());
        if (longest <= longestSide) return source;
        int width = Math.max(1, Math.round((float) source.width() * longestSide / longest));
        int height = Math.max(1, Math.round((float) source.height() * longestSide / longest));
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            int top = (int) ((long) y * source.height() / height), bottom = Math.max(top + 1, (int) ((long) (y + 1) * source.height() / height));
            for (int x = 0; x < width; x++) {
                int left = (int) ((long) x * source.width() / width), right = Math.max(left + 1, (int) ((long) (x + 1) * source.width() / width));
                long red = 0, green = 0, blue = 0, alpha = 0;
                for (int py = top; py < bottom; py++) {
                    for (int px = left; px < right; px++) {
                        int pixel = source.pixel(px, py), a = pixel >>> 24;
                        red += (long) (pixel >> 16 & 0xFF) * a;
                        green += (long) (pixel >> 8 & 0xFF) * a;
                        blue += (long) (pixel & 0xFF) * a;
                        alpha += a;
                    }
                }
                if (alpha > 0) {
                    pixels[y * width + x] = (int) (alpha / ((long) (bottom - top) * (right - left))) << 24
                            | (int) (red / alpha) << 16 | (int) (green / alpha) << 8 | (int) (blue / alpha);
                }
            }
        }
        return new PixelImage(width, height, pixels);
    }

    /** Like the filters of the same name in CSS, one after the other. 100 leaves the picture as it is. */
    public static PixelImage adjust(PixelImage source, int brightness, int contrast, int saturation) {
        if (brightness == 100 && contrast == 100 && saturation == 100) return source;
        double light = brightness / 100.0, contrasted = contrast / 100.0, s = saturation / 100.0;
        double shift = 127.5 * (1 - contrasted);
        int[] pixels = new int[source.width() * source.height()];
        for (int i = 0; i < pixels.length; i++) {
            int pixel = source.pixel(i % source.width(), i / source.width());
            double red = Math.clamp(Math.clamp((pixel >> 16 & 0xFF) * light, 0, 255) * contrasted + shift, 0, 255);
            double green = Math.clamp(Math.clamp((pixel >> 8 & 0xFF) * light, 0, 255) * contrasted + shift, 0, 255);
            double blue = Math.clamp(Math.clamp((pixel & 0xFF) * light, 0, 255) * contrasted + shift, 0, 255);
            double grey = (0.213 * red + 0.715 * green + 0.072 * blue) * (1 - s);
            pixels[i] = pixel & 0xFF000000 | channel(grey + red * s) << 16 | channel(grey + green * s) << 8 | channel(grey + blue * s);
        }
        return new PixelImage(source.width(), source.height(), pixels);
    }

    private static int channel(double value) { return (int) Math.round(Math.clamp(value, 0, 255)); }

    private ImageTools() {}
}
