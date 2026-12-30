package com.icecheat.opmatica.client.image.webp;

import java.io.IOException;
import java.util.Arrays;

/** Decodes the lossless WebP format. */
final class Vp8lDecoder {
    private static final int[] LENGTH_ORDER = {17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
    /** Distances to pixels close by: rows up in the high half, eight minus columns to the left in the low half. */
    private static final String NEAR = "1807171928062729161a262a38053739151b363a252b48044749141c353b464a242c58454b343c035759131d565a232d"
            + "444c555b333d68026769121e666a222e545c434d656b323e78017779535d111f646c424e767a212f757b313f636d525e00747c414f1020626e30737d"
            + "515f40727e616f50717f6070";

    private final byte[] data;
    private final int end;
    private int at;
    private long window;
    private int available;

    int width, height;
    boolean hasAlpha;

    Vp8lDecoder(byte[] data, int start, int end) {
        this.data = data;
        this.at = start;
        this.end = end;
    }

    /** For transparency data, which is stored without a header. */
    Vp8lDecoder(byte[] data, int start, int end, int width, int height) {
        this(data, start, end);
        this.width = width;
        this.height = height;
    }

    void readHeader() throws IOException {
        if (bits(8) != 0x2F) throw new IOException("Not a lossless WebP picture");
        width = bits(14) + 1;
        height = bits(14) + 1;
        hasAlpha = bits(1) == 1;
        if (bits(3) != 0) throw new IOException("Unknown version");
    }

    // ---- Bits and codes --------------------------------------------------------------------------------------

    private void fill() {
        while (available <= 48) {
            window |= (at < end ? data[at] & 0xFFL : 0) << available;
            // A damaged file must not run forever.
            if (at++ > end + 1024) throw new IndexOutOfBoundsException();
            available += 8;
        }
    }

    private int bits(int count) {
        if (count == 0) return 0;
        fill();
        int result = (int) (window & (1L << count) - 1);
        window >>>= count;
        available -= count;
        return result;
    }

    /** A prefix code. Short codes are looked up directly, longer ones are followed bit by bit. */
    private static final class Code {
        private static final int FAST = 9;
        /** Symbol and length for each start of the bit stream, or -1. */
        private final int[] fast = new int[1 << FAST];
        private final int[] sorted;
        private final int[] counts = new int[16];
        private final int single;

        Code(int[] lengths, int size) throws IOException {
            int used = 0, last = 0;
            for (int i = 0; i < size; i++) {
                if (lengths[i] == 0) continue;
                counts[lengths[i]]++;
                used++;
                last = i;
            }
            if (used == 0) throw new IOException("Empty code");
            sorted = new int[used];
            if (used == 1) {
                single = last;
                return;
            }
            single = -1;
            int[] offsets = new int[17], next = new int[17];
            int code = 0;
            for (int length = 1; length < 16; length++) {
                code = code + counts[length - 1] << 1;
                next[length] = code;
                offsets[length + 1] = offsets[length] + counts[length];
                if (code + counts[length] > 1 << length) throw new IOException("Damaged code");
            }
            Arrays.fill(fast, -1);
            for (int i = 0; i < size; i++) {
                int length = lengths[i];
                if (length == 0) continue;
                sorted[offsets[length]++] = i;
                int value = next[length]++;
                if (length > FAST) continue;
                int reversed = Integer.reverse(value) >>> 32 - length;
                for (int k = reversed; k < fast.length; k += 1 << length) fast[k] = i << 4 | length;
            }
        }
    }

    private int read(Code code) throws IOException {
        if (code.single >= 0) return code.single;
        fill();
        int entry = code.fast[(int) (window & (1 << Code.FAST) - 1)];
        if (entry >= 0) {
            window >>>= entry & 15;
            available -= entry & 15;
            return entry >> 4;
        }
        int value = 0, first = 0, index = 0;
        for (int length = 1; length < 16; length++) {
            value |= (int) (window >>> length - 1 & 1);
            int count = code.counts[length];
            if (value - count < first) {
                window >>>= length;
                available -= length;
                return code.sorted[index + value - first];
            }
            index += count;
            first = first + count << 1;
            value <<= 1;
        }
        throw new IOException("Damaged code");
    }

    private Code readCode(int size) throws IOException {
        int[] lengths = new int[Math.max(size, 256)];
        if (bits(1) == 1) {
            boolean two = bits(1) == 1;
            lengths[bits(bits(1) == 0 ? 1 : 8)] = 1;
            if (two) lengths[bits(8)] = 1;
        } else {
            int[] own = new int[19];
            int count = bits(4) + 4;
            for (int i = 0; i < count; i++) own[LENGTH_ORDER[i]] = bits(3);
            Code code = new Code(own, 19);
            int remaining = size;
            if (bits(1) == 1) remaining = 2 + bits(2 + 2 * bits(3));
            int previous = 8;
            for (int symbol = 0; symbol < size && remaining-- > 0; ) {
                int length = read(code);
                if (length < 16) {
                    lengths[symbol++] = length;
                    if (length != 0) previous = length;
                } else {
                    int repeat = length == 16 ? 3 + bits(2) : length == 17 ? 3 + bits(3) : 11 + bits(7);
                    if (symbol + repeat > size) throw new IOException("Damaged code");
                    Arrays.fill(lengths, symbol, symbol + repeat, length == 16 ? previous : 0);
                    symbol += repeat;
                }
            }
        }
        return new Code(lengths, size);
    }

    // ---- Picture ---------------------------------------------------------------------------------------------

    private record Transform(int type, int bits, int width, int[] data) {}

    private static int parts(int size, int bits) { return size + (1 << bits) - 1 >> bits; }

    int[] decode() throws IOException {
        Transform[] transforms = new Transform[4];
        int count = 0, seen = 0, stored = width;
        while (bits(1) == 1) {
            int type = bits(2);
            if ((seen & 1 << type) != 0) throw new IOException("Repeated transform");
            seen |= 1 << type;
            if (type == 2) {
                transforms[count++] = new Transform(type, 0, stored, null);
            } else if (type == 3) {
                int colors = bits(8) + 1;
                int packing = colors > 16 ? 0 : colors > 4 ? 1 : colors > 2 ? 2 : 3;
                int[] palette = readImage(colors, 1, false);
                for (int i = 1; i < colors; i++) palette[i] = addPixels(palette[i], palette[i - 1]);
                transforms[count++] = new Transform(type, packing, stored, palette);
                stored = parts(stored, packing);
            } else {
                int size = bits(3) + 2;
                transforms[count++] = new Transform(type, size, stored, readImage(parts(stored, size), parts(height, size), false));
            }
        }
        int[] pixels = readImage(stored, height, true);
        while (count-- > 0) pixels = undo(transforms[count], pixels);
        return pixels;
    }

    private int[] readImage(int w, int h, boolean main) throws IOException {
        int cacheBits = bits(1) == 1 ? bits(4) : 0;
        if (cacheBits > 11) throw new IOException("Damaged cache");
        int groupBits = 0, groups = 1;
        int[] groupOf = null;
        if (main && bits(1) == 1) {
            groupBits = bits(3) + 2;
            groupOf = readImage(parts(w, groupBits), parts(h, groupBits), false);
            for (int i = 0; i < groupOf.length; i++) {
                groupOf[i] = groupOf[i] >> 8 & 0xFFFF;
                groups = Math.max(groups, groupOf[i] + 1);
            }
        }
        int cacheSize = cacheBits == 0 ? 0 : 1 << cacheBits;
        Code[][] codes = new Code[groups][5];
        for (Code[] group : codes) {
            group[0] = readCode(256 + 24 + cacheSize);
            for (int i = 1; i < 4; i++) group[i] = readCode(256);
            group[4] = readCode(40);
        }

        int[] pixels = new int[w * h];
        int[] cache = new int[cacheSize];
        int groupWidth = parts(w, groupBits), cached = 0;
        for (int position = 0; position < pixels.length; ) {
            int x = position % w, y = position / w;
            Code[] group = groupOf == null ? codes[0] : codes[groupOf[(y >> groupBits) * groupWidth + (x >> groupBits)]];
            int symbol = read(group[0]);
            if (symbol < 256) {
                int red = read(group[1]), blue = read(group[2]), alpha = read(group[3]);
                pixels[position++] = alpha << 24 | red << 16 | symbol << 8 | blue;
            } else if (symbol < 280) {
                int length = readLength(symbol - 256), code = readLength(read(group[4])), distance;
                if (code > 120) {
                    distance = code - 120;
                } else {
                    int near = Integer.parseInt(NEAR, code * 2 - 2, code * 2, 16);
                    distance = Math.max(1, (near >> 4) * w + 8 - (near & 15));
                }
                if (distance > position || length > pixels.length - position) throw new IOException("Damaged picture");
                for (int i = 0; i < length; i++, position++) pixels[position] = pixels[position - distance];
            } else {
                // The cache is only brought up to date when it is used.
                for (; cached < position; cached++) store(cache, cacheBits, pixels[cached]);
                pixels[position++] = cache[symbol - 280];
            }
        }
        return pixels;
    }

    private static void store(int[] cache, int bits, int color) { cache[color * 0x1E35A7BD >>> 32 - bits] = color; }

    private int readLength(int symbol) {
        if (symbol < 4) return symbol + 1;
        int extra = symbol - 2 >> 1;
        return (2 + (symbol & 1) << extra) + bits(extra) + 1;
    }

    // ---- Transforms ------------------------------------------------------------------------------------------

    private static int addPixels(int a, int b) {
        return (a & 0xFF00FF00) + (b & 0xFF00FF00) & 0xFF00FF00 | (a & 0x00FF00FF) + (b & 0x00FF00FF) & 0x00FF00FF;
    }

    private int[] undo(Transform transform, int[] pixels) {
        int w = transform.width(), bits = transform.bits();
        switch (transform.type()) {
            case 0 -> {
                int blocks = parts(w, bits);
                for (int i = 0; i < pixels.length; i++) {
                    int x = i % w, y = i / w;
                    int guess = i == 0 ? 0xFF000000 : y == 0 ? pixels[i - 1] : x == 0 ? pixels[i - w]
                            : predict(transform.data()[(y >> bits) * blocks + (x >> bits)] >> 8 & 15, pixels[i - 1], pixels[i - w],
                            pixels[i - w - 1], pixels[i - w + 1]);
                    pixels[i] = addPixels(pixels[i], guess);
                }
            }
            case 1 -> {
                int blocks = parts(w, bits);
                for (int i = 0; i < pixels.length; i++) {
                    int m = transform.data()[(i / w >> bits) * blocks + (i % w >> bits)], color = pixels[i];
                    byte green = (byte) (color >> 8);
                    int red = (color >> 16) + ((byte) m * green >> 5) & 0xFF;
                    int blue = color + ((byte) (m >> 8) * green >> 5) + ((byte) (m >> 16) * (byte) red >> 5) & 0xFF;
                    pixels[i] = color & 0xFF00FF00 | red << 16 | blue;
                }
            }
            case 2 -> {
                for (int i = 0; i < pixels.length; i++) {
                    int color = pixels[i], green = color >> 8 & 0xFF;
                    pixels[i] = color & 0xFF00FF00 | (color & 0x00FF00FF) + (green << 16 | green) & 0x00FF00FF;
                }
            }
            default -> {
                int[] palette = transform.data(), result = new int[w * height];
                int packed = parts(w, bits), size = 8 >> bits, mask = (1 << size) - 1;
                for (int i = 0; i < result.length; i++) {
                    int x = i % w, index = pixels[i / w * packed + (x >> bits)] >> 8 >> (x & (1 << bits) - 1) * size & mask;
                    result[i] = index < palette.length ? palette[index] : 0;
                }
                return result;
            }
        }
        return pixels;
    }

    private static int half(int a, int b) { return ((a ^ b) >>> 1 & 0x7F7F7F7F) + (a & b); }

    private static int predict(int mode, int left, int top, int corner, int right) {
        return switch (mode) {
            case 1 -> left;
            case 2 -> top;
            case 3 -> right;
            case 4 -> corner;
            case 5 -> half(half(left, right), top);
            case 6 -> half(left, corner);
            case 7 -> half(left, top);
            case 8 -> half(corner, top);
            case 9 -> half(top, right);
            case 10 -> half(half(left, corner), half(top, right));
            case 11 -> {
                int difference = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int c = corner >>> shift & 0xFF;
                    difference += Math.abs((left >>> shift & 0xFF) - c) - Math.abs((top >>> shift & 0xFF) - c);
                }
                yield difference <= 0 ? top : left;
            }
            case 12 -> {
                int result = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int value = (left >>> shift & 0xFF) + (top >>> shift & 0xFF) - (corner >>> shift & 0xFF);
                    result |= Math.clamp(value, 0, 255) << shift;
                }
                yield result;
            }
            case 13 -> {
                int average = half(left, top), result = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int a = average >>> shift & 0xFF;
                    result |= Math.clamp(a + (a - (corner >>> shift & 0xFF)) / 2, 0, 255) << shift;
                }
                yield result;
            }
            default -> 0xFF000000;
        };
    }
}
