package com.icecheat.opmatica.client.image.webp;

import java.io.IOException;

/** Decodes one key frame of the VP8 video format, which is what a lossy WebP picture consists of. */
final class Vp8Decoder {
    private static final int B_DC = 0, B_TM = 1, B_VE = 2, B_HE = 3, B_RD = 4, B_VR = 5, B_LD = 6, B_VL = 7, B_HD = 8, B_HU = 9;
    /** Modes of whole blocks use the numbers of the matching small ones, as the format compares them. */
    private static final int DC = B_DC, TM = B_TM, V = B_VE, H = B_HE;
    private static final int[] ZIGZAG = {0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15};
    private static final int[] BANDS = {0, 1, 2, 3, 6, 4, 5, 6, 6, 6, 6, 6, 6, 6, 6, 7, 0};
    private static final int[][] LARGE = {{173, 148, 140}, {176, 155, 140, 135}, {180, 157, 141, 134, 130},
            {254, 254, 243, 230, 196, 177, 153, 140, 133, 130, 129}};

    /** Arithmetic decoder. Reading behind the end gives zeros, like in other decoders. */
    private static final class Bits {
        private final byte[] data;
        private final int end;
        private int at, value, range = 255, count;

        Bits(byte[] data, int start, int end) {
            this.data = data;
            this.at = start;
            this.end = Math.min(end, data.length);
            value = next() << 8 | next();
        }

        private int next() { return at < end ? data[at++] & 0xFF : 0; }

        int bit(int probability) {
            int split = 1 + ((range - 1) * probability >> 8);
            int bigSplit = split << 8;
            int result;
            if (value >= bigSplit) {
                result = 1;
                range -= split;
                value -= bigSplit;
            } else {
                result = 0;
                range = split;
            }
            while (range < 128) {
                value <<= 1;
                range <<= 1;
                if (++count == 8) {
                    count = 0;
                    value |= next();
                }
            }
            return result;
        }

        boolean flag() { return bit(128) == 1; }

        int number(int bits) {
            int result = 0;
            while (bits-- > 0) result = result << 1 | bit(128);
            return result;
        }

        int signed(int bits) {
            int result = number(bits);
            return flag() ? -result : result;
        }

        int optional(int bits) { return flag() ? signed(bits) : 0; }
    }

    /** One colour channel with a border of one pixel above and to the left and a few on the right. */
    private static final class Plane {
        final int stride;
        final byte[] data;

        Plane(int width, int height) {
            stride = width + 5;
            data = new byte[stride * (height + 1)];
            java.util.Arrays.fill(data, 0, stride, (byte) 127);
            for (int y = 1; y <= height; y++) data[y * stride] = (byte) 129;
        }

        int at(int x, int y) { return (y + 1) * stride + x + 1; }
        int get(int x, int y) { return data[at(x, y)] & 0xFF; }
    }

    final int width, height;
    private final int columns, rows;
    private final Bits header;
    private final Bits[] partitions;

    private boolean segments, updateMap;
    private boolean absolute = true;
    private final int[] segmentQuantizer = new int[4], segmentFilter = new int[4], segmentProbabilities = {255, 255, 255};
    private final boolean simpleFilter;
    private final int filterLevel, sharpness, filterDeltaIntra, filterDeltaSmall;
    /** Factors per segment: luma, second order luma and chroma, each for the first and for all other values. */
    private final int[][] factors = new int[4][];
    private final int[] probabilities = new int[Vp8Tables.COEFFICIENTS.length];
    private final boolean useSkip;
    private final int skipProbability;

    private final Plane luma, blue, red;
    private final short[] coefficients = new short[400];

    Vp8Decoder(byte[] data, int start, int end) throws IOException {
        int bits = WebpDecoder.number(data, start, 3);
        if ((bits & 1) != 0 || data[start + 3] != (byte) 0x9D || data[start + 4] != 1 || data[start + 5] != 0x2A) {
            throw new IOException("Not a VP8 key frame");
        }
        width = WebpDecoder.number(data, start + 6, 2) & 0x3FFF;
        height = WebpDecoder.number(data, start + 8, 2) & 0x3FFF;
        columns = width + 15 >> 4;
        rows = height + 15 >> 4;
        int first = start + 10, second = Math.min(first + (bits >>> 5), end);
        header = new Bits(data, first, second);
        header.number(2);

        segments = header.flag();
        if (segments) {
            updateMap = header.flag();
            if (header.flag()) {
                absolute = header.flag();
                for (int i = 0; i < 4; i++) segmentQuantizer[i] = header.optional(7);
                for (int i = 0; i < 4; i++) segmentFilter[i] = header.optional(6);
            }
            if (updateMap) {
                for (int i = 0; i < 3; i++) segmentProbabilities[i] = header.flag() ? header.number(8) : 255;
            }
        }
        simpleFilter = header.flag();
        filterLevel = header.number(6);
        sharpness = header.number(3);
        int intra = 0, small = 0;
        if (header.flag() && header.flag()) {
            for (int i = 0; i < 8; i++) {
                int delta = header.optional(6);
                if (i == 0) intra = delta;
                if (i == 4) small = delta;
            }
        }
        filterDeltaIntra = intra;
        filterDeltaSmall = small;

        partitions = new Bits[1 << header.number(2)];
        int at = second + 3 * (partitions.length - 1);
        for (int i = 0; i < partitions.length; i++) {
            int stop = i == partitions.length - 1 ? end : Math.min(end, at + WebpDecoder.number(data, second + 3 * i, 3));
            partitions[i] = new Bits(data, at, stop);
            at = stop;
        }

        readFactors();
        header.flag();
        for (int i = 0; i < probabilities.length; i++) {
            probabilities[i] = header.bit(Vp8Tables.COEFFICIENT_UPDATES[i]) == 1 ? header.number(8) : Vp8Tables.COEFFICIENTS[i];
        }
        useSkip = header.flag();
        skipProbability = useSkip ? header.number(8) : 0;
        luma = new Plane(columns * 16, rows * 16);
        blue = new Plane(columns * 8, rows * 8);
        red = new Plane(columns * 8, rows * 8);
    }

    private void readFactors() {
        int base = header.number(7);
        int lumaDc = header.optional(4), secondDc = header.optional(4), secondAc = header.optional(4);
        int chromaDc = header.optional(4), chromaAc = header.optional(4);
        for (int i = 0; i < 4; i++) {
            int q = !segments ? base : absolute ? segmentQuantizer[i] : base + segmentQuantizer[i];
            factors[i] = new int[]{Vp8Tables.DC[Math.clamp(q + lumaDc, 0, 127)], Vp8Tables.AC[Math.clamp(q, 0, 127)],
                    Vp8Tables.DC[Math.clamp(q + secondDc, 0, 127)] * 2,
                    Math.max(8, Vp8Tables.AC[Math.clamp(q + secondAc, 0, 127)] * 155 / 100),
                    Vp8Tables.DC[Math.clamp(q + chromaDc, 0, 117)], Vp8Tables.AC[Math.clamp(q + chromaAc, 0, 127)]};
        }
    }

    int[] decode() {
        int[] topModes = new int[columns * 4], leftModes = new int[4];
        // For every block column: 4 luma, 2 blue, 2 red and 1 second order flag whether values were present.
        boolean[] topFilled = new boolean[columns * 9], leftFilled = new boolean[9];
        int[] filter = new int[columns * rows];
        int[] modes = new int[16];
        for (int row = 0; row < rows; row++) {
            java.util.Arrays.fill(leftModes, B_DC);
            java.util.Arrays.fill(leftFilled, false);
            Bits tokens = partitions[row & partitions.length - 1];
            for (int column = 0; column < columns; column++) {
                int segment = !updateMap ? 0 : header.bit(segmentProbabilities[0]) == 0 ? header.bit(segmentProbabilities[1])
                        : 2 + header.bit(segmentProbabilities[2]);
                boolean skip = useSkip && header.bit(skipProbability) == 1;
                boolean small = header.bit(145) == 0;
                int mode = -1;
                if (small) {
                    readSmallModes(modes, topModes, leftModes, column * 4);
                } else {
                    mode = header.bit(156) == 1 ? (header.bit(128) == 1 ? TM : H) : header.bit(163) == 1 ? V : DC;
                    java.util.Arrays.fill(topModes, column * 4, column * 4 + 4, mode);
                    java.util.Arrays.fill(leftModes, mode);
                }
                int chromaMode = header.bit(142) == 0 ? DC : header.bit(114) == 0 ? V : header.bit(183) == 1 ? TM : H;

                java.util.Arrays.fill(coefficients, (short) 0);
                boolean filled = false;
                if (skip) {
                    for (int i = 0; i < (small ? 8 : 9); i++) topFilled[column * 9 + i] = leftFilled[i] = false;
                } else {
                    readCoefficients(tokens, topFilled, column * 9, leftFilled, factors[segment], small);
                    for (int i = 0; i < 384 && !filled; i++) filled = coefficients[i] != 0;
                }
                predictLuma(column, row, small, mode, modes);
                predictBlock(blue, column * 8, row * 8, 8, chromaMode, column > 0, row > 0);
                predictBlock(red, column * 8, row * 8, 8, chromaMode, column > 0, row > 0);
                for (int i = 0; i < 4; i++) {
                    addResidual(blue, column * 8 + (i & 1) * 4, row * 8 + (i >> 1) * 4, 256 + i * 16);
                    addResidual(red, column * 8 + (i & 1) * 4, row * 8 + (i >> 1) * 4, 320 + i * 16);
                }
                filter[row * columns + column] = filterOf(segment, small) << 1 | (small || filled ? 1 : 0);
            }
        }
        if (filterLevel > 0) {
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) smooth(column, row, filter[row * columns + column]);
            }
        }
        return toColors();
    }

    private void readSmallModes(int[] modes, int[] top, int[] left, int column) {
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int p = (top[column + x] * 10 + left[y]) * 9;
                int[] t = Vp8Tables.MODES;
                int mode = header.bit(t[p]) == 0 ? B_DC : header.bit(t[p + 1]) == 0 ? B_TM : header.bit(t[p + 2]) == 0 ? B_VE
                        : header.bit(t[p + 3]) == 0
                        ? header.bit(t[p + 4]) == 0 ? B_HE : header.bit(t[p + 5]) == 0 ? B_RD : B_VR
                        : header.bit(t[p + 6]) == 0 ? B_LD : header.bit(t[p + 7]) == 0 ? B_VL : header.bit(t[p + 8]) == 0 ? B_HD : B_HU;
                modes[y * 4 + x] = top[column + x] = left[y] = mode;
            }
        }
    }

    // ---- Coefficients ----------------------------------------------------------------------------------------

    private void readCoefficients(Bits bits, boolean[] top, int at, boolean[] left, int[] factor, boolean small) {
        int first = 0, type = 3;
        if (!small) {
            // The average values of all 16 blocks are stored as a block of their own.
            int count = readBlock(bits, 1, (top[at + 8] ? 1 : 0) + (left[8] ? 1 : 0), factor[2], factor[3], 0, 384);
            top[at + 8] = left[8] = count > 0;
            spreadAverages(count > 1);
            first = 1;
            type = 0;
        }
        for (int i = 0; i < 24; i++) {
            boolean isLuma = i < 16;
            int x, y;
            if (isLuma) {
                x = i & 3;
                y = i >> 2;
            } else {
                int channel = (i - 16) / 4 * 2 + 4;
                x = channel + (i & 1);
                y = channel + (i >> 1 & 1);
            }
            int context = (top[at + x] ? 1 : 0) + (left[y] ? 1 : 0);
            int count = isLuma ? readBlock(bits, type, context, factor[0], factor[1], first, i * 16)
                    : readBlock(bits, 2, context, factor[4], factor[5], 0, i * 16);
            top[at + x] = left[y] = count > (isLuma ? first : 0);
        }
    }

    /** Returns the position behind the last value that is not zero. */
    private int readBlock(Bits bits, int type, int context, int dc, int ac, int n, int target) {
        int p = probability(type, n, context);
        for (; n < 16; n++) {
            if (bits.bit(probabilities[p]) == 0) return n;
            while (bits.bit(probabilities[p + 1]) == 0) {
                if (++n == 16) return 16;
                p = probability(type, n, 0);
            }
            int value;
            if (bits.bit(probabilities[p + 2]) == 0) {
                value = 1;
                p = probability(type, n + 1, 1);
            } else {
                value = readLarge(bits, p);
                p = probability(type, n + 1, 2);
            }
            if (bits.bit(128) == 1) value = -value;
            coefficients[target + ZIGZAG[n]] = (short) (value * (n > 0 ? ac : dc));
        }
        return 16;
    }

    private static int probability(int type, int n, int context) { return ((type * 8 + BANDS[n]) * 3 + context) * 11; }

    private int readLarge(Bits bits, int p) {
        int[] t = probabilities;
        if (bits.bit(t[p + 3]) == 0) return bits.bit(t[p + 4]) == 0 ? 2 : 3 + bits.bit(t[p + 5]);
        if (bits.bit(t[p + 6]) == 0) {
            if (bits.bit(t[p + 7]) == 0) return 5 + bits.bit(159);
            int value = 7 + 2 * bits.bit(165);
            return value + bits.bit(145);
        }
        int high = bits.bit(t[p + 8]), category = 2 * high + bits.bit(t[p + 9 + high]);
        int value = 0;
        for (int chance : LARGE[category]) value = value * 2 + bits.bit(chance);
        return value + 3 + (8 << category);
    }

    private void spreadAverages(boolean full) {
        short[] c = coefficients;
        int in = 384;
        if (!full) {
            short value = (short) (c[in] + 3 >> 3);
            for (int i = 0; i < 16; i++) c[i * 16] = value;
            return;
        }
        int[] t = new int[16];
        for (int i = 0; i < 4; i++) {
            int a0 = c[in + i] + c[in + 12 + i], a1 = c[in + 4 + i] + c[in + 8 + i];
            int a2 = c[in + 4 + i] - c[in + 8 + i], a3 = c[in + i] - c[in + 12 + i];
            t[i] = a0 + a1;
            t[8 + i] = a0 - a1;
            t[4 + i] = a3 + a2;
            t[12 + i] = a3 - a2;
        }
        for (int i = 0; i < 4; i++) {
            int start = t[i * 4] + 3;
            int a0 = start + t[3 + i * 4], a1 = t[1 + i * 4] + t[2 + i * 4], a2 = t[1 + i * 4] - t[2 + i * 4], a3 = start - t[3 + i * 4];
            c[i * 64] = (short) (a0 + a1 >> 3);
            c[i * 64 + 16] = (short) (a3 + a2 >> 3);
            c[i * 64 + 32] = (short) (a0 - a1 >> 3);
            c[i * 64 + 48] = (short) (a3 - a2 >> 3);
        }
    }

    private static int mul1(int value) { return (value * 20091 >> 16) + value; }
    private static int mul2(int value) { return value * 35468 >> 16; }

    private void addResidual(Plane plane, int x, int y, int in) {
        short[] c = coefficients;
        boolean empty = true;
        for (int i = 0; i < 16 && empty; i++) empty = c[in + i] == 0;
        if (empty) return;
        int[] t = new int[16];
        for (int i = 0; i < 4; i++) {
            int a = c[in + i] + c[in + 8 + i], b = c[in + i] - c[in + 8 + i];
            int e = mul2(c[in + 4 + i]) - mul1(c[in + 12 + i]), d = mul1(c[in + 4 + i]) + mul2(c[in + 12 + i]);
            t[i * 4] = a + d;
            t[i * 4 + 1] = b + e;
            t[i * 4 + 2] = b - e;
            t[i * 4 + 3] = a - d;
        }
        for (int i = 0; i < 4; i++) {
            int start = t[i] + 4;
            int a = start + t[8 + i], b = start - t[8 + i];
            int e = mul2(t[4 + i]) - mul1(t[12 + i]), d = mul1(t[4 + i]) + mul2(t[12 + i]);
            int at = plane.at(x, y + i);
            add(plane.data, at, a + d);
            add(plane.data, at + 1, b + e);
            add(plane.data, at + 2, b - e);
            add(plane.data, at + 3, a - d);
        }
    }

    private static void add(byte[] data, int at, int value) { data[at] = clip((data[at] & 0xFF) + (value >> 3)); }
    private static byte clip(int value) { return (byte) Math.clamp(value, 0, 255); }

    // ---- Prediction ------------------------------------------------------------------------------------------

    private void predictLuma(int column, int row, boolean small, int mode, int[] modes) {
        int left = column * 16, top = row * 16;
        if (!small) {
            predictBlock(luma, left, top, 16, mode, column > 0, row > 0);
            for (int i = 0; i < 16; i++) addResidual(luma, left + (i & 3) * 4, top + (i >> 2) * 4, i * 16);
            return;
        }
        // The pixels above on the right come from the row above the whole block for all four rows.
        int[] corner = new int[4];
        for (int i = 0; i < 4; i++) {
            corner[i] = row > 0 && column == columns - 1 ? luma.get(left + 15, top - 1) : luma.get(left + 16 + i, top - 1);
        }
        int[] e = new int[13];
        for (int i = 0; i < 16; i++) {
            int x = left + (i & 3) * 4, y = top + (i >> 2) * 4;
            // The edge runs from the bottom left over the corner to the top right.
            for (int k = 0; k < 4; k++) e[k] = luma.get(x - 1, y + 3 - k);
            for (int k = 0; k < 5; k++) e[4 + k] = luma.get(x - 1 + k, y - 1);
            for (int k = 0; k < 4; k++) e[9 + k] = (i & 3) == 3 ? corner[k] : luma.get(x + 4 + k, y - 1);
            predictSmall(x, y, modes[i], e);
            addResidual(luma, x, y, i * 16);
        }
    }

    private static int avg(int[] e, int i) { return e[i - 1] + 2 * e[i] + e[i + 1] + 2 >> 2; }
    private static int avg2(int[] e, int i) { return e[i] + e[i + 1] + 1 >> 1; }

    private void predictSmall(int left, int top, int mode, int[] e) {
        int sum = 4;
        if (mode == B_DC) for (int i = 0; i < 4; i++) sum += e[i] + e[5 + i];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int value = switch (mode) {
                    case B_DC -> sum >> 3;
                    case B_TM -> Math.clamp(e[3 - y] + e[5 + x] - e[4], 0, 255);
                    case B_VE -> avg(e, 5 + x);
                    case B_HE -> y == 3 ? e[1] + 3 * e[0] + 2 >> 2 : avg(e, 3 - y);
                    case B_RD -> avg(e, 4 + x - y);
                    case B_LD -> x + y == 6 ? e[11] + 3 * e[12] + 2 >> 2 : avg(e, 6 + x + y);
                    case B_VR -> {
                        int k = 2 * x - y;
                        yield k >= 0 ? (k & 1) == 0 ? avg2(e, 4 + k / 2) : avg(e, 5 + k / 2) : k == -1 ? avg(e, 4) : avg(e, 5 - y);
                    }
                    case B_VL -> {
                        if (x == 3 && y == 2) yield avg(e, 10);
                        if (x == 3 && y == 3) yield avg(e, 11);
                        yield (y & 1) == 0 ? avg2(e, 5 + x + y / 2) : avg(e, 6 + x + y / 2);
                    }
                    case B_HD -> {
                        int k = 2 * y - x;
                        yield k >= 0 ? (k & 1) == 0 ? avg2(e, 3 - k / 2) : avg(e, 3 - k / 2) : k == -1 ? avg(e, 4) : avg(e, 3 + x);
                    }
                    default -> {
                        int k = x + 2 * y;
                        yield k > 5 ? e[0] : k == 5 ? e[1] + 3 * e[0] + 2 >> 2 : (k & 1) == 0 ? avg2(e, 2 - k / 2) : avg(e, 2 - k / 2);
                    }
                };
                luma.data[luma.at(left + x, top + y)] = (byte) value;
            }
        }
    }

    private static void predictBlock(Plane plane, int left, int top, int size, int mode, boolean hasLeft, boolean hasTop) {
        int average = 128;
        if (mode == DC && (hasLeft || hasTop)) {
            int sum = 0;
            for (int i = 0; i < size; i++) {
                if (hasTop) sum += plane.get(left + i, top - 1);
                if (hasLeft) sum += plane.get(left - 1, top + i);
            }
            int count = hasLeft && hasTop ? size * 2 : size;
            average = (sum + count / 2) / count;
        }
        int corner = plane.get(left - 1, top - 1);
        for (int y = 0; y < size; y++) {
            int side = plane.get(left - 1, top + y), at = plane.at(left, top + y);
            for (int x = 0; x < size; x++) {
                plane.data[at + x] = mode == DC ? (byte) average : mode == H ? (byte) side
                        : mode == V ? plane.data[plane.at(left + x, top - 1)] : clip(side + plane.get(left + x, top - 1) - corner);
            }
        }
    }

    // ---- Smoothing of block edges ----------------------------------------------------------------------------

    private int filterOf(int segment, boolean small) {
        int level = !segments ? filterLevel : absolute ? segmentFilter[segment] : filterLevel + segmentFilter[segment];
        return Math.clamp(level + filterDeltaIntra + (small ? filterDeltaSmall : 0), 0, 63);
    }

    private void smooth(int column, int row, int packed) {
        int level = packed >> 1;
        boolean inner = (packed & 1) != 0;
        if (level == 0) return;
        int inside = level;
        if (sharpness > 0) inside = Math.min(inside >> (sharpness > 4 ? 2 : 1), 9 - sharpness);
        inside = Math.max(1, inside);
        int limit = 2 * level + inside, contrast = level >= 40 ? 2 : level >= 15 ? 1 : 0;
        int x = column * 16, y = row * 16;
        if (column > 0) edges(x, y, true, 0, limit + 4, inside, contrast);
        if (inner) for (int i = 4; i < 16; i += 4) edges(x, y, true, i, limit, inside, contrast);
        if (row > 0) edges(x, y, false, 0, limit + 4, inside, contrast);
        if (inner) for (int i = 4; i < 16; i += 4) edges(x, y, false, i, limit, inside, contrast);
    }

    private void edges(int x, int y, boolean vertical, int offset, int limit, int inside, int contrast) {
        edge(luma, x, y, vertical, offset, 16, limit, inside, contrast, simpleFilter);
        // The colour channels are half as big, so they only have one inner edge.
        if (simpleFilter || offset != 0 && offset != 8) return;
        edge(blue, x / 2, y / 2, vertical, offset / 2, 8, limit, inside, contrast, false);
        edge(red, x / 2, y / 2, vertical, offset / 2, 8, limit, inside, contrast, false);
    }

    private static void edge(Plane plane, int x, int y, boolean vertical, int offset, int size, int limit, int inside,
                             int contrast, boolean simple) {
        byte[] d = plane.data;
        int step = vertical ? 1 : plane.stride, along = vertical ? plane.stride : 1;
        int at = vertical ? plane.at(x + offset, y) : plane.at(x, y + offset);
        for (int i = 0; i < size; i++, at += along) {
            int p1 = d[at - 2 * step] & 0xFF, p0 = d[at - step] & 0xFF, q0 = d[at] & 0xFF, q1 = d[at + step] & 0xFF;
            if (4 * Math.abs(p0 - q0) + Math.abs(p1 - q1) > 2 * limit + 1) continue;
            boolean strong = true;
            if (!simple) {
                int p3 = d[at - 4 * step] & 0xFF, p2 = d[at - 3 * step] & 0xFF, q2 = d[at + 2 * step] & 0xFF, q3 = d[at + 3 * step] & 0xFF;
                if (Math.abs(p3 - p2) > inside || Math.abs(p2 - p1) > inside || Math.abs(p1 - p0) > inside
                        || Math.abs(q3 - q2) > inside || Math.abs(q2 - q1) > inside || Math.abs(q1 - q0) > inside) continue;
                strong = Math.abs(p1 - p0) > contrast || Math.abs(q1 - q0) > contrast;
                if (!strong && offset == 0) {
                    int a = signed(3 * (q0 - p0) + signed(p1 - q1));
                    int a1 = 27 * a + 63 >> 7, a2 = 18 * a + 63 >> 7, a3 = 9 * a + 63 >> 7;
                    d[at - 3 * step] = clip(p2 + a3);
                    d[at - 2 * step] = clip(p1 + a2);
                    d[at - step] = clip(p0 + a1);
                    d[at] = clip(q0 - a1);
                    d[at + step] = clip(q1 - a2);
                    d[at + 2 * step] = clip(q2 - a3);
                    continue;
                }
            }
            int a = 3 * (q0 - p0) + (strong ? signed(p1 - q1) : 0);
            int a1 = Math.clamp(a + 4 >> 3, -16, 15), a2 = Math.clamp(a + 3 >> 3, -16, 15);
            d[at - step] = clip(p0 + a2);
            d[at] = clip(q0 - a1);
            if (!strong) {
                int a3 = a1 + 1 >> 1;
                d[at - 2 * step] = clip(p1 + a3);
                d[at + step] = clip(q1 - a3);
            }
        }
    }

    private static int signed(int value) { return Math.clamp(value, -128, 127); }

    // ---- Colours ---------------------------------------------------------------------------------------------

    private int[] toColors() {
        int[] pixels = new int[width * height];
        int lastX = (width + 1 >> 1) - 1, lastY = (height + 1 >> 1) - 1;
        for (int y = 0; y < height; y++) {
            int cy = y >> 1, ny = Math.clamp(cy + ((y & 1) == 0 ? -1 : 1), 0, lastY);
            for (int x = 0; x < width; x++) {
                int cx = x >> 1, nx = Math.clamp(cx + ((x & 1) == 0 ? -1 : 1), 0, lastX);
                int l = luma.get(x, y) * 19077 >> 8, u = between(blue, cx, cy, nx, ny), v = between(red, cx, cy, nx, ny);
                int r = l + (v * 26149 >> 8) - 14234, g = l - (u * 6419 >> 8) - (v * 13320 >> 8) + 8708, b = l + (u * 33050 >> 8) - 17685;
                pixels[y * width + x] = 0xFF000000 | Math.clamp(r >> 6, 0, 255) << 16 | Math.clamp(g >> 6, 0, 255) << 8 | Math.clamp(b >> 6, 0, 255);
            }
        }
        return pixels;
    }

    /** The colour channels have half the resolution. Mixes the four closest values. */
    private static int between(Plane plane, int x, int y, int nx, int ny) {
        int a = plane.get(x, y), c = plane.get(x, ny);
        if (nx == x) return 3 * a + c + 2 >> 2;
        int b = plane.get(nx, y), d = plane.get(nx, ny);
        return (a + b + c + d + 8 + 2 * (b + c) >> 3) + a >> 1;
    }
}
