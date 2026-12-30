package com.icecheat.opmatica.client.progress;

import com.icecheat.opmatica.client.config.ConfigData;
import com.icecheat.opmatica.client.config.ConfigData.HudPlace;
import com.icecheat.opmatica.client.config.ConfigManager;

/** What the HUD shows and where. The values are part of the settings file. */
public final class HudSettings {
    public static final int MIN_ROWS = 3, MAX_ROWS = 20;
    public static final int MIN_SCALE = 60, MAX_SCALE = 160, SCALE_STEP = 5, OPACITY_STEP = 5;
    /** The shared size at 100 percent. */
    private static final float NORMAL_SCALE = 0.75F;

    private static boolean linked;

    /** Places at the edge of the screen. */
    public enum Spot {
        TOP_LEFT, TOP, TOP_RIGHT, RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT, LEFT;

        public Spot step(int step) { return values()[Math.floorMod(ordinal() + step, values().length)]; }
    }

    private static ConfigData.HudConfig config() { return ConfigManager.getConfig().hud; }

    public static boolean materials() { return config().materials; }
    public static void setMaterials(boolean shown) { config().materials = shown; }

    public static boolean bar() { return config().bar; }
    public static void setBar(boolean shown) { config().bar = shown; }

    /** Whether the places for the block in the hand light up in the world. */
    public static boolean places() { return config().places; }
    public static void setPlaces(boolean shown) { config().places = shown; }

    public static Spot materialsSpot() { return spot(config().materialsSpot); }
    public static void setMaterialsSpot(Spot spot) { config().materialsSpot = spot.name(); setMaterialsPlace(null); }
    /** Where the player has moved the list, or null while it is at its spot. */
    public static HudPlace materialsPlace() { return config().materialsPlace; }
    public static void setMaterialsPlace(HudPlace place) { config().materialsPlace = place; }

    public static Spot barSpot() { return spot(config().barSpot); }
    public static void setBarSpot(Spot spot) { config().barSpot = spot.name(); setBarPlace(null); }
    public static HudPlace barPlace() { return config().barPlace; }
    public static void setBarPlace(HudPlace place) { config().barPlace = place; }

    public static int rows() { return Math.clamp(config().rows, MIN_ROWS, MAX_ROWS); }
    public static void setRows(int rows) { config().rows = Math.clamp(rows, MIN_ROWS, MAX_ROWS); }

    /** Set while another mod shares its HUD. Then all of them use the same size and opacity. */
    public static void setLinked(boolean value) { linked = value; }

    public static int scalePercent() { return linked ? linkedScalePercent() : ownScalePercent(); }
    private static int ownScalePercent() { return Math.clamp(config().scalePercent, MIN_SCALE, MAX_SCALE); }
    private static int linkedScalePercent() {
        // Older settings only know when the size was chosen.
        return scaleChanged() == 0 || config().linkedScalePercent == 0 ? ownScalePercent() : Math.clamp(config().linkedScalePercent, MIN_SCALE, MAX_SCALE);
    }
    /** The player has chosen a new size. */
    public static void setScalePercent(int percent) {
        int chosen = Math.clamp(percent, MIN_SCALE, MAX_SCALE);
        if (!linked) config().scalePercent = chosen;
        if (!match()) return;
        config().linkedScalePercent = chosen;
        config().scaleChanged = laterThan(config().scaleChanged);
    }

    /** At 1 a card is 220 GUI pixels wide. */
    public static float scale() { return scalePercent() / 100F * NORMAL_SCALE; }
    /** What other mods get to know. */
    public static float linkedScale() { return linkedScalePercent() / 100F * NORMAL_SCALE; }
    public static long scaleChanged() { return config().scaleChanged; }
    /** Takes over the size that was chosen in another mod. */
    public static void takeScale(float scale, long changed) {
        config().linkedScalePercent = Math.round(Math.clamp(scale / NORMAL_SCALE * 100, MIN_SCALE, MAX_SCALE) / SCALE_STEP) * SCALE_STEP;
        config().scaleChanged = changed;
    }

    public static int opacityPercent() { return linked ? linkedOpacityPercent() : ownOpacityPercent(); }
    private static int ownOpacityPercent() { return Math.clamp(config().opacityPercent, 0, 100); }
    private static int linkedOpacityPercent() { return opacityChanged() == 0 ? ownOpacityPercent() : Math.clamp(config().linkedOpacityPercent, 0, 100); }
    /** The player has chosen how much of the game shows through the cards. */
    public static void setOpacityPercent(int percent) {
        int chosen = Math.clamp(percent, 0, 100);
        if (!linked) config().opacityPercent = chosen;
        if (!match()) return;
        config().linkedOpacityPercent = chosen;
        config().opacityChanged = laterThan(config().opacityChanged);
    }

    /** From 0 for an invisible panel to 1. */
    public static float opacity() { return opacityPercent() / 100F; }
    public static float linkedOpacity() { return linkedOpacityPercent() / 100F; }
    public static long opacityChanged() { return config().opacityChanged; }
    public static void takeOpacity(float opacity, long changed) {
        config().linkedOpacityPercent = Math.round(Math.clamp(opacity * 100, 0, 100) / OPACITY_STEP) * OPACITY_STEP;
        config().opacityChanged = changed;
    }

    /** Now, but always later than the newest known choice, even if that comes from a wrong clock. */
    private static long laterThan(long newest) { return Math.max(System.currentTimeMillis(), newest + 1); }

    public static boolean match() { return config().match; }
    public static void setMatch(boolean match) { config().match = match; }

    private static Spot spot(String name) {
        for (Spot spot : Spot.values()) if (spot.name().equals(name)) return spot;
        return Spot.TOP_LEFT;
    }

    private HudSettings() {}
}
