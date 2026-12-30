package com.icecheat.opmatica.client.image;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Makes pictures small enough to send them. Hidden data such as the place of a photo is not part of the result. */
public final class ImageEncoder {
    private static final float[] QUALITIES = {0.9F, 0.8F, 0.65F, 0.5F};
    private static final int SMALLEST_SIDE = 200;

    /** @param jpeg false for a PNG file */
    public record Encoded(byte[] data, boolean jpeg) {}

    /** Keeps the picture exact as PNG when that fits, otherwise uses JPEG and at last fewer pixels. */
    public static Encoded encode(PixelImage source, int longestSide, int maxBytes) throws IOException {
        for (int side = longestSide; side >= SMALLEST_SIDE; side = side * 3 / 4) {
            PixelImage image = ImageTools.thumbnail(source, side);
            byte[] png = write(image, "png", 0);
            if (png.length <= maxBytes) return new Encoded(png, false);
            for (float quality : QUALITIES) {
                byte[] jpeg = write(image, "jpeg", quality);
                if (jpeg.length <= maxBytes) return new Encoded(jpeg, true);
            }
        }
        throw new IOException("The picture cannot be made small enough");
    }

    /** The exact picture. */
    public static byte[] png(PixelImage image) throws IOException { return write(image, "png", 0); }

    private static byte[] write(PixelImage image, String format, float quality) throws IOException {
        boolean jpeg = quality > 0;
        int width = image.width(), height = image.height();
        BufferedImage picture = new BufferedImage(width, height, jpeg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) picture.setRGB(x, y, jpeg ? onWhite(image.pixel(x, y)) : image.pixel(x, y));
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(result)) {
            ImageWriteParam settings = writer.getDefaultWriteParam();
            if (jpeg) {
                settings.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                settings.setCompressionQuality(quality);
            }
            writer.setOutput(out);
            writer.write(null, new IIOImage(picture, null, null), settings);
        } finally {
            writer.dispose();
        }
        return result.toByteArray();
    }

    private static int onWhite(int color) {
        int alpha = color >>> 24, result = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            result = result << 8 | ((color >> shift & 0xFF) * alpha + 255 * (255 - alpha)) / 255;
        }
        return result;
    }

    private ImageEncoder() {}
}
