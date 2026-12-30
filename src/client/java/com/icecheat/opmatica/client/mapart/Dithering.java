package com.icecheat.opmatica.client.mapart;

/** Ways to imitate missing colours by mixing neighbouring pixels. The matrices come from MapartCraft (GPL-3.0). */
public enum Dithering {
    NONE(0, null),
    FLOYD_STEINBERG(16, new int[][]{{0, 0, 0, 7, 0}, {0, 3, 5, 1, 0}, {0, 0, 0, 0, 0}}),
    BAYER_4(0, new int[][]{{1, 9, 3, 11}, {13, 5, 15, 7}, {4, 12, 2, 10}, {16, 8, 14, 6}}),
    BAYER_2(0, new int[][]{{1, 3}, {4, 2}}),
    ORDERED_3(0, new int[][]{{1, 7, 4}, {5, 8, 3}, {6, 2, 9}}),
    MIN_AVG_ERR(48, new int[][]{{0, 0, 0, 7, 5}, {3, 5, 7, 5, 3}, {1, 3, 5, 3, 1}}),
    BURKES(32, new int[][]{{0, 0, 0, 8, 4}, {2, 4, 8, 4, 2}, {0, 0, 0, 0, 0}}),
    SIERRA_LITE(4, new int[][]{{0, 0, 0, 2, 0}, {0, 1, 1, 0, 0}, {0, 0, 0, 0, 0}}),
    STUCKI(42, new int[][]{{0, 0, 0, 8, 4}, {2, 4, 8, 4, 2}, {1, 2, 4, 2, 1}}),
    ATKINSON(8, new int[][]{{0, 0, 0, 1, 1}, {0, 1, 1, 1, 0}, {0, 0, 1, 0, 0}});

    /** Sum the weights are divided by. Zero for methods that work with a fixed pattern. */
    final int divisor;
    final int[][] matrix;

    Dithering(int divisor, int[][] matrix) {
        this.divisor = divisor;
        this.matrix = matrix;
    }

    boolean spreadsError() { return divisor > 0; }
}
