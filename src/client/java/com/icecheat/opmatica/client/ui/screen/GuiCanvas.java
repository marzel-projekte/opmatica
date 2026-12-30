package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.ui.core.FontFace;
import com.icecheat.opmatica.client.ui.core.LinkedLook;
import com.icecheat.opmatica.client.ui.core.UiCanvas;
import com.icecheat.opmatica.client.ui.core.UiSettings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.cursor.StandardCursors;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Language;

import java.util.HashMap;
import java.util.Map;

/** Draws the interface through Minecraft's GUI renderer. The matrix maps one unit to one physical pixel. */
final class GuiCanvas implements UiCanvas {
    private static final Map<String, Style> FONT_STYLES = new HashMap<>();
    private record Letters(String text, FontFace face, int size) {}
    /** Texts that are ready to be drawn, because most of them stay the same from frame to frame. */
    private static final Map<Letters, OrderedText> LETTERS = new HashMap<>();
    private static final int MAX_LETTERS = 2000;
    private static Language lettersOf;
    /** Minecraft places the baseline of a text line seven units below its top. */
    private static final int BASELINE = 7;
    /** Height of the capital letters compared with the size of the usual font. */
    private static final float CAPITALS = 0.72F;
    private static final double BACKGROUND_MILLIS = 4000;

    private final DrawContext context;
    private final TextRenderer textRenderer;
    private final PatchTextures patches;
    private final ImageTextures images;
    private final int width;
    private final int height;
    /** Lyricly and OPPlus write with the font of the game. */
    private final boolean gameFont;

    GuiCanvas(DrawContext context, TextRenderer textRenderer, PatchTextures patches, ImageTextures images, int width, int height, boolean gameFont) {
        this.context = context;
        this.textRenderer = textRenderer;
        this.patches = patches;
        this.images = images;
        this.width = width;
        this.height = height;
        this.gameFont = gameFont;
    }

    @Override public int width() { return width; }
    @Override public int height() { return height; }

    @Override
    public void fill(int x, int y, int w, int h, int color) {
        if (w > 0 && h > 0) context.fill(x, y, x + w, y + h, color);
    }

    @Override
    public void roundRect(int x, int y, int w, int h, int radius, int topLeft, int bottomRight) {
        int limited = Math.min(radius, Math.min(w, h) / 2);
        patch(patches.fill(limited), x, y, w, h, topLeft, bottomRight);
    }

    @Override
    public void background(int x, int y, int w, int h, int radius, LinkedLook linked) {
        double time = UiSettings.isAnimations() ? System.currentTimeMillis() / BACKGROUND_MILLIS : 0;
        context.state.addSimpleElement(GradientElement.of(patches.fill(radius), context.getMatrices(), x, y, w, h, linked, time,
                context.scissorStack.peekLast()));
    }

    @Override
    public void roundOutline(int x, int y, int w, int h, int radius, int thickness, int color) {
        int limited = Math.min(radius, Math.min(w, h) / 2);
        patch(patches.outline(limited, thickness), x, y, w, h, color, color);
    }

    @Override
    public void shadow(int x, int y, int w, int h, int radius, int blur, int color) {
        if (blur > 0) {
            patch(patches.shadow(radius, blur), x - blur, y - blur, w + 2 * blur, h + 2 * blur, color, color);
        }
    }

    @Override
    public void image(PixelImage image, int x, int y, int w, int h, int color) {
        // Without corners a patch is a plain textured rectangle.
        PatchTextures.Patch picture = images.get(image);
        if (picture != null) patch(picture, x, y, w, h, color, color);
    }

    @Override
    public void liveImage(String slot, PixelImage image, int x, int y, int w, int h, int color) {
        patch(images.live(slot, image), x, y, w, h, color, color);
    }

    @Override
    public void item(ItemStack stack, int x, int y, int size) {
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(size / 16F);
        context.drawItemWithoutEntity(stack, 0, 0);
        context.getMatrices().popMatrix();
    }

    private void patch(PatchTextures.Patch patch, int x, int y, int w, int h, int topLeft, int bottomRight) {
        if (w <= 0 || h <= 0 || (topLeft | bottomRight) >>> 24 == 0) return;
        context.state.addSimpleElement(PatchElement.of(patch, context.getMatrices(), x, y, w, h,
                topLeft, bottomRight, false, context.scissorStack.peekLast()));
    }

    @Override
    public void text(String text, FontFace face, int size, int x, int baseline, int color) {
        // Fully transparent text would be drawn opaque by some text paths.
        if (color >>> 24 == 0) return;
        if (usesGameFont(face)) {
            int factor = factor(size);
            // Both fonts are centred on their capital letters.
            float top = baseline - Math.round(size * CAPITALS / 2) - BASELINE * factor / 2F;
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(x, Math.round(top));
            context.getMatrices().scale(factor);
            context.drawText(textRenderer, text, 0, 0, color, false);
            context.getMatrices().popMatrix();
            return;
        }
        context.drawText(textRenderer, styled(text, face, size), x, baseline - BASELINE, color, false);
    }

    @Override
    public int textWidth(String text, FontFace face, int size) {
        if (usesGameFont(face)) return textRenderer.getWidth(text) * factor(size);
        return textRenderer.getWidth(styled(text, face, size));
    }

    private boolean usesGameFont(FontFace face) { return gameFont && face != FontFace.ICONS; }

    /** The letters of the game stay sharp at whole multiples of their size, so this is the one closest to the usual font. */
    private static int factor(int size) { return Math.max(1, Math.round(size * CAPITALS / BASELINE)); }

    /** The game shows this over everything while it reads its resources again. */
    @Override public boolean isLoadingFonts() { return MinecraftClient.getInstance().getOverlay() != null; }

    private static OrderedText styled(String text, FontFace face, int size) {
        // The language decides in which direction a text runs.
        if (lettersOf != Language.getInstance() || LETTERS.size() > MAX_LETTERS) LETTERS.clear();
        lettersOf = Language.getInstance();
        return LETTERS.computeIfAbsent(new Letters(text, face, size), key -> style(text, face, size));
    }

    private static OrderedText style(String text, FontFace face, int size) {
        Style style = FONT_STYLES.computeIfAbsent(face.id + "_" + size, name -> Style.EMPTY.withFont(
                new StyleSpriteSource.Font(Identifier.of("opmatica", name))));
        OrderedText letters = Text.literal(text).setStyle(style).asOrderedText();
        if (text.codePoints().allMatch(face::has)) return letters;
        return visitor -> letters.accept((index, own, letter) ->
                visitor.accept(index, face.has(letter) ? own : own.withFont(StyleSpriteSource.DEFAULT), letter));
    }

    @Override
    public void pushClip(int x, int y, int w, int h) {
        context.enableScissor(x, y, x + w, y + h);
    }

    @Override
    public void popClip() {
        context.disableScissor();
    }

    @Override
    public void showPointerCursor() {
        context.setCursor(StandardCursors.POINTING_HAND);
    }
}
