package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.config.ConfigData.HudPlace;
import com.icecheat.opmatica.client.progress.HudSettings.Spot;
import com.icecheat.opmatica.client.ui.Placements.Progress;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;
import com.icecheat.opmatica.client.ui.screen.HudPicture;

/**
 * A movable card with the measures that OPMatica, OPPlus and Lyricly share. Positions inside a card start at its top
 * left corner and do not know about the chosen size.
 */
abstract class HudCard {
    static final float WIDTH = 220, PAD = 10, RADIUS = 10, COVER = 40;
    /** Where the bar or the first large line starts. */
    static final float HEADER = PAD + COVER + 9;
    static final float BAR = 22, LINE = 18, END = 6;
    static final int TEXT = 0xFF, SUBTLE = 0x99, FAINT = 0x80;

    /** What the card is about in this frame. {@code progress} is null while the blocks are being counted. */
    record Build(String name, Progress progress) {}

    /** Everything that decides how the card looks. {@code pixels} is the size of the GUI. */
    record View(Build build, HudLook look, float opacity, float x, float y, float height, float target, float scale, int pixels, boolean moved) {}

    final Glide x = new Glide(), y = new Glide(), height = new Glide();
    /** When the card came up, or 0 while it is hidden. */
    long since;
    /** What was drawn last, or null when that must not be used again. */
    HudPicture picture;
    View view;
    long drawn;

    abstract boolean visible(Build build);
    /** Height of the content when there is only so much room. */
    abstract float height(Build build, float room);
    abstract float leastHeight(Build build);
    abstract void render(HudCanvas canvas, Build build, float height);

    /** Returns whether there was something to scroll. */
    boolean scroll(Build build, int step) { return false; }

    abstract Spot spot();
    /** Where the player has moved the card, or null. */
    abstract HudPlace place();
    abstract void moveTo(HudPlace place);

    /** A number that glides to its target instead of jumping there. */
    static final class Glide {
        private static final float PACE_MILLIS = 71;
        private float value;
        private long last;

        float to(float target) {
            long now = System.currentTimeMillis(), passed = now - last;
            // The first value and the first one after a break are shown right away.
            value = passed > 1000 || passed < 0 ? target : value + (target - value) * (1 - (float) Math.exp(-passed / PACE_MILLIS));
            if (Math.abs(value - target) < 0.3F) value = target;
            last = now;
            return value;
        }

        void set(float target) {
            value = target;
            last = System.currentTimeMillis();
        }

        void forget() { last = 0; }
    }
}
