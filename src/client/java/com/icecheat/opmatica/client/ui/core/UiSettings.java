package com.icecheat.opmatica.client.ui.core;

/** Look and behaviour of the interface. ConfigManager loads and stores these values. */
public final class UiSettings {
    public static final int MIN_SCALE = 70;
    public static final int MAX_SCALE = 150;
    public static final int SCALE_STEP = 10;

    private static int scalePercent = 100;
    private static boolean animations = true;
    private static Theme.Accent accent = Theme.Accent.ROSE;
    private static String startPage = "home";
    private static String librarySort = "NEWEST";

    public static int getScalePercent() { return scalePercent; }
    public static void setScalePercent(int value) { scalePercent = Math.clamp(value, MIN_SCALE, MAX_SCALE); }

    public static boolean isAnimations() { return animations; }
    public static void setAnimations(boolean value) { animations = value; }

    public static Theme.Accent getAccent() { return accent; }
    public static void setAccent(Theme.Accent value) { if (value != null) accent = value; }

    public static String getStartPage() { return startPage; }
    public static void setStartPage(String value) { if (value != null) startPage = value; }

    public static String getLibrarySort() { return librarySort; }
    public static void setLibrarySort(String value) { if (value != null) librarySort = value; }

    private UiSettings() {}
}
