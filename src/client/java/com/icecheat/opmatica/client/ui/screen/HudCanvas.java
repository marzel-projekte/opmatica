package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.hud.HudLook;
import com.icecheat.opmatica.client.ui.core.FontFace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Theme;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;

/**
 * Draws one HUD card in the colours of its look and with Minecraft's font. Positions are those inside the card, shapes
 * are rounded to whole pixels of the screen. Vertical positions of text are the centre of its capital letters.
 */
public final class HudCanvas {
    private static final float LARGE = 1.5F, CAPITALS = 7, COVER_RADIUS = 0.125F;
    /** With less background than this, bright text needs a shadow. */
    private static final float SHADOWS = 0.4F;
    /** Colours run through the text once in this time, and once along this many units. */
    private static final long FLOW_MILLIS = 8000;
    private static final float FLOW_LENGTH = 1 / 0.006F;

    private static final PatchTextures PATCHES = new PatchTextures();
    private static float lastUnit;

    private final DrawContext context;
    private final TextRenderer textRenderer;
    private final HudLook look;
    /** Corner of the card and size of one unit in pixels of the screen. */
    private final float left, top, unit;
    private final float opacity;

    private HudCanvas(DrawContext context, HudLook look, float opacity, float x, float y, float scale) {
        MinecraftClient client = MinecraftClient.getInstance();
        float pixels = client.getWindow().getScaleFactor();
        this.context = context;
        this.textRenderer = client.textRenderer;
        this.look = look;
        this.opacity = opacity;
        this.left = x * pixels;
        this.top = y * pixels;
        this.unit = scale * pixels;
    }

    public interface Drawing {
        void draw(HudCanvas canvas);
    }

    /** Draws a card at a place that is given in GUI pixels. {@code opacity} is that of the panel. */
    public static void draw(DrawContext context, HudLook look, float opacity, float x, float y, float scale, Drawing drawing) {
        HudCanvas canvas = new HudCanvas(context, look, opacity, x, y, scale);
        if (canvas.unit != lastUnit) {
            // Every radius changes with the size, so the old masks are of no use any more.
            PATCHES.close();
            lastUnit = canvas.unit;
        }
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(1F / MinecraftClient.getInstance().getWindow().getScaleFactor());
        drawing.draw(canvas);
        context.getMatrices().popMatrix();
    }

    public HudLook look() { return look; }

    private int x(float x) { return Math.round(left + x * unit); }
    private int y(float y) { return Math.round(top + y * unit); }

    private static int alpha(int alpha, int color) { return alpha << 24 | color & 0xFFFFFF; }

    // ---- Shapes ----------------------------------------------------------------------------------------------

    private void rounded(float x, float y, float w, float h, float radius, int start, int end, boolean vertical) {
        int px = x(x), py = y(y), pw = x(x + w) - px, ph = y(y + h) - py;
        if (pw <= 0 || ph <= 0) return;
        int limited = Math.min(Math.round(radius * unit), Math.min(pw, ph) / 2);
        context.state.addSimpleElement(PatchElement.of(PATCHES.fill(limited), context.getMatrices(), px, py, pw, ph,
                start, end, vertical, context.scissorStack.peekLast()));
    }

    public void panel(float w, float h, float radius) {
        int alpha = Math.round(255 * opacity);
        rounded(0, 0, w, h, Math.min(radius, h / 2), alpha(alpha, look.upper()), alpha(alpha, look.lower()), true);
    }

    /** Shows that a card is being moved. */
    public void outline(float w, float h, float radius) {
        int px = x(0), py = y(0), pw = x(w) - px, ph = y(h) - py;
        int limited = Math.min(Math.round(radius * unit), Math.min(pw, ph) / 2);
        context.state.addSimpleElement(PatchElement.of(PATCHES.outline(limited, Math.max(1, Math.round(unit / 2))), context.getMatrices(),
                px, py, pw, ph, look.accent(), look.accent(), false, context.scissorStack.peekLast()));
    }

    /** Everything until {@link #endClip} only shows up inside the card. */
    public void clip(float w, float h) { context.enableScissor(x(0), y(0), x(w), y(h)); }
    public void endClip() { context.disableScissor(); }

    /** Thin bar in the colour of the text. */
    public void bar(float x, float y, float w, float h, float part) {
        rounded(x, y, w, h, h / 2, alpha(0x40, look.text()), alpha(0x40, look.text()), true);
        // A short bar still needs room for its round ends.
        if (part > 0) rounded(x, y, Math.clamp(w * part, h, w), h, h / 2, alpha(0xD0, look.text()), alpha(0xD0, look.text()), true);
    }

    /** A picture made of an icon on a coloured background. */
    public void cover(float x, float y, float size, Icon icon, int color) {
        rounded(x, y, size, size, size * COVER_RADIUS, Theme.mix(color, 0xFFFFFFFF, 0.12F), Theme.mix(color, 0xFF000000, 0.08F), false);
        int pixels = FontFace.ICONS.fit(size * 0.5F * unit);
        Style font = Style.EMPTY.withFont(new StyleSpriteSource.Font(Identifier.of("opmatica", FontFace.ICONS.id + "_" + pixels)));
        // Icons fill the em square, which starts at the baseline seven pixels below the top of the line.
        context.drawText(textRenderer, Text.literal(icon.glyph).setStyle(font), Math.round(left + (x + size / 2) * unit - pixels / 2F),
                Math.round(top + (y + size / 2) * unit + pixels / 2F) - 7, Theme.luminance(color) > 0.72F ? 0xFF1C1C1E : 0xFFFFFFFF, false);
    }

    public void item(ItemStack stack, float x, float y, float size) {
        int faint = alpha(0x1A, look.text());
        rounded(x, y, size, size, size * COVER_RADIUS, faint, faint, false);
        float inner = size * 0.72F, scale = inner * unit / 16;
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x(x + (size - inner) / 2), y(y + (size - inner) / 2));
        context.getMatrices().scale(scale);
        context.drawItemWithoutEntity(stack, 0, 0);
        context.getMatrices().popMatrix();
    }

    // ---- Text ------------------------------------------------------------------------------------------------

    public float width(String text) { return textRenderer.getWidth(text); }

    /** Text in the colour of the look. {@code alpha} goes up to 255. */
    public void text(String text, float x, float centerY, int alpha) { text(text, x, centerY, 1, alpha); }

    public void textRight(String text, float right, float centerY, int alpha) { text(text, right - width(text), centerY, alpha); }

    public void largeText(String text, float x, float centerY, int alpha) { text(text, x, centerY, LARGE, alpha); }

    /** Shortens text that is too long. */
    public void textFit(String text, float x, float centerY, float room, int alpha) {
        if (width(text) > room) text = textRenderer.trimToWidth(text, Math.max(0, (int) (room - width("…")))).stripTrailing() + "…";
        text(text, x, centerY, alpha);
    }

    /** Text in a colour of its own. */
    public void signalRight(String text, float right, float centerY, int color) {
        letters(Text.literal(text).asOrderedText(), right - width(text), centerY, 1, look.signal(color));
    }

    private void text(String text, float x, float centerY, float zoom, int alpha) {
        OrderedText letters = Text.literal(text).asOrderedText();
        if (look.flow().length == 0) {
            letters(letters, x, centerY, zoom, alpha(alpha, look.text()));
            return;
        }
        float start = x / FLOW_LENGTH - System.currentTimeMillis() % FLOW_MILLIS / (float) FLOW_MILLIS;
        OrderedText coloured = visitor -> {
            int[] letter = {0};
            return letters.accept((index, style, codePoint) ->
                    visitor.accept(index, style.withColor(flow(start + letter[0]++ * 6 * zoom / FLOW_LENGTH) & 0xFFFFFF), codePoint));
        };
        // Faint text would lose its colour.
        letters(coloured, x, centerY, zoom, alpha(Math.min(255, Math.round(alpha * 1.28F)), 0xFFFFFF));
    }

    private int flow(float rounds) {
        int[] colors = look.flow();
        float place = rounds * colors.length;
        int index = (int) Math.floor(place);
        float t = place - index;
        return Theme.mix(colors[Math.floorMod(index, colors.length)], colors[Math.floorMod(index + 1, colors.length)], t * t * (3 - 2 * t));
    }

    private void letters(OrderedText text, float x, float centerY, float zoom, int color) {
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x(x), y(centerY - CAPITALS * zoom / 2));
        context.getMatrices().scale(unit * zoom);
        context.drawText(textRenderer, text, 0, 0, color, opacity < SHADOWS && Theme.luminance(look.text()) > 0.5F);
        context.getMatrices().popMatrix();
    }
}
