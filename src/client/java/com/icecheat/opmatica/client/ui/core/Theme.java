package com.icecheat.opmatica.client.ui.core;

/** Colours of the dark interface as ARGB values. */
public final class Theme {
    public static final int WINDOW = 0xF5131315;
    public static final int CARD = 0x0DFFFFFF;
    public static final int CARD_HOVER = 0x17FFFFFF;
    public static final int CONTROL = 0x14FFFFFF;
    public static final int CONTROL_HOVER = 0x26FFFFFF;
    /** The chosen one of several options. */
    public static final int SELECTED = 0xFF4A4A50;
    /** Background of previews, and of covers without a picture. */
    public static final int PANE_TOP = 0xFF34343A;
    public static final int PANE_BOTTOM = 0xFF1F1F23;
    public static final int COVER_TOP = 0xFF3C3C42;
    public static final int COVER_BOTTOM = 0xFF27272B;
    /** Dialogs and menus above the pages. */
    public static final int POPUP = 0xFF2C2C2F;
    /** Fine edges around shapes. */
    public static final int EDGE = 0x24FFFFFF;
    public static final int HAIRLINE = 0x12FFFFFF;
    public static final int TEXT = 0xFFF5F5F7;
    public static final int TEXT_SECONDARY = 0xFF9C9CA3;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int DANGER = 0xFFE5342B;
    public static final int GOOD = 0xFF30D158;
    public static final int WARNING = 0xFFFFB340;

    public enum Accent {
        ROSE(0xFFFA2D48, 0xFFFF5C74),
        PINK(0xFFF0389A, 0xFFFF7AB8),
        ORANGE(0xFFF0600A, 0xFFFF9A3D),
        VIOLET(0xFF9A4DF0, 0xFFC58BFF),
        BLUE(0xFF1677F2, 0xFF5AB0FF),
        GREEN(0xFF1B9E4B, 0xFF4CD680);

        /** The accent itself. White text stays readable on it. */
        public final int base;
        /** A lighter partner for gradients and for coloured icons on dark surfaces. */
        public final int light;

        Accent(int base, int light) {
            this.base = base;
            this.light = light;
        }
    }

    /** An accent colour and its lighter partner. */
    public record Tones(int base, int light) {}

    public static float luminance(int color) {
        return ((color >> 16 & 0xFF) * 0.299F + (color >> 8 & 0xFF) * 0.587F + (color & 0xFF) * 0.114F) / 255;
    }

    public static int mix(int from, int to, float amount) {
        if (amount <= 0) return from;
        if (amount >= 1) return to;
        int result = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int a = from >>> shift & 0xFF;
            int b = to >>> shift & 0xFF;
            result |= Math.round(a + (b - a) * amount) << shift;
        }
        return result;
    }

    public static int withAlpha(int color, float factor) {
        int alpha = Math.round((color >>> 24) * Math.clamp(factor, 0, 1));
        return alpha << 24 | color & 0xFFFFFF;
    }

    private Theme() {}
}
