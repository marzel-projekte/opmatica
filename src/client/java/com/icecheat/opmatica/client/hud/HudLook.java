package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.UiSettings;

import java.util.Arrays;
import java.util.Map;

/**
 * Colours of the HUD cards, all of them opaque. {@code upper} and {@code lower} make the panel, {@code flow} are
 * colours that run through the text, empty for plain text. {@code background} are three rows of three colours for menus.
 */
public record HudLook(int upper, int lower, int text, int accent, int[] flow, int[] background) {
    private static final int OPAQUE = 0xFF000000, CARD = 0xFF101014;
    private static final float FADE_MILLIS = 500;

    private static HudLook from, to;
    private static long changed;

    public HudLook {
        upper |= OPAQUE;
        lower |= OPAQUE;
        text |= OPAQUE;
        accent |= OPAQUE;
    }

    /** The look of OPMatica itself: dark, with a touch of the accent colour. */
    private static HudLook own() {
        int accent = UiSettings.getAccent().base;
        return new HudLook(Theme.mix(accent, CARD, 0.62F), Theme.mix(accent, CARD, 0.88F), 0xFFFFFF, accent, new int[0], background(accent));
    }

    /** The accent shines from two corners and the middle, like in Lyricly. */
    static int[] background(int accent) {
        int bright = Theme.mix(accent | OPAQUE, CARD, 0.55F), dark = Theme.mix(accent | OPAQUE, CARD, 0.85F);
        return new int[] {bright, dark, dark, dark, bright, dark, dark, dark, bright};
    }

    /** The look for this frame. It fades when another mod changes its colours. */
    static HudLook current() {
        long now = System.currentTimeMillis();
        HudLook wanted = HudLink.look();
        if (wanted == null) wanted = own();
        if (to == null) {
            to = wanted;
        } else if (!to.sameAs(wanted)) {
            from = faded(now);
            to = wanted;
            changed = now;
        }
        return faded(now);
    }

    private static HudLook faded(long now) {
        float t = (now - changed) / FADE_MILLIS;
        if (from == null || t >= 1 || t < 0) return to;
        return new HudLook(Theme.mix(from.upper, to.upper, t), Theme.mix(from.lower, to.lower, t),
                Theme.mix(from.text, to.text, t), Theme.mix(from.accent, to.accent, t), to.flow, mix(from.background, to.background, t));
    }

    private static int[] mix(int[] from, int[] to, float t) {
        int[] mixed = new int[to.length];
        for (int i = 0; i < mixed.length; i++) mixed[i] = Theme.mix(from[i] | OPAQUE, to[i] | OPAQUE, t);
        return mixed;
    }

    private boolean sameAs(HudLook other) {
        return upper == other.upper && lower == other.lower && text == other.text && accent == other.accent && Arrays.equals(flow, other.flow)
                && Arrays.equals(background, other.background);
    }

    /** What other mods get to know about the look of OPMatica, see HUD-LINK.md. */
    static Map<String, Object> shared() {
        HudLook own = own();
        return Map.of("background", Arrays.stream(own.background).map(color -> color & 0xFFFFFF).toArray(),
                "panel", new int[] {own.upper & 0xFFFFFF, own.lower & 0xFFFFFF},
                "text", own.text & 0xFFFFFF, "accent", own.accent & 0xFFFFFF, "flow", new int[0]);
    }

    /** Colours that run through text have to be readable on the panel. */
    static int readable(int color, int text) {
        float light = Theme.luminance(color);
        if (Theme.luminance(text) < 0.5F) return light <= 0.36F ? color | OPAQUE : Theme.mix(OPAQUE, color | OPAQUE, 0.36F / light);
        return light >= 0.67F ? color | OPAQUE : Theme.mix(color | OPAQUE, 0xFFFFFFFF, (0.67F - light) / (1 - light));
    }

    /** Signal colours are made for dark panels. */
    public int signal(int color) {
        return Theme.luminance(upper) > 0.55F ? Theme.mix(color, OPAQUE, 0.25F) : color;
    }
}
