package com.icecheat.opmatica.client.image.webp;

import com.icecheat.opmatica.client.image.PixelImage;

import java.io.IOException;

/**
 * Reads WebP pictures, because Java cannot. Supports lossy and lossless files with transparency. Animations give
 * their first picture. Written after the WebP and VP8 specifications and Google's libwebp (see libwebp_bsd.txt).
 */
public final class WebpDecoder {

    public static boolean isWebp(byte[] file) {
        return file.length > 16 && tag(file, 0) == tag("RIFF") && tag(file, 8) == tag("WEBP");
    }

    public static PixelImage decode(byte[] file, long maxPixels) throws IOException {
        if (!isWebp(file)) throw new IOException("Not a WebP file");
        try {
            return decodeChunks(file, 12, file.length, maxPixels);
        } catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new IOException("Damaged WebP file", e);
        }
    }

    private static PixelImage decodeChunks(byte[] file, int start, int end, long maxPixels) throws IOException {
        int canvasWidth = 0, canvasHeight = 0;
        int alphaStart = -1, alphaEnd = -1;
        for (int at = start; at + 8 <= end; ) {
            int id = tag(file, at), size = number(file, at + 4, 4), data = at + 8;
            if (size < 0) throw new IOException("Damaged WebP file");
            int stop = (int) Math.min((long) data + size, end);
            if (id == tag("VP8X")) {
                canvasWidth = number(file, data + 4, 3) + 1;
                canvasHeight = number(file, data + 7, 3) + 1;
                check(canvasWidth, canvasHeight, maxPixels);
            } else if (id == tag("ALPH")) {
                alphaStart = data;
                alphaEnd = stop;
            } else if (id == tag("VP8 ")) {
                Vp8Decoder decoder = new Vp8Decoder(file, data, stop);
                check(decoder.width, decoder.height, maxPixels);
                int[] pixels = decoder.decode();
                if (alphaStart >= 0) applyAlpha(file, alphaStart, alphaEnd, decoder.width, decoder.height, pixels);
                return new PixelImage(decoder.width, decoder.height, pixels);
            } else if (id == tag("VP8L")) {
                Vp8lDecoder decoder = new Vp8lDecoder(file, data, stop);
                decoder.readHeader();
                check(decoder.width, decoder.height, maxPixels);
                int[] pixels = decoder.decode();
                if (!decoder.hasAlpha) for (int i = 0; i < pixels.length; i++) pixels[i] |= 0xFF000000;
                return new PixelImage(decoder.width, decoder.height, pixels);
            } else if (id == tag("ANMF")) {
                PixelImage frame = decodeChunks(file, data + 16, stop, maxPixels);
                int left = number(file, data, 3) * 2, top = number(file, data + 3, 3) * 2;
                if (canvasWidth == 0 || frame.width() == canvasWidth && frame.height() == canvasHeight) return frame;
                int[] canvas = new int[canvasWidth * canvasHeight];
                for (int y = 0; y < Math.min(frame.height(), canvasHeight - top); y++) {
                    for (int x = 0; x < Math.min(frame.width(), canvasWidth - left); x++) {
                        canvas[(y + top) * canvasWidth + x + left] = frame.pixel(x, y);
                    }
                }
                return new PixelImage(canvasWidth, canvasHeight, canvas);
            }
            long next = (long) data + size + (size & 1);
            if (next >= end) break;
            at = (int) next;
        }
        throw new IOException("WebP file without a picture");
    }

    private static void check(int width, int height, long maxPixels) throws IOException {
        if (width <= 0 || height <= 0 || (long) width * height > maxPixels) throw new IOException("Unusable size");
    }

    private static void applyAlpha(byte[] file, int start, int end, int width, int height, int[] pixels) throws IOException {
        int header = file[start] & 0xFF, compression = header & 3, filter = header >> 2 & 3;
        int[] alpha = new int[width * height];
        if (compression == 0) {
            for (int i = 0; i < alpha.length; i++) alpha[i] = file[start + 1 + i] & 0xFF;
        } else {
            int[] stored = new Vp8lDecoder(file, start + 1, end, width, height).decode();
            for (int i = 0; i < alpha.length; i++) alpha[i] = stored[i] >> 8 & 0xFF;
        }
        for (int y = 0, i = 0; y < height; y++) {
            for (int x = 0; x < width; x++, i++) {
                int left = x > 0 ? alpha[i - 1] : 0, top = y > 0 ? alpha[i - width] : 0;
                int guess = switch (filter) {
                    case 0 -> 0;
                    case 1 -> x > 0 ? left : top;
                    case 2 -> y > 0 ? top : left;
                    default -> x == 0 ? top : y == 0 ? left : Math.clamp(left + top - alpha[i - width - 1], 0, 255);
                };
                alpha[i] = alpha[i] + guess & 0xFF;
                pixels[i] = pixels[i] & 0xFFFFFF | alpha[i] << 24;
            }
        }
    }

    private static int tag(String name) { return name.charAt(0) | name.charAt(1) << 8 | name.charAt(2) << 16 | name.charAt(3) << 24; }
    private static int tag(byte[] file, int at) { return number(file, at, 4); }

    static int number(byte[] file, int at, int bytes) {
        int value = 0;
        for (int i = 0; i < bytes; i++) value |= (file[at + i] & 0xFF) << 8 * i;
        return value;
    }

    private WebpDecoder() {}
}
