package com.icecheat.opmatica.client.palette;

import com.icecheat.opmatica.client.image.PixelImage;
import net.minecraft.block.Block;

/**
 * A full block and what its sides look like from a distance.
 *
 * @param changes     falls down, melts or gets another colour with time
 * @param seeThrough  glass, leaves and the like
 * @param special     does something, or has a pattern of its own
 * @param overgrown   has grass or something like it on top, so that its sides have two colours
 */
public record PaletteBlock(Block block, Face wall, Face floor, boolean changes, boolean seeThrough, boolean special, boolean overgrown) {
    /**
     * One side of a block.
     *
     * @param rough how much the pixels differ from each other. Two blocks of the same colour do not fit when only one is calm.
     */
    public record Face(PixelImage picture, Tone tone, float rough) {
        static Face of(PixelImage picture) {
            int width = picture.width(), count = width * picture.height();
            float red = 0, green = 0, blue = 0, weight = 0;
            for (int i = 0; i < count; i++) {
                int color = picture.pixel(i % width, i / width);
                float alpha = (color >>> 24) / 255F;
                red += Tone.linear(color >> 16 & 0xFF) * alpha;
                green += Tone.linear(color >> 8 & 0xFF) * alpha;
                blue += Tone.linear(color & 0xFF) * alpha;
                weight += alpha;
            }
            if (weight == 0) return new Face(picture, new Tone(1, 0, 0), 0);
            Tone tone = Tone.ofLinear(red / weight, green / weight, blue / weight);
            float rough = 0;
            for (int i = 0; i < count; i++) {
                int color = picture.pixel(i % width, i / width);
                rough += tone.distance(Tone.of(color)) * (color >>> 24) / 255F;
            }
            return new Face(picture, tone, rough / weight);
        }

        boolean looksLike(Face other) {
            if (picture.width() != other.picture.width() || picture.height() != other.picture.height()) return false;
            for (int y = 0; y < picture.height(); y++) {
                for (int x = 0; x < picture.width(); x++) {
                    if (picture.pixel(x, y) != other.picture.pixel(x, y)) return false;
                }
            }
            return true;
        }
    }

    public Face face(boolean onFloor) { return onFloor ? floor : wall; }
    public String name() { return block.getName().getString(); }

    boolean looksLike(PaletteBlock other) {
        // Comparing the average first spares nearly all comparisons of pixels.
        return wall.tone.equals(other.wall.tone) && floor.tone.equals(other.floor.tone)
                && wall.looksLike(other.wall) && floor.looksLike(other.floor);
    }
}
