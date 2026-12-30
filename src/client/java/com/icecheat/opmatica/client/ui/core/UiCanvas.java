package com.icecheat.opmatica.client.ui.core;

import com.icecheat.opmatica.client.image.PixelImage;
import net.minecraft.item.ItemStack;

/** Drawing surface of the interface. All coordinates are physical screen pixels, all colours ARGB. */
public interface UiCanvas {
    int width();
    int height();

    void fill(int x, int y, int w, int h, int color);

    /** Filled rounded rectangle whose colour runs from the top left to the bottom right corner. */
    void roundRect(int x, int y, int w, int h, int radius, int topLeft, int bottomRight);

    /** The gradient behind the whole window. */
    default void background(int x, int y, int w, int h, int radius, LinkedLook linked) {}

    void roundOutline(int x, int y, int w, int h, int radius, int thickness, int color);

    /** Soft shadow around the given rectangle. */
    void shadow(int x, int y, int w, int h, int radius, int blur, int color);

    void text(String text, FontFace face, int size, int x, int baseline, int color);

    int textWidth(String text, FontFace face, int size);

    /** True while the same text may have another width in the next frame. */
    default boolean isLoadingFonts() { return false; }

    /** Draws the picture stretched to the given size and multiplied with the colour. */
    void image(PixelImage image, int x, int y, int w, int h, int color);

    /** Like {@link #image}, for pictures that are replaced all the time. Each slot keeps one texture. */
    void liveImage(String slot, PixelImage image, int x, int y, int w, int h, int color);

    /** Draws an item like in the inventory. Surfaces without a game leave it out. */
    default void item(ItemStack stack, int x, int y, int size) {}

    /** Clips to the intersection of this rectangle and the current clip. */
    void pushClip(int x, int y, int w, int h);

    void popClip();

    void showPointerCursor();
}
