package com.icecheat.opmatica.client.image;

import com.icecheat.opmatica.client.image.webp.WebpDecoder;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Reads PNG, JPEG and WebP files. */
public final class ImageLoader {
    public static final List<String> EXTENSIONS = List.of(".png", ".jpg", ".jpeg", ".webp");
    private static final long MAX_FILE_SIZE = 200L << 20;
    private static final long MAX_PIXELS = 64_000_000;

    /** The picture has more pixels than this mod is willing to load. */
    public static final class TooBigException extends IOException {
        TooBigException() { super("Too many pixels"); }
    }

    public static boolean isImage(Path file) {
        String name = file.getFileName() == null ? "" : file.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXTENSIONS.stream().anyMatch(name::endsWith);
    }

    public static PixelImage read(Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_SIZE) throw new TooBigException();
        return decode(Files.readAllBytes(file), MAX_PIXELS);
    }

    /** @param maxPixels pictures with more pixels are refused before they need any memory */
    public static PixelImage decode(byte[] data, long maxPixels) throws IOException {
        if (WebpDecoder.isWebp(data)) return WebpDecoder.decode(data, maxPixels);
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IOException("Not a picture");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > maxPixels) throw new TooBigException();
                BufferedImage image = reader.read(0);
                boolean jpeg = number(data, 0, 2, true) == 0xFFD8;
                // Java mixes up the colours of pictures for printing.
                if (jpeg && image.getColorModel().getNumComponents() == 4) throw new IOException("CMYK is not supported");
                return turn(pixels(image), jpeg ? orientation(data) : 1);
            } catch (RuntimeException e) {
                throw new IOException("Damaged picture", e);
            } finally {
                reader.dispose();
            }
        }
    }

    private static PixelImage pixels(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = new int[width * height];
        if (image.getColorModel().getNumColorComponents() == 1 && !(image.getColorModel() instanceof IndexColorModel)) {
            // Java treats grey values as linear light and would brighten the picture.
            Raster raster = image.getRaster();
            int bands = raster.getNumBands(), shift = image.getColorModel().getComponentSize(0) - 8;
            int[] row = new int[width * bands];
            for (int y = 0; y < height; y++) {
                raster.getPixels(0, y, width, 1, row);
                for (int x = 0; x < width; x++) {
                    int grey = row[x * bands] >> shift, alpha = bands > 1 ? row[x * bands + 1] >> shift : 255;
                    pixels[y * width + x] = alpha << 24 | grey << 16 | grey << 8 | grey;
                }
            }
        } else {
            image.getRGB(0, 0, width, height, pixels, 0, width);
        }
        return new PixelImage(width, height, pixels);
    }

    // ---- Orientation of photos (Exif) ------------------------------------------------------------------------

    /** Number from 1 to 8 that says how the camera was held. */
    private static int orientation(byte[] jpeg) {
        for (int at = 2; at + 4 < jpeg.length; ) {
            int marker = number(jpeg, at, 2, true), size = number(jpeg, at + 2, 2, true);
            if (marker >> 8 != 0xFF || marker == 0xFFDA) return 1;
            if (marker == 0xFFE1 && at + 10 < jpeg.length && number(jpeg, at + 4, 4, true) == 0x45786966) {
                return orientation(jpeg, at + 10, Math.min(jpeg.length, at + 2 + size));
            }
            at += 2 + size;
        }
        return 1;
    }

    private static int orientation(byte[] data, int start, int end) {
        if (start + 8 > end) return 1;
        boolean big = data[start] == 'M';
        long directory = start + (number(data, start + 4, 4, big) & 0xFFFFFFFFL);
        if (directory + 2 > end) return 1;
        int count = number(data, (int) directory, 2, big);
        for (int i = 0; i < count; i++) {
            int entry = (int) directory + 2 + i * 12;
            if (entry + 12 > end) return 1;
            if (number(data, entry, 2, big) == 0x0112) return number(data, entry + 8, 2, big);
        }
        return 1;
    }

    private static int number(byte[] data, int at, int bytes, boolean big) {
        int value = 0;
        for (int i = 0; i < bytes; i++) value |= (data[at + i] & 0xFF) << 8 * (big ? bytes - 1 - i : i);
        return value;
    }

    private static PixelImage turn(PixelImage image, int orientation) {
        if (orientation <= 1 || orientation > 8) return image;
        boolean swapped = orientation >= 5;
        int w = image.width(), h = image.height();
        int width = swapped ? h : w, height = swapped ? w : h;
        int[] pixels = new int[w * h];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int fromX = switch (orientation) {
                    case 2, 3 -> w - 1 - x;
                    case 4 -> x;
                    case 5, 6 -> y;
                    default -> w - 1 - y;
                };
                int fromY = switch (orientation) {
                    case 2 -> y;
                    case 3, 4 -> h - 1 - y;
                    case 5, 8 -> x;
                    default -> h - 1 - x;
                };
                pixels[y * width + x] = image.pixel(fromX, fromY);
            }
        }
        return new PixelImage(width, height, pixels);
    }

    private ImageLoader() {}
}
