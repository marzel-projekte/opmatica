package com.icecheat.opmatica.client.ui.core;

import com.icecheat.opmatica.client.image.PixelImage;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Language;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Small immediate mode toolkit. Pages describe their controls every frame, and each control reports at once
 * whether it was used. Only animation, focus and press state is kept between frames, keyed by the control id.
 * Layout is given in points. One point is {@link #scale()} physical pixels.
 */
public final class Ui {
    private static final int MAX_TEXTS = 2000;

    private UiCanvas canvas;
    private float scale = 1;
    private float mouseX;
    private float mouseY;
    private float deltaSeconds;
    private float alpha = 1;
    private float offsetY;
    private float time;
    private boolean inputEnabled = true;
    private LinkedLook linked;

    private boolean pressed;
    private boolean released;
    private boolean secondaryPressed;
    private boolean secondaryReleased;
    private boolean middle;
    private String secondaryId;
    private float dragX;
    private float dragY;
    private float dragDistance;
    private float grabX;
    private float grabY;
    private boolean activate;
    private int focusStep;
    private float scroll;

    private String activeId;
    private String focusedId;
    private boolean focusVisible;
    private TextField typing;
    private boolean typingDrawn;
    private final List<String> focusOrder = new ArrayList<>();
    /** Areas that used the mouse wheel for themselves in the last frame, so that the page behind them stays still. */
    private List<Rect> wheelAreas = List.of();
    private List<Rect> nextWheelAreas = new ArrayList<>();
    private final List<Rect> clips = new ArrayList<>();
    private final Map<String, Float> animations = new HashMap<>();
    private Runnable clickSound = () -> {};
    /** Faces of players at the sizes in which they are shown. */
    private record Face(PixelImage face, int size) {}
    private final Map<Face, PixelImage> faces = new HashMap<>();
    private static final long FACE_NANOS_PER_FRAME = 2_000_000;
    private long roundingFaces;
    private String tooltip;
    private Rect tooltipFor;
    private String tooltipId = "";
    private float tooltipTime;

    // ---- Frame and input -------------------------------------------------------------------------------------

    public void setClickSound(Runnable clickSound) { this.clickSound = clickSound; }

    /** The look of another mod, or null for the one of OPMatica. */
    public void setLinkedLook(LinkedLook linked) {
        // Their texts have another font.
        if (linked == null != (this.linked == null)) forgetTexts();
        this.linked = linked;
    }
    public boolean isLinked() { return linked != null; }

    public void beginFrame(UiCanvas canvas, float scale, float mousePixelX, float mousePixelY, float deltaSeconds) {
        if (scale != this.scale || canvas.isLoadingFonts()) forgetTexts();
        this.canvas = canvas;
        this.scale = scale;
        float oldX = this.mouseX, oldY = this.mouseY;
        this.mouseX = mousePixelX / scale;
        this.mouseY = mousePixelY / scale;
        dragX = mouseX - oldX;
        dragY = mouseY - oldY;
        this.deltaSeconds = Math.min(deltaSeconds, 0.1F);
        this.alpha = 1;
        this.offsetY = 0;
        this.inputEnabled = true;
        this.time += this.deltaSeconds;
        clips.clear();
        wheelAreas = nextWheelAreas;
        nextWheelAreas = new ArrayList<>();
        if (focusStep != 0 && !focusOrder.isEmpty()) {
            int index = focusOrder.indexOf(focusedId);
            int next = index < 0 ? (focusStep > 0 ? 0 : focusOrder.size() - 1)
                    : Math.floorMod(index + focusStep, focusOrder.size());
            focusedId = focusOrder.get(next);
            focusVisible = true;
        }
        focusStep = 0;
        roundingFaces = 0;
        focusOrder.clear();
        typingDrawn = false;
        tooltip = null;
    }

    public void endFrame() {
        if (released) activeId = null;
        if (secondaryReleased) secondaryId = null;
        pressed = false;
        released = false;
        secondaryPressed = false;
        secondaryReleased = false;
        activate = false;
        scroll = 0;
        if (!typingDrawn) typing = null;
    }

    public void mousePressed() {
        pressed = true;
        focusVisible = false;
        focusedId = null;
    }

    public void mouseReleased() { released = true; }

    /** The right or the middle mouse button. They move the camera, and the right one opens menus. */
    public void secondaryPressed(boolean middle) {
        secondaryPressed = true;
        this.middle = middle;
    }

    public void secondaryReleased() { secondaryReleased = true; }

    public void scrolled(float amount) { scroll += amount; }

    public void moveFocus(boolean forward) { focusStep = forward ? 1 : -1; }

    /** Uses the focused control. Returns false when nothing is focused. */
    public boolean activateFocused() {
        if (!focusVisible || focusedId == null) return false;
        activate = true;
        return true;
    }

    /** Moves the keyboard to a control, for example to the text field of a dialog that just opened. */
    public void focus(String id) {
        focusedId = id;
        focusVisible = false;
    }

    /** The text field that receives the keyboard, or null. */
    public TextField typingField() { return typing; }

    /** Controls drawn while this is off do not react. Used for everything behind a dialog. */
    public void setInputEnabled(boolean enabled) { inputEnabled = enabled; }

    // ---- State for pages -------------------------------------------------------------------------------------

    public float scale() { return scale; }
    /** The next smaller length without a part of a pixel. Pictures of this size can lie side by side without a gap. */
    public float wholePixels(float points) { return (float) Math.floor(points * scale + 0.001F) / scale; }
    public float width() { return canvas.width() / scale; }
    public float height() { return canvas.height() / scale; }
    public float deltaSeconds() { return deltaSeconds; }
    public Theme.Tones accent() {
        Theme.Accent accent = UiSettings.getAccent();
        return linked == null ? new Theme.Tones(accent.base, accent.light) : linked.tones();
    }

    public void setAlpha(float alpha) { this.alpha = alpha; }

    /** Moves everything drawn from now on, and the mouse area of the controls with it. */
    public void setOffsetY(float offsetY) { this.offsetY = offsetY; }

    /** Finished texts of one language. Another language or resource pack comes with another object. */
    private record Words(Language language, Map<String, String> known) {}
    private static volatile Words words = new Words(null, Map.of());

    public static String t(String key, Object... args) {
        if (args.length > 0) return Text.translatable("opmatica.ui." + key, args).getString();
        Words now = words;
        if (now.language != Language.getInstance()) words = now = new Words(Language.getInstance(), new ConcurrentHashMap<>());
        return now.known.computeIfAbsent(key, name -> Text.translatable("opmatica.ui." + name).getString());
    }

    /** Moves a stored value towards the target and returns it. The first call starts at the target. */
    public float animate(String id, float target, float speed) {
        Float current = animations.get(id);
        if (current == null || !UiSettings.isAnimations()) {
            animations.put(id, target);
            return target;
        }
        float next = current + (target - current) * (1 - (float) Math.exp(-speed * deltaSeconds));
        if (Math.abs(target - next) < 0.002F) next = target;
        animations.put(id, next);
        return next;
    }

    public void setAnimation(String id, float value) { animations.put(id, value); }

    public boolean hovered(Rect rect) {
        if (!inputEnabled || !rect.contains(mouseX, mouseY - offsetY)) return false;
        return clips.isEmpty() || clips.getLast().contains(mouseX, mouseY);
    }

    /** False when nothing of the area can be seen, so that long lists only draw what is in view. */
    public boolean visible(Rect rect) {
        if (clips.isEmpty()) return true;
        Rect clip = clips.getLast();
        return rect.bottom() + offsetY > clip.y() && rect.y() + offsetY < clip.bottom();
    }

    // ---- Drawing in points -----------------------------------------------------------------------------------

    private int px(float points) { return Math.round(points * scale); }
    private int pxY(float points) { return Math.round((points + offsetY) * scale); }
    private int tint(int color) { return Theme.withAlpha(color, alpha); }
    private int surface(int color) { return tint(linked == null ? color : linked.surface(color)); }
    private int ink(int color) { return tint(linked == null ? color : linked.ink(color)); }

    /** Controls have round ends in the look of the other mods. */
    private float corner(Rect r, float radius) { return linked == null ? radius : r.h() / 2; }

    /** The window itself. */
    public void window(Rect r, float radius) {
        if (linked == null) {
            shadow(r, radius, 34, 0x80000000);
            rounded(r, radius, Theme.WINDOW);
            return;
        }
        canvas.fill(0, 0, canvas.width(), canvas.height(), 0x50000000);
        int x = px(r.x()), y = pxY(r.y());
        canvas.background(x, y, px(r.right()) - x, pxY(r.bottom()) - y, px(radius), linked);
    }

    /** Something that lies above the pages. */
    public void popup(Rect r, float radius, float blur, int shadow) {
        shadow(r, radius, blur, shadow);
        rounded(r, radius, linked == null ? Theme.POPUP : linked.popup());
        outline(r, radius, 0.7F, Theme.EDGE);
    }

    public void rounded(Rect r, float radius, int color) { gradient(r, radius, color, color); }

    public void gradient(Rect r, float radius, int topLeft, int bottomRight) {
        int x = px(r.x()), y = pxY(r.y());
        canvas.roundRect(x, y, px(r.right()) - x, pxY(r.bottom()) - y, px(radius), surface(topLeft), surface(bottomRight));
    }

    public void outline(Rect r, float radius, float thickness, int color) {
        // Lyricly has no edges around its shapes.
        if (linked != null && (color == Theme.EDGE || color == Theme.HAIRLINE)) return;
        int x = px(r.x()), y = pxY(r.y());
        canvas.roundOutline(x, y, px(r.right()) - x, pxY(r.bottom()) - y, px(radius),
                Math.max(1, px(thickness)), tint(color));
    }

    public void shadow(Rect r, float radius, float blur, int color) {
        int x = px(r.x()), y = pxY(r.y());
        canvas.shadow(x, y, px(r.right()) - x, pxY(r.bottom()) - y, px(radius), px(blur), tint(color));
    }

    public void line(float x, float y, float w) {
        canvas.fill(px(x), pxY(y), px(x + w) - px(x), 1, surface(Theme.HAIRLINE));
    }

    public void clip(Rect r) {
        // Clips stay in place while the content inside them moves.
        clips.add(clips.isEmpty() ? r : clips.getLast().intersection(r));
        canvas.pushClip(px(r.x()), px(r.y()), px(r.right()) - px(r.x()), px(r.bottom()) - px(r.y()));
    }

    public void unclip() {
        clips.removeLast();
        canvas.popClip();
    }

    /** A text and the room for it. */
    private record Space(String text, TextStyle style, float width) {}
    // Measuring letters takes longer than everything else in a frame, and nearly all texts stay the same.
    private final Map<Space, Float> widths = new HashMap<>();
    private final Map<Space, String> fitted = new HashMap<>();
    private final Map<Space, List<Line>> wrapped = new HashMap<>();

    private void forgetTexts() {
        widths.clear();
        fitted.clear();
        wrapped.clear();
    }

    private static <T> T remember(Map<Space, T> known, String text, TextStyle style, float width, Supplier<T> calculate) {
        // Enough for every page. While something changes its size, each frame brings others.
        if (known.size() > MAX_TEXTS) known.clear();
        return known.computeIfAbsent(new Space(text, style, width), key -> calculate.get());
    }

    public float textWidth(String text, TextStyle style) { return remember(widths, text, style, 0, () -> measure(text, style)); }

    private float measure(String text, TextStyle style) {
        return canvas.textWidth(text, style.face, style.face.fit(style.size * scale)) / scale;
    }

    /** Draws one line. {@code centerY} is the middle of the capital letters. */
    public void text(String text, TextStyle style, float x, float centerY, int color) {
        int size = style.face.fit(style.size * scale);
        canvas.text(text, style.face, size, px(x), pxY(centerY) + Math.round(size * 0.36F), ink(color));
    }

    /** Draws one line and shortens it with an ellipsis when it does not fit. */
    public void textFit(String text, TextStyle style, float x, float centerY, float maxWidth, int color) {
        String fitted = fit(text, style, maxWidth);
        text(fitted, style, x, centerY, color);
        explain(text, fitted, style, x, centerY);
    }

    /** Whatever had to be shortened can be read in full under the mouse. */
    private void explain(String text, String fitted, TextStyle style, float x, float centerY) {
        if (fitted.equals(text) || tooltip != null) return;
        tooltip(text, new Rect(x, centerY - style.size * 0.7F, textWidth(fitted, style), style.size * 1.4F), text);
    }

    public void textRight(String text, TextStyle style, float right, float centerY, int color) {
        text(text, style, right - textWidth(text, style), centerY, color);
    }

    public void textCentered(String text, TextStyle style, float centerX, float centerY, float maxWidth, int color) {
        String fitted = fit(text, style, maxWidth);
        float x = centerX - textWidth(fitted, style) / 2;
        text(fitted, style, x, centerY, color);
        explain(text, fitted, style, x, centerY);
    }

    private String fit(String text, TextStyle style, float maxWidth) {
        return remember(fitted, text, style, maxWidth, () -> shorten(text, style, maxWidth));
    }

    private String shorten(String text, TextStyle style, float maxWidth) {
        if (measure(text, style) <= maxWidth) return text;
        int low = 0, high = text.length();
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (measure(text.substring(0, middle).stripTrailing() + "…", style) <= maxWidth) low = middle;
            else high = middle - 1;
        }
        if (low > 0 && Character.isHighSurrogate(text.charAt(low - 1))) low--;
        return text.substring(0, low).stripTrailing() + "…";
    }

    /** Draws wrapped text whose first line is centred on {@code firstCenterY}. Returns the used height. */
    public float paragraph(String text, TextStyle style, float x, float firstCenterY, float maxWidth, int color) {
        float lineHeight = style.size * 1.4F;
        List<Line> lines = lines(text, style, maxWidth);
        for (int i = 0; i < lines.size(); i++) {
            textFit(text.substring(lines.get(i).start, lines.get(i).end), style, x, firstCenterY + i * lineHeight, maxWidth, color);
        }
        return lines.size() * lineHeight;
    }

    public float paragraphHeight(String text, TextStyle style, float maxWidth) {
        return lines(text, style, maxWidth).size() * style.size * 1.4F;
    }

    /** Part of a wrapped text. The space or line break behind it belongs to no line. */
    private record Line(int start, int end) {}

    private List<Line> lines(String text, TextStyle style, float maxWidth) {
        return remember(wrapped, text, style, maxWidth, () -> split(text, style, maxWidth));
    }

    private List<Line> split(String text, TextStyle style, float maxWidth) {
        List<Line> lines = new ArrayList<>();
        for (int start = 0; start <= text.length(); ) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            addLines(lines, text, start, end, style, maxWidth);
            start = end + 1;
        }
        return lines;
    }

    private void addLines(List<Line> lines, String text, int start, int end, TextStyle style, float maxWidth) {
        int fitting = start, next = wordEnd(text, start, end);
        while (true) {
            if (measure(text.substring(start, next), style) <= maxWidth) {
                fitting = next;
                if (next == end) break;
                next = wordEnd(text, next + 1, end);
            } else if (fitting > start) {
                lines.add(new Line(start, fitting));
                start = fitting = fitting + 1;
            } else {
                // A single word that is wider than the line.
                int cut = start + Character.charCount(text.codePointAt(start));
                while (cut < next) {
                    int longer = cut + Character.charCount(text.codePointAt(cut));
                    if (measure(text.substring(start, longer), style) > maxWidth) break;
                    cut = longer;
                }
                lines.add(new Line(start, cut));
                start = fitting = cut;
                if (start == end) return;
            }
        }
        lines.add(new Line(start, end));
    }

    private static int wordEnd(String text, int from, int end) {
        int space = text.indexOf(' ', from);
        return space < 0 || space > end ? end : space;
    }

    /** The face of a player with round corners. Its pixels stay sharp at every size. */
    public void face(PixelImage face, Rect area, float radius) {
        int size = px(area.w());
        Face key = new Face(face, size);
        PixelImage drawn = faces.get(key);
        if (drawn == null) {
            // Many new ones at once appear one after the other within a few frames.
            if (roundingFaces > FACE_NANOS_PER_FRAME) return;
            long start = System.nanoTime();
            faces.put(key, drawn = roundFace(face, size, radius * scale));
            roundingFaces += System.nanoTime() - start;
        }
        canvas.image(drawn, px(area.x()), pxY(area.y()), size, size, tint(Theme.WHITE));
    }

    private static PixelImage roundFace(PixelImage face, int size, float radius) {
        int samples = 4;
        int[] pixels = new int[size * size];
        for (int i = 0; i < pixels.length; i++) {
            int red = 0, green = 0, blue = 0, inside = 0;
            for (int j = 0; j < samples * samples; j++) {
                float x = i % size + (j % samples + 0.5F) / samples, y = i / size + (j / samples + 0.5F) / samples;
                float cornerX = Math.max(0, Math.max(radius - x, x - size + radius)), cornerY = Math.max(0, Math.max(radius - y, y - size + radius));
                if (cornerX * cornerX + cornerY * cornerY > radius * radius) continue;
                int color = face.pixel((int) (x * face.width() / size), (int) (y * face.height() / size));
                red += color >> 16 & 0xFF;
                green += color >> 8 & 0xFF;
                blue += color & 0xFF;
                inside++;
            }
            if (inside > 0) pixels[i] = inside * 255 / (samples * samples) << 24 | red / inside << 16 | green / inside << 8 | blue / inside;
        }
        return new PixelImage(size, size, pixels);
    }

    /** Draws the picture as large as possible in the middle of the area. */
    public void image(PixelImage image, Rect area) {
        float factor = Math.min(area.w() / image.width(), area.h() / image.height());
        float w = image.width() * factor, h = image.height() * factor;
        int x = px(area.centerX() - w / 2), y = pxY(area.centerY() - h / 2);
        canvas.image(image, x, y, px(w), px(h), tint(Theme.WHITE));
    }

    /** Draws a picture that changes often. All pictures of a slot share one texture. */
    public void liveImage(String slot, PixelImage image, Rect area) {
        int x = px(area.x()), y = pxY(area.y());
        canvas.liveImage(slot, image, x, y, px(area.right()) - x, pxY(area.bottom()) - y, tint(Theme.WHITE));
    }

    public void item(ItemStack stack, float centerX, float centerY, float size) {
        // Items can't be faded in, so they appear in the middle of the transition.
        if (alpha > 0.5F) canvas.item(stack, px(centerX - size / 2), pxY(centerY - size / 2), px(size));
    }

    public void icon(Icon icon, float centerX, float centerY, float size, int color) {
        int pixels = FontFace.ICONS.fit(size * scale);
        // Lucide glyphs fill the em square, which starts at the baseline.
        canvas.text(icon.glyph, FontFace.ICONS, pixels, Math.round(centerX * scale - pixels / 2F),
                Math.round((centerY + offsetY) * scale + pixels / 2F), ink(color));
    }

    // ---- Controls --------------------------------------------------------------------------------------------

    /** Whether the right mouse button went down on an area. */
    public boolean secondaryClicked(Rect r) { return secondaryPressed && !middle && hovered(r); }

    /** Where something of a scrolled page is in the window. */
    public Rect inWindow(Rect r) { return new Rect(r.x(), r.y() + offsetY, r.w(), r.h()); }

    /** Makes an area clickable. Every control is built on this. */
    public boolean clickable(String id, Rect r, float focusRadius) {
        if (!inputEnabled) return false;
        focusOrder.add(id);
        boolean hovered = hovered(r);
        boolean focused = focusVisible && id.equals(focusedId);
        if (hovered) canvas.showPointerCursor();
        if (focused) outline(r.inset(-3), focusRadius + 3, 2, accent().light());
        if (hovered && pressed) activeId = id;
        boolean clicked = released && hovered && id.equals(activeId) || focused && activate;
        if (clicked) clickSound.run();
        return clicked;
    }

    /**
     * What the mouse did on a free area since the last frame, in points.
     *
     * @param turnX   movement with the left button held
     * @param moveX   movement with another button held
     * @param middle  the other button is the middle one
     * @param clicked the left button was used without moving
     * @param pressed the left button went down in this frame
     * @param dragged the left button is held or just released, and the mouse has moved since it went down
     * @param dropped the left button was released in this frame, no matter where
     * @param x       position of the mouse in the area from 0 to 1
     */
    public record Pointer(float turnX, float turnY, float moveX, float moveY, boolean middle, float zoom, boolean clicked,
                          boolean pressed, boolean dragged, boolean dropped, boolean hovered, float x, float y) {}

    public Pointer pointer(String id, Rect r) {
        takeWheel(r);
        boolean hovered = hovered(r);
        if (hovered && pressed) {
            activeId = id;
            dragDistance = 0;
        }
        if (hovered && secondaryPressed) secondaryId = id;
        boolean turning = id.equals(activeId) && !pressed, moving = id.equals(secondaryId) && !secondaryPressed;
        if (turning) dragDistance += Math.abs(dragX) + Math.abs(dragY);
        float zoom = hovered ? scroll : 0;
        if (hovered) scroll = 0;
        return new Pointer(turning ? dragX : 0, turning ? dragY : 0, moving ? dragX : 0, moving ? dragY : 0, middle, zoom,
                released && hovered && id.equals(activeId) && dragDistance < 4,
                hovered && pressed, id.equals(activeId) && dragDistance >= 4, released && id.equals(activeId), hovered,
                (mouseX - r.x()) / r.w(), (mouseY - offsetY - r.y()) / r.h());
    }

    /**
     * Something the mouse has picked up in an area.
     *
     * @param fromX   where it was picked up, from 0 to 1
     * @param x       where the mouse is now, below 0 or above 1 outside of the area
     * @param dropped the button was released in this frame
     * @param moved   false as long as this may still be a simple click
     */
    public record Grab(float fromX, float fromY, float x, float y, boolean dropped, boolean moved) {}

    /** Lets the mouse pick up and drop things in an area. Returns null while nothing is held. */
    public Grab grab(String id, Rect r) {
        float x = (mouseX - r.x()) / r.w(), y = (mouseY - offsetY - r.y()) / r.h();
        if (hovered(r)) {
            canvas.showPointerCursor();
            if (pressed) {
                activeId = id;
                dragDistance = 0;
                grabX = x;
                grabY = y;
            }
        }
        if (!id.equals(activeId) || !inputEnabled) return null;
        if (!pressed) dragDistance += Math.abs(dragX) + Math.abs(dragY);
        return new Grab(grabX, grabY, x, y, released, dragDistance >= 4);
    }

    /** Horizontal slider for whole numbers. Returns the new value. */
    public int slider(String id, Rect r, int value, int min, int max) {
        if (max <= min) return min;
        takeWheel(r);
        if (inputEnabled && hovered(r) && pressed) activeId = id;
        float knob = 18, travel = r.w() - knob;
        if (id.equals(activeId) && inputEnabled) {
            float part = Math.clamp((mouseX - r.x() - knob / 2) / travel, 0, 1);
            value = min + Math.round(part * (max - min));
        } else if (hovered(r) && scroll != 0) {
            value += scroll > 0 ? 1 : -1;
            scroll = 0;
        }
        value = Math.clamp(value, min, max);
        float x = r.x() + travel * (value - min) / (max - min);
        rounded(new Rect(r.x(), r.centerY() - 2, r.w(), 4), 2, Theme.CONTROL_HOVER);
        rounded(new Rect(r.x(), r.centerY() - 2, x - r.x() + knob / 2, 4), 2, accent().base());
        rounded(new Rect(x, r.centerY() - knob / 2, knob, knob), knob / 2, Theme.WHITE);
        if (hovered(r)) canvas.showPointerCursor();
        return value;
    }

    private float hover(String id, Rect r) { return animate(id + "/hover", hovered(r) ? 1 : 0, 16); }

    public void card(Rect r) {
        rounded(r, 14, Theme.CARD);
        outline(r, 14, 0.7F, Theme.HAIRLINE);
    }

    public boolean cardButton(String id, Rect r) {
        rounded(r, 14, Theme.mix(Theme.CARD, Theme.CARD_HOVER, hover(id, r)));
        outline(r, 14, 0.7F, Theme.HAIRLINE);
        return clickable(id, r, 14);
    }

    public enum ButtonStyle { ACCENT, NEUTRAL, WHITE, DANGER }

    public float buttonWidth(String label) { return textWidth(label, TextStyle.LABEL) + 32; }

    public boolean button(String id, Rect r, String label, ButtonStyle style) {
        float hover = hover(id, r);
        float radius = corner(r, 9);
        int foreground = Theme.WHITE;
        // The accent colour belongs to switches and sliders there.
        if (linked != null && style == ButtonStyle.ACCENT) style = ButtonStyle.WHITE;
        switch (style) {
            case ACCENT -> rounded(r, radius, Theme.mix(accent().base(), Theme.mix(accent().base(), Theme.WHITE, 0.12F), hover));
            case DANGER -> rounded(r, radius, Theme.mix(Theme.DANGER, Theme.mix(Theme.DANGER, Theme.WHITE, 0.12F), hover));
            case NEUTRAL -> rounded(r, radius, Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover));
            case WHITE -> {
                rounded(r, radius, Theme.mix(Theme.WHITE, 0xFFE4E4E8, hover));
                foreground = 0xFF1C1C1E;
            }
        }
        textCentered(label, TextStyle.LABEL, r.centerX(), r.centerY(), r.w() - 16, foreground);
        return clickable(id, r, radius);
    }

    /** The large button that finishes a page. */
    public boolean mainButton(String id, Rect r, String label, boolean enabled) {
        float radius = corner(r, 14);
        if (!enabled) rounded(r, radius, Theme.CONTROL);
        else if (linked != null) rounded(r, radius, Theme.mix(Theme.WHITE, 0xFFE4E4E8, hover(id, r)));
        else gradient(r, radius, accent().light(), accent().base());
        int color = !enabled ? Theme.TEXT_SECONDARY : linked != null ? 0xFF1C1C1E : Theme.WHITE;
        textCentered(label, TextStyle.HEADLINE, r.centerX(), r.centerY(), r.w() - 20, color);
        return enabled && clickable(id, r, radius);
    }

    /** Mouse movement since the last frame in points. */
    public float dragX() { return dragX; }
    public float dragY() { return dragY; }

    /** Button of a panel: icon and label side by side. */
    public boolean actionButton(String id, Rect r, Icon icon, String label, boolean enabled) {
        float hover = enabled ? hover(id, r) : 0;
        rounded(r, corner(r, 9), Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover));
        int color = enabled ? Theme.TEXT : 0xFF636368;
        if (icon == null) {
            textCentered(label, TextStyle.LABEL, r.centerX(), r.centerY(), r.w() - 12, color);
        } else {
            icon(icon, r.x() + 18, r.centerY(), 16, enabled ? Theme.TEXT_SECONDARY : color);
            textFit(label, TextStyle.LABEL, r.x() + 33, r.centerY(), r.w() - 41, color);
        }
        return enabled && clickable(id, r, corner(r, 9));
    }

    public boolean iconButton(String id, Rect r, Icon icon, boolean enabled) {
        float hover = enabled ? hover(id, r) : 0;
        rounded(r, corner(r, 9), Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover));
        icon(icon, r.centerX(), r.centerY(), r.h() * 0.52F, enabled ? Theme.TEXT : 0xFF636368);
        return enabled && clickable(id, r, corner(r, 9));
    }

    /** A button without a background of its own, explained by a tooltip. {@code color} is that of the icon. */
    public boolean quietButton(String id, Rect r, Icon icon, String tooltip, int color, boolean enabled) {
        float hover = enabled ? hover(id, r) : 0;
        rounded(r, corner(r, 9), Theme.withAlpha(Theme.CONTROL_HOVER, hover));
        icon(icon, r.centerX(), r.centerY(), 18, enabled ? Theme.mix(color, Theme.WHITE, hover * 0.4F) : 0xFF55555B);
        tooltip(id, r, tooltip);
        return enabled && clickable(id, r, corner(r, 9));
    }

    /** Explains a control after the mouse has rested on it for a moment. */
    public void tooltip(String id, Rect r, String text) {
        if (!hovered(r)) return;
        if (!id.equals(tooltipId)) tooltipTime = 0;
        tooltipId = id;
        tooltip = text;
        tooltipFor = new Rect(r.x(), r.y() + offsetY, r.w(), r.h());
    }

    /** Draws the tooltip above everything else. Call it at the end of a frame. */
    public void renderTooltip() {
        if (tooltip == null) {
            tooltipId = "";
            return;
        }
        tooltipTime += deltaSeconds;
        float shown = Math.clamp((tooltipTime - 0.3F) * 8, 0, 1);
        if (shown == 0) return;
        float w = textWidth(tooltip, TextStyle.CAPTION) + 18;
        float x = Math.clamp(tooltipFor.centerX() - w / 2, 6, Math.max(6, width() - w - 6));
        float y = tooltipFor.bottom() + 6;
        if (y + 26 > height()) y = tooltipFor.y() - 32;
        alpha = shown;
        Rect box = new Rect(x, y, w, 26);
        popup(box, 8, 10, 0x66000000);
        text(tooltip, TextStyle.CAPTION, x + 9, box.centerY(), Theme.TEXT);
        alpha = 1;
    }

    /** One of several values with an arrow on both sides. Returns -1 or 1 when the player goes back or on, otherwise 0. */
    public int selector(String id, Rect r, String value) {
        rounded(r, corner(r, 9), Theme.CONTROL);
        int step = 0;
        for (int side = -1; side <= 1; side += 2) {
            Rect arrow = new Rect(side < 0 ? r.x() : r.right() - r.h(), r.y(), r.h(), r.h());
            String arrowId = id + (side < 0 ? "/back" : "/next");
            rounded(arrow, corner(arrow, 9), Theme.withAlpha(Theme.CONTROL_HOVER, hover(arrowId, arrow)));
            icon(side < 0 ? Icon.CHEVRON_LEFT : Icon.CHEVRON_RIGHT, arrow.centerX(), arrow.centerY(), 16, Theme.TEXT_SECONDARY);
            if (clickable(arrowId, arrow, corner(arrow, 9))) step = side;
        }
        textCentered(value, TextStyle.LABEL, r.centerX(), r.centerY(), r.w() - 2 * r.h() - 2, Theme.TEXT);
        return step;
    }

    public static final float TOGGLE_WIDTH = 42;
    public static final float TOGGLE_HEIGHT = 25;

    /** Switch whose top left corner is given. Returns true when the value should flip. */
    public boolean toggle(String id, float x, float y, boolean value) {
        Rect r = new Rect(x, y, TOGGLE_WIDTH, TOGGLE_HEIGHT);
        float on = animate(id + "/on", value ? 1 : 0, 18);
        rounded(r, TOGGLE_HEIGHT / 2, Theme.mix(0xFF4A4A4F, accent().base(), on));
        float knob = TOGGLE_HEIGHT - 5;
        float knobX = x + 2.5F + on * (TOGGLE_WIDTH - 5 - knob);
        rounded(new Rect(knobX, y + 2.5F, knob, knob), knob / 2, Theme.WHITE);
        return clickable(id, r, TOGGLE_HEIGHT / 2);
    }

    public static final float CHECKBOX_INDENT = 32;

    /** Box to tick with a label that may have several lines. Returns the new value. */
    public boolean checkbox(String id, Rect r, String label, boolean value) {
        float on = animate(id + "/on", value ? 1 : 0, 22);
        Rect box = new Rect(r.x(), r.y(), 22, 22);
        rounded(box, 6, Theme.mix(Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover(id, r)), accent().base(), on));
        outline(box, 6, 1, 0x40FFFFFF);
        if (on > 0) icon(Icon.CHECK, box.centerX(), box.centerY(), 16, Theme.withAlpha(Theme.WHITE, on));
        paragraph(label, TextStyle.BODY, r.x() + CHECKBOX_INDENT, r.y() + 11, r.w() - CHECKBOX_INDENT, Theme.TEXT);
        return clickable(id, r, 6) != value;
    }

    /** Options are equally wide as long as every label fits, otherwise long labels get more room. */
    private float[] cells(String[] labels, float width) {
        float[] widths = new float[labels.length];
        float sum = 0, widest = 0;
        for (int i = 0; i < labels.length; i++) {
            widths[i] = textWidth(labels[i], TextStyle.LABEL) + 12;
            sum += widths[i];
            widest = Math.max(widest, widths[i]);
        }
        boolean equal = widest * labels.length <= width;
        for (int i = 0; i < labels.length; i++) {
            if (equal) widths[i] = width / labels.length;
            else if (sum <= width) widths[i] += (width - sum) / labels.length;
            else widths[i] *= width / sum;
        }
        return widths;
    }

    /** Row of exclusive options. Returns the selected index. */
    public int segmented(String id, Rect r, String[] labels, int selected) {
        rounded(r, corner(r, 9), Theme.CONTROL);
        float[] widths = cells(labels, r.w() - 4);
        // The mark slides from one option to the next, whatever their widths are.
        float position = animate(id + "/pos", selected, 18), x = r.x() + 2, markX = x;
        int before = Math.clamp((int) position, 0, labels.length - 1), after = Math.min(before + 1, labels.length - 1);
        for (int i = 0; i < before; i++) markX += widths[i];
        float part = position - before;
        Rect mark = new Rect(markX + part * widths[before], r.y() + 2, widths[before] + (widths[after] - widths[before]) * part, r.h() - 4);
        rounded(mark, corner(mark, 7.5F), Theme.SELECTED);
        int result = selected;
        for (int i = 0; i < labels.length; i++) {
            Rect option = new Rect(x, r.y() + 2, widths[i], r.h() - 4);
            textCentered(labels[i], TextStyle.LABEL, option.centerX(), option.centerY(), widths[i] - 8,
                    i == selected ? Theme.WHITE : Theme.TEXT_SECONDARY);
            if (clickable(id + "/" + i, option, corner(option, 7.5F))) result = i;
            x += widths[i];
        }
        return result;
    }

    /**
     * Single line text field.
     *
     * @param icon shown in front of the text, or null
     * @return true when enter was pressed
     */
    public boolean textField(String id, Rect r, TextField field, Icon icon, String placeholder) {
        boolean hovered = hovered(r);
        if (inputEnabled) {
            focusOrder.add(id);
            if (hovered && pressed) {
                focusedId = id;
                activeId = id;
            }
        }
        boolean focused = inputEnabled && id.equals(focusedId);
        if (focused) {
            typing = field;
            typingDrawn = true;
        }
        rounded(r, corner(r, 9), Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover(id, r)));
        if (focused) outline(r, corner(r, 9), 1.5F, accent().light());

        float left = r.x() + 12;
        if (icon != null) {
            icon(icon, r.x() + 17, r.centerY(), 15, Theme.TEXT_SECONDARY);
            left = r.x() + 32;
        }
        TextStyle style = TextStyle.BODY;
        float width = r.right() - 12 - left;
        if (id.equals(activeId) && inputEnabled) {
            field.moveTo(positionAt(field.text(), style, mouseX - left + field.scroll), !pressed);
        }
        float cursor = textWidth(field.text().substring(0, field.cursor()), style);
        field.scroll = Math.clamp(field.scroll, Math.max(0, cursor - width + 1), cursor);

        clip(new Rect(left - 1, r.y() + offsetY, width + 3, r.h()));
        if (field.text().isEmpty()) textFit(placeholder, style, left, r.centerY(), width, Theme.TEXT_SECONDARY);
        if (focused && field.selectionStart() != field.selectionEnd()) {
            float from = textWidth(field.text().substring(0, field.selectionStart()), style);
            float to = textWidth(field.text().substring(0, field.selectionEnd()), style);
            rounded(new Rect(left + from - field.scroll, r.centerY() - 10, to - from, 20), 3,
                    Theme.withAlpha(accent().base(), 0.55F));
        }
        text(field.text(), style, left - field.scroll, r.centerY(), Theme.TEXT);
        if (focused && time % 1.06F < 0.53F) {
            rounded(new Rect(left + cursor - field.scroll, r.centerY() - 9, 1.5F, 18), 0, Theme.WHITE);
        }
        unclip();
        return field.takeSubmitted() && focused;
    }

    /** Text field for several lines. The text moves up when it is longer than the field. */
    public void textArea(String id, Rect r, TextField field, String placeholder) {
        boolean hovered = hovered(r);
        if (inputEnabled) {
            focusOrder.add(id);
            if (hovered && pressed) {
                focusedId = id;
                activeId = id;
            }
        }
        boolean focused = inputEnabled && id.equals(focusedId);
        if (focused) {
            typing = field;
            typingDrawn = true;
        }
        rounded(r, 9, Theme.mix(Theme.CONTROL, Theme.CONTROL_HOVER, hover(id, r)));
        if (focused) outline(r, 9, 1.5F, accent().light());

        TextStyle style = TextStyle.BODY;
        float lineHeight = style.size * 1.4F, left = r.x() + 12, width = r.w() - 26;
        Rect view = new Rect(left - 1, r.y() + 6, width + 5, r.h() - 12);
        String text = field.text();
        List<Line> lines = lines(text, style, width);
        if (id.equals(activeId) && inputEnabled) {
            int line = Math.clamp((int) ((mouseY - offsetY - view.y() + field.scroll) / lineHeight), 0, lines.size() - 1);
            field.moveTo(positionIn(text, lines.get(line), style, mouseX - left), !pressed);
        }
        int cursorLine = lineAt(lines, field.cursor());
        if (field.lineSteps != 0) {
            int target = Math.clamp(cursorLine + field.lineSteps, 0, lines.size() - 1);
            float distance = textWidth(text.substring(lines.get(cursorLine).start, field.cursor()), style);
            field.moveTo(positionIn(text, lines.get(target), style, distance), field.lineStepsSelect);
            field.lineSteps = 0;
            cursorLine = target;
        }

        float most = Math.max(0, lines.size() * lineHeight - view.h());
        if (most > 0) {
            takeWheel(r);
            if (hovered) {
                field.scroll -= scroll * 36;
                scroll = 0;
            }
        }
        // The wheel may move the cursor out of view, but typing brings it back.
        if (field.scrolledTo != field.cursor()) {
            field.scroll = Math.clamp(field.scroll, Math.max(0, (cursorLine + 1) * lineHeight - view.h()), cursorLine * lineHeight);
            field.scrolledTo = field.cursor();
        }
        field.scroll = Math.clamp(field.scroll, 0, most);

        clip(new Rect(view.x(), view.y() + offsetY, view.w(), view.h()));
        if (text.isEmpty()) paragraph(placeholder, style, left, view.y() + lineHeight / 2, width, Theme.TEXT_SECONDARY);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            float center = view.y() + (i + 0.5F) * lineHeight - field.scroll;
            if (center < view.y() - lineHeight || center > view.bottom() + lineHeight) continue;
            int from = Math.max(line.start, field.selectionStart()), to = Math.min(line.end, field.selectionEnd());
            if (focused && from < to) {
                float x = left + textWidth(text.substring(line.start, from), style);
                rounded(new Rect(x, center - lineHeight / 2, textWidth(text.substring(from, to), style), lineHeight), 3,
                        Theme.withAlpha(accent().base(), 0.55F));
            }
            text(text.substring(line.start, line.end), style, left, center, Theme.TEXT);
            if (focused && i == cursorLine && time % 1.06F < 0.53F) {
                float x = left + textWidth(text.substring(line.start, Math.min(field.cursor(), line.end)), style);
                rounded(new Rect(x, center - 9, 1.5F, 18), 0, Theme.WHITE);
            }
        }
        unclip();
        if (most > 0) {
            float bar = Math.max(20, view.h() * view.h() / (lines.size() * lineHeight));
            rounded(new Rect(r.right() - 8, view.y() + (view.h() - bar) * field.scroll / most, 4, bar), 2, 0x40FFFFFF);
        }
    }

    private static int lineAt(List<Line> lines, int position) {
        int line = lines.size() - 1;
        while (line > 0 && lines.get(line).start > position) line--;
        return line;
    }

    private int positionIn(String text, Line line, TextStyle style, float distance) {
        return line.start + positionAt(text.substring(line.start, line.end), style, distance);
    }

    /** The gap between two characters that is closest to the given distance from the start. */
    private int positionAt(String text, TextStyle style, float distance) {
        int best = 0;
        float bestGap = Math.abs(distance);
        for (int i = 0; i < text.length(); ) {
            i += Character.charCount(text.codePointAt(i));
            float gap = Math.abs(measure(text.substring(0, i), style) - distance);
            if (gap > bestGap) break;
            best = i;
            bestGap = gap;
        }
        return best;
    }

    /** Round colour choice. */
    public boolean swatch(String id, float centerX, float centerY, float diameter, int color, boolean selected) {
        Rect r = new Rect(centerX - diameter / 2, centerY - diameter / 2, diameter, diameter);
        float ring = animate(id + "/ring", selected ? 1 : 0, 18);
        if (ring > 0) outline(r.inset(-4), diameter / 2 + 4, 2, Theme.withAlpha(Theme.WHITE, ring));
        rounded(r, diameter / 2, Theme.mix(color, Theme.mix(color, Theme.WHITE, 0.15F), hover(id, r)));
        outline(r, diameter / 2, 1, 0x40FFFFFF);
        return clickable(id, r, diameter / 2);
    }

    private void takeWheel(Rect r) {
        Rect area = new Rect(r.x(), r.y() + offsetY, r.w(), r.h());
        nextWheelAreas.add(clips.isEmpty() ? area : clips.getLast().intersection(area));
    }

    /**
     * Scroll position of a list inside a page. The page itself does not scroll while the mouse is over the list.
     * Has to be clipped with {@link #clipList}.
     */
    public float listArea(String id, Rect view, float contentHeight) {
        takeWheel(view);
        float position = scrollArea(id, view, contentHeight, hovered(view));
        if (hovered(view)) scroll = 0;
        return position;
    }

    /** Clips to an area of the page and moves the content of the list. Ends with {@link #unclipList}. */
    public void clipList(Rect view, float scrolled) {
        clip(new Rect(view.x(), view.y() + offsetY, view.w(), view.h()));
        offsetY -= scrolled;
    }

    public void unclipList(float scrolled) {
        offsetY += scrolled;
        unclip();
    }

    /** Scroll position for content that is taller than its view. Draws the scroll bar as well. */
    public float scrollArea(String id, Rect view, float contentHeight) {
        return scrollArea(id, view, contentHeight, inputEnabled && view.contains(mouseX, mouseY)
                && wheelAreas.stream().noneMatch(area -> area.contains(mouseX, mouseY)));
    }

    private float scrollArea(String id, Rect view, float contentHeight, boolean wheel) {
        float max = Math.max(0, contentHeight - view.h());
        float target = animations.getOrDefault(id + "/target", 0F);
        if (wheel) target -= scroll * 48;
        target = Math.clamp(target, 0, max);
        animations.put(id + "/target", target);
        float position = Math.clamp(animate(id + "/scroll", target, 20), 0, max);
        if (max > 0) {
            float barHeight = Math.max(28, view.h() * view.h() / contentHeight);
            float barY = view.y() + (view.h() - barHeight) * (position / max);
            rounded(new Rect(view.right() - 7, barY, 4, barHeight), 2, 0x40FFFFFF);
        }
        return position;
    }
}
