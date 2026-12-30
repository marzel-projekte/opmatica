package com.icecheat.opmatica.client.ui.core;

/**
 * Typefaces shipped in assets/opmatica/font. Every size exists as its own font definition, so the glyphs are
 * rasterised at exactly the pixel size they are drawn at and stay sharp at any GUI scale.
 */
public enum FontFace {
    REGULAR("regular", 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 22, 24, 28, 32, 36, 40, 48),
    SEMIBOLD("semibold", 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 20, 22, 24, 28, 32, 36, 40, 48),
    BOLD("bold", 16, 18, 20, 22, 24, 27, 30, 36, 42, 48, 60, 72, 90),
    ICONS("icons", 12, 14, 16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 88, 128, 192);

    /** First and last letter of every range in the text typefaces, in ascending order. */
    private static final int[] LETTERS = {0x20, 0x7E, 0xA0, 0xAC, 0xAE, 0x148, 0x14A, 0x17F, 0x218, 0x21B, 0x374, 0x376, 0x37A, 0x37F,
            0x384, 0x38A, 0x38C, 0x38C, 0x38E, 0x3A1, 0x3A3, 0x3D7, 0x3DC, 0x3DD, 0x3F0, 0x3F6, 0x3F9, 0x3FA, 0x3FC, 0x45F,
            0x2010, 0x2027, 0x2030, 0x2030, 0x2039, 0x203A, 0x20AC, 0x20AC, 0x2122, 0x2122, 0x2190, 0x2193, 0x2212, 0x2212,
            0x2248, 0x2248, 0x2260, 0x2260, 0x2264, 0x2265};

    public final String id;
    private final int[] sizes;

    FontFace(String id, int... sizes) {
        this.id = id;
        this.sizes = sizes;
    }

    /**
     * Whether the typeface contains this letter. All others are drawn with Minecraft's font. The font definitions do not
     * refer to it, because the game would then look at its 57,000 letters again for every size while it starts.
     */
    public boolean has(int letter) {
        if (this == ICONS) return true;
        for (int i = 0; i < LETTERS.length; i += 2) if (letter <= LETTERS[i + 1]) return letter >= LETTERS[i];
        return false;
    }

    /** The largest available pixel size that is not bigger than the wanted one. */
    public int fit(float wantedPixels) {
        int best = sizes[0];
        for (int size : sizes) {
            if (size > wantedPixels + 0.5F) break;
            best = size;
        }
        return best;
    }
}
