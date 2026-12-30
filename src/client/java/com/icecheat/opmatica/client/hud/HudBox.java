package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.progress.HudSettings.Spot;

import java.util.List;

/** Where a card is, in GUI pixels. */
record HudBox(float x, float y, float w, float h) {
    /** Distance between cards, the same in all linked mods. */
    static final float GAP = 4;
    static final float MARGIN = 6;
    /** From this distance on cards stick to each other while they are moved. */
    private static final float REACH = 5;
    /** Cards that start this close to the same line get lined up. */
    private static final float LINE_UP = 12;

    float right() { return x + w; }
    float bottom() { return y + h; }

    boolean contains(double px, double py) { return px >= x && py >= y && px < right() && py < bottom(); }

    boolean overlaps(HudBox other) {
        return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
    }

    HudBox inside(float width, float height) {
        return new HudBox(Math.clamp(x, 0, Math.max(0, width - w)), Math.clamp(y, 0, Math.max(0, height - h)), w, h);
    }

    /** Sticks to boxes nearby: on the same line, or next to them with a small gap. */
    HudBox snap(List<HudBox> others) {
        float dx = REACH, dy = REACH;
        for (HudBox other : others) {
            // Only boxes that are close to each other belong together.
            if (y < other.bottom() + 2 * REACH && bottom() > other.y - 2 * REACH) {
                dx = nearest(dx, other.x - x, other.right() - right(), other.right() + GAP - x, other.x - GAP - right());
            }
            if (x < other.right() + 2 * REACH && right() > other.x - 2 * REACH) {
                dy = nearest(dy, other.y - y, other.bottom() - bottom(), other.bottom() + GAP - y, other.y - GAP - bottom());
            }
        }
        return new HudBox(Math.abs(dx) < REACH ? x + dx : x, Math.abs(dy) < REACH ? y + dy : y, w, h);
    }

    private static float nearest(float best, float... distances) {
        for (float distance : distances) if (Math.abs(distance) < Math.abs(best)) best = distance;
        return best;
    }

    /** Height of a card when there is only so much room. */
    interface Heights {
        float in(float room);
    }

    /**
     * Finds a free place next to the edge of the screen. The card moves behind the others that are already there, and
     * into the next column when one is full. {@code least} is the smallest useful height.
     */
    static HudBox free(Spot spot, float width, float height, float w, float least, Heights heights, List<HudBox> others) {
        boolean right = spot == Spot.TOP_RIGHT || spot == Spot.RIGHT || spot == Spot.BOTTOM_RIGHT;
        boolean up = spot == Spot.BOTTOM_LEFT || spot == Spot.BOTTOM_RIGHT;
        float full = heights.in(height - 2 * MARGIN);
        float x = right ? width - w - MARGIN : spot == Spot.TOP ? (width - w) / 2 : MARGIN;
        // The edge that stays where it is: the lower one for cards that grow upwards.
        float start = up ? height - MARGIN : spot == Spot.LEFT || spot == Spot.RIGHT ? Math.max(MARGIN, (height - full) / 2) : MARGIN;
        HudBox wanted = new HudBox(x, up ? start - full : start, w, full);
        while (x >= 0 && x + w <= width) {
            float edge = start, beside = right ? x - GAP : x + w + GAP;
            while (true) {
                float room = up ? edge - MARGIN : height - MARGIN - edge;
                if (room < least) break;
                float h = heights.in(room);
                HudBox box = new HudBox(x, up ? edge - h : edge, w, h);
                HudBox hit = others.stream().filter(box::overlaps).findFirst().orElse(null);
                if (hit == null) return box;
                edge = up ? hit.y - GAP : hit.bottom() + GAP;
                beside = right ? Math.min(beside, hit.x - GAP) : Math.max(beside, hit.right() + GAP);
                float aside = right ? hit.right() - w - x : hit.x - x;
                if (Math.abs(aside) <= LINE_UP) x += aside;
            }
            x = right ? beside - w : beside;
        }
        return wanted;
    }
}
