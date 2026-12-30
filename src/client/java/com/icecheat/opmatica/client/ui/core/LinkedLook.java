package com.icecheat.opmatica.client.ui.core;

/**
 * The look of Lyricly's menus, used while OPMatica is linked with Lyricly or OPPlus: a gradient of the current theme
 * instead of black, white in different strengths instead of grey, and the font of the game.
 *
 * @param background nine opaque colours, three rows of three
 * @param accent     colour of switches and sliders
 */
public record LinkedLook(int[] background, int accent) {
    /** White text has to stay readable on these. */
    private static final float BRIGHTEST_BACKGROUND = 0.36F, BRIGHTEST_ACCENT = 0.49F;
    private static final int SELECTED = 0x2CFFFFFF, CARD = 0x12FFFFFF, LINE = 0x0CFFFFFF;

    public LinkedLook {
        background = background.clone();
        for (int i = 0; i < background.length; i++) background[i] = dimmed(background[i], BRIGHTEST_BACKGROUND);
        accent = dimmed(accent, BRIGHTEST_ACCENT);
    }

    public Theme.Tones tones() { return new Theme.Tones(accent, Theme.mix(accent, Theme.WHITE, 0.5F)); }

    /** Dialogs, menus and tooltips lie on top of other things, so they can't let the gradient shine through. */
    int popup() { return Theme.mix(background[4], Theme.WHITE, 0.1F); }

    int surface(int color) {
        return switch (color) {
            case Theme.CARD -> CARD;
            case Theme.HAIRLINE -> LINE;
            case Theme.SELECTED -> SELECTED;
            case Theme.PANE_TOP, Theme.COVER_TOP -> 0x1CFFFFFF;
            case Theme.PANE_BOTTOM, Theme.COVER_BOTTOM -> 0x0EFFFFFF;
            default -> color;
        };
    }

    /** Grey text and icons become transparent white. Dark ones belong on white buttons and stay. */
    int ink(int color) {
        int red = color >> 16 & 0xFF, green = color >> 8 & 0xFF, blue = color & 0xFF;
        int most = Math.max(red, Math.max(green, blue)), least = Math.min(red, Math.min(green, blue));
        return color >>> 24 < 0xFF || most - least > 10 || most < 0x40 ? color : most << 24 | 0xFFFFFF;
    }

    /** The background at a place from 0 to 1. It sways slowly, in step with the one of Lyricly. */
    public int backgroundAt(float across, float down, double time) {
        float u = Math.clamp(2 * across + (float) (0.3 * Math.sin(time + down * 3)), 0, 1.999F);
        float v = Math.clamp(2 * down + (float) (0.3 * Math.cos(time * 0.8 + 4 * across)), 0, 1.999F);
        int cell = (int) v * 3 + (int) u;
        float right = soft(u - (int) u), lower = soft(v - (int) v);
        return Theme.mix(Theme.mix(background[cell], background[cell + 1], right),
                Theme.mix(background[cell + 3], background[cell + 4], right), lower);
    }

    private static float soft(float t) { return t * t * (3 - 2 * t); }

    private static int dimmed(int color, float brightest) {
        float light = Theme.luminance(color);
        return light <= brightest ? color | 0xFF000000 : Theme.mix(0xFF000000, color | 0xFF000000, brightest / light);
    }
}
