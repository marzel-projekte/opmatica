package com.icecheat.opmatica.client.mapart;

import com.icecheat.opmatica.client.image.PixelImage;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Finds the best map colour for every pixel. Ported from MapartCraft's {@code mapCanvas.jsworker}
 * (https://github.com/rebane2001/mapartcraft, GPL-3.0) and gives the same results.
 */
public final class MapartConverter {
    /**
     * The finished map art seen from above.
     *
     * @param colors index of the palette entry per pixel
     * @param tones  ordinal of the {@link Tone} per pixel
     * @param counts number of pixels per palette entry
     */
    public record Result(int width, int height, byte[] colors, byte[] tones, int[] counts, PixelImage picture) {
        /** Repeats every pixel in both directions. */
        Result enlarge(int factor) {
            if (factor == 1) return this;
            int newWidth = width * factor, newHeight = height * factor;
            byte[] newColors = new byte[newWidth * newHeight], newTones = new byte[newWidth * newHeight];
            for (int y = 0; y < newHeight; y++) {
                for (int x = 0; x < newWidth; x++) {
                    int from = y / factor * width + x / factor;
                    newColors[y * newWidth + x] = colors[from];
                    newTones[y * newWidth + x] = tones[from];
                }
            }
            int[] newCounts = Arrays.stream(counts).map(count -> count * factor * factor).toArray();
            return new Result(newWidth, newHeight, newColors, newTones, newCounts, picture);
        }
    }

    private static final double FAR = 9999999;

    private final boolean betterColors;
    /** All usable colours: RGB, palette entry and tone. */
    private final int[] rgb, entryOf, toneOf;
    private final double[][] labs;
    private final Int2IntOpenHashMap closest = new Int2IntOpenHashMap();
    private final double[] pixelLab = new double[3];

    private MapartConverter(List<MapartPalette.Entry> entries, int[] selection, Staircase staircase, boolean betterColors) {
        this.betterColors = betterColors;
        int count = (int) Arrays.stream(selection).filter(choice -> choice != MapartPalette.NONE).count() * staircase.tones.size();
        rgb = new int[count];
        entryOf = new int[count];
        toneOf = new int[count];
        labs = new double[count][3];
        int next = 0;
        for (int i = 0; i < selection.length; i++) {
            if (selection[i] == MapartPalette.NONE) continue;
            for (Tone tone : staircase.tones) {
                rgb[next] = entries.get(i).tones()[tone.ordinal()];
                entryOf[next] = i;
                toneOf[next] = tone.ordinal();
                convert(rgb[next], labs[next]);
                next++;
            }
        }
        closest.defaultReturnValue(-1);
    }

    /** Returns null when no block is chosen or the work was cancelled. */
    public static Result convert(PixelImage source, List<MapartPalette.Entry> entries, int[] selection, Staircase staircase,
                                 Dithering dithering, boolean betterColors, BooleanSupplier cancelled) {
        MapartConverter converter = new MapartConverter(entries, selection, staircase, betterColors);
        if (converter.rgb.length == 0) return null;
        return converter.run(source, dithering, entries.size(), cancelled);
    }

    private Result run(PixelImage source, Dithering dithering, int entries, BooleanSupplier cancelled) {
        int width = source.width(), height = source.height();
        int[] data = new int[width * height * 3];
        for (int i = 0, at = 0; i < width * height; i++) {
            int pixel = source.pixel(i % width, i / width);
            data[at++] = pixel >> 16 & 0xFF;
            data[at++] = pixel >> 8 & 0xFF;
            data[at++] = pixel & 0xFF;
        }
        byte[] colors = new byte[width * height], tones = new byte[width * height];
        int[] counts = new int[entries], picture = new int[width * height];
        for (int y = 0; y < height; y++) {
            if (cancelled.getAsBoolean()) return null;
            for (int x = 0; x < width; x++) {
                int i = y * width + x, at = i * 3;
                int pixel = data[at] << 16 | data[at + 1] << 8 | data[at + 2];
                int chosen = dithering == Dithering.NONE || dithering.spreadsError() ? closest(pixel) : patterned(pixel, x, y, dithering.matrix);
                if (dithering.spreadsError()) spread(data, width, height, x, y, rgb[chosen], dithering);
                colors[i] = (byte) entryOf[chosen];
                tones[i] = (byte) toneOf[chosen];
                counts[entryOf[chosen]]++;
                picture[i] = 0xFF000000 | rgb[chosen];
            }
        }
        return new Result(width, height, colors, tones, counts, new PixelImage(width, height, picture));
    }

    private static void spread(int[] data, int width, int height, int x, int y, int color, Dithering dithering) {
        int at = (y * width + x) * 3;
        for (int channel = 0; channel < 3; channel++) {
            int error = data[at + channel] - (color >> 16 - channel * 8 & 0xFF);
            if (error == 0) continue;
            for (int row = 0; row < 3 && y + row < height; row++) {
                for (int column = row == 0 ? 3 : 0; column < 5; column++) {
                    int weight = dithering.matrix[row][column], targetX = x + column - 2;
                    if (weight == 0 || targetX < 0 || targetX >= width) continue;
                    int target = ((y + row) * width + targetX) * 3 + channel;
                    // Rounded after every step, like the pixels of a browser canvas.
                    double value = data[target] + error * ((double) weight / dithering.divisor);
                    data[target] = (int) Math.rint(Math.clamp(value, 0, 255));
                }
            }
        }
    }

    private int closest(int pixel) {
        int known = closest.get(pixel);
        if (known >= 0) return known;
        if (betterColors) convert(pixel, pixelLab);
        double shortest = FAR;
        int best = 0;
        for (int i = 0; i < rgb.length; i++) {
            double distance = betterColors ? distance(labs[i], pixelLab) : distance(rgb[i], pixel);
            if (distance < shortest) {
                shortest = distance;
                best = i;
            }
        }
        closest.put(pixel, best);
        return best;
    }

    /** Chooses between the two best colours by the position in the pattern. */
    private int patterned(int pixel, int x, int y, int[][] matrix) {
        int size = matrix.length;
        if (betterColors) convert(pixel, pixelLab);
        double first = FAR, second = FAR;
        int best = 0, other = 0;
        for (int i = 0; i < rgb.length; i++) {
            double distance = betterColors ? distance(labs[i], pixelLab) : distance(rgb[i], pixel);
            if (distance < first) {
                first = distance;
                best = i;
            }
            if (distance < second && best != i) {
                second = distance;
                other = i;
            }
        }
        // The second colour only helps when it lies on the other side of the wanted one.
        if (second != FAR && (betterColors ? distance(labs[best], labs[other]) : distance(rgb[best], rgb[other])) <= second) other = best;
        if (second == FAR) other = best;
        return first * (size * size + 1) / second > matrix[x % size][y % size] ? other : best;
    }

    private static double distance(int a, int b) {
        int red = (a >> 16) - (b >> 16), green = (a >> 8 & 0xFF) - (b >> 8 & 0xFF), blue = (a & 0xFF) - (b & 0xFF);
        return red * red + green * green + blue * blue;
    }

    private static double distance(double[] a, double[] b) {
        double l = a[0] - b[0], m = a[1] - b[1], n = a[2] - b[2];
        return l * l + m * m + n * n;
    }

    // ---- Colours as the eye sees them (L*a*b*) ---------------------------------------------------------------

    private static final double[] LINEAR = new double[256];

    static {
        for (int i = 0; i < 256; i++) {
            double value = i / 255.0;
            LINEAR[i] = value <= 0.04045 ? value / 12 : Math.pow((value + 0.055) / 1.055, 2.4);
        }
    }

    private static double curve(double value) {
        return value > 0.008856452 ? Math.pow(value, 1 / 3.0) : (903.2963 * value + 16) / 116;
    }

    private static void convert(int color, double[] lab) {
        double red = LINEAR[color >> 16 & 0xFF], green = LINEAR[color >> 8 & 0xFF], blue = LINEAR[color & 0xFF];
        double x = curve((0.43605202 * red + 0.3850816 * green + 0.14308742 * blue) / 0.964221);
        double y = curve(0.22249159 * red + 0.71688604 * green + 0.060621485 * blue);
        double z = curve((0.013929122 * red + 0.097097 * green + 0.7141855 * blue) / 0.825211);
        lab[0] = 2.55 * (116 * y - 16) + 0.5;
        lab[1] = 500 * (x - y) + 0.5;
        lab[2] = 200 * (y - z) + 0.5;
    }
}
