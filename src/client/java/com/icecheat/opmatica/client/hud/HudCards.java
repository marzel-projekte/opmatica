package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.cache.ClassLoading;
import com.icecheat.opmatica.client.config.ConfigData.HudPlace;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.hud.HudCard.Build;
import com.icecheat.opmatica.client.hud.HudCard.View;
import com.icecheat.opmatica.client.progress.BuildTracker;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.ui.core.LinkedLook;
import com.icecheat.opmatica.client.ui.page.MaterialsView;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.ui.screen.HudCanvas;
import com.icecheat.opmatica.client.ui.screen.HudPicture;
import com.icecheat.opmatica.client.ui.screen.OPMaticaScreen;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Shows progress and missing materials of the selected schematic during the game. With an open chat or container the
 * cards are above it and can be moved, just like those of OPPlus and Lyricly.
 */
public final class HudCards {
    /** Shorter movements of the mouse are a click. */
    private static final double DRAG_START = 3;
    private static final float SLIDE_MILLIS = 380, SLIDE_EDGE = 40;
    /** How long a picture of a card is used. Colours that run through the text need new ones more often, but nobody sees single steps. */
    private static final long PICTURE_MILLIS = 1000, FLOWING_PICTURE_MILLIS = 50;

    private static final MinecraftClient client = MinecraftClient.getInstance();
    private static final List<HudCard> cards = List.of(new ProgressCard(), new MaterialsCard());
    /** Where the cards of the last frame are. */
    private static final Map<HudCard, HudBox> shown = new LinkedHashMap<>();

    private static HudCard pressed;
    private static Click press;
    private static double grabX, grabY;
    private static boolean dragging;

    public static void register() {
        HudLink.register();
        // Below the chat, so that messages stay readable.
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Identifier.of("opmatica", "build_progress"), (context, tickCounter) -> {
            if (!interactive(client.currentScreen)) render(context);
            PasteCard.render(context);
            ContestClock.render(context);
        });
        ScreenEvents.AFTER_INIT.register((game, screen, width, height) -> {
            release();
            if (!interactive(screen)) return;
            ScreenEvents.remove(screen).register(closed -> release());
            ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> !press(current, click));
            ScreenMouseEvents.allowMouseDrag(screen).register((current, click, dx, dy) -> !drag(click.x(), click.y()));
            ScreenMouseEvents.allowMouseRelease(screen).register((current, click) -> click.button() != 0 || !drop(current));
            ScreenMouseEvents.allowMouseScroll(screen).register((current, x, y, horizontal, vertical) -> !scroll(x, y, vertical));
        });
    }

    /** Loads what the first card needs. Not for the main thread. */
    public static void loadClasses() {
        ClassLoading.load(HudCard.class, HudBox.class, HudCanvas.class, HudPicture.class, SchematicTile.class, MaterialsView.class);
        // The first comparison of a record costs several milliseconds.
        for (int i = 0; i < 2; i++) new View(new Build("", null), null, 0, 0, 0, 0, 0, 0, 0, false).equals(new View(new Build("", null), null, 0, 0, 0, 0, 0, 0, 0, false));
    }

    /** Draws the cards above the contents of an open chat or container. */
    public static void renderOver(Screen screen, DrawContext context) {
        if (!interactive(screen)) return;
        context.createNewRootLayer();
        render(context);
    }

    private static boolean interactive(Screen screen) { return screen instanceof ChatScreen || screen instanceof HandledScreen<?>; }

    /** Places of the visible cards for the other mods: x, y, width and height in GUI pixels. */
    static float[][] panels() {
        return Stream.concat(shown.values().stream(), Stream.ofNullable(PasteCard.box())).map(box -> new float[] {box.x(), box.y(), box.w(), box.h()}).toArray(float[][]::new);
    }

    /** The look that the menus take over from the leading mod, or null when OPMatica uses its own. */
    public static LinkedLook menuLook() {
        HudLink.update(false);
        if (HudLink.look() == null) return null;
        HudLook look = HudLook.current();
        return new LinkedLook(look.background(), look.accent());
    }

    private static Build build() {
        if (!HudSettings.materials() && !HudSettings.bar() || client.player == null || CreativeMode.isActive() || client.options.hudHidden
                || client.debugHudEntryList.isF3Enabled() || client.currentScreen instanceof OPMaticaScreen) return null;
        String name = BuildTracker.followedName();
        return name == null ? null : new Build(name, BuildTracker.followedProgress());
    }

    // ---- Drawing ---------------------------------------------------------------------------------------------

    private static void render(DrawContext context) {
        HudLink.update(false);
        Build build = build();
        arrange(build);
        // Fonts and models only change while something else than the game itself is open.
        boolean keep = HudPicture.canShow(context) && client.getOverlay() == null && (client.currentScreen == null || interactive(client.currentScreen));
        HudLook look = HudLook.current();
        float scale = HudSettings.scale();
        for (HudCard card : cards) {
            HudBox box = shown.get(card);
            if (box == null) {
                card.since = 0;
                card.picture = null;
                card.x.forget();
                card.y.forget();
                card.height.forget();
                continue;
            }
            boolean moved = dragging && card == pressed;
            if (moved) {
                card.x.set(box.x());
                card.y.set(box.y());
            }
            float target = box.h() / scale, height = card.height.to(target);
            float x = card.x.to(box.x()) + slide(card, box), y = card.y.to(box.y());
            View view = new View(build, look, HudSettings.opacity(), x, y, height, target, scale, client.getWindow().getScaleFactor(), moved);
            Consumer<DrawContext> drawing = output -> HudCanvas.draw(output, look, view.opacity(), x, y, scale, canvas -> {
                canvas.panel(HudCard.WIDTH, height, HudCard.RADIUS);
                if (height != target) canvas.clip(HudCard.WIDTH, height);
                card.render(canvas, build, target);
                if (height != target) canvas.endClip();
                if (moved) canvas.outline(HudCard.WIDTH, height, HudCard.RADIUS);
            });
            if (!keep) {
                card.picture = null;
                drawing.accept(context);
                continue;
            }
            long now = System.currentTimeMillis(), age = now - card.drawn;
            if (card.picture == null || !view.equals(card.view) || age < 0 || age >= (look.flow().length > 0 ? FLOWING_PICTURE_MILLIS : PICTURE_MILLIS)) {
                card.picture = HudPicture.of(drawing);
                card.view = view;
                card.drawn = now;
            }
            card.picture.show(context);
        }
    }

    /** Cards next to the edge of the screen glide in when they come up. Returns the distance to their place. */
    private static float slide(HudCard card, HudBox box) {
        long now = System.currentTimeMillis();
        if (card.since == 0) card.since = now;
        float t = (now - card.since) / SLIDE_MILLIS, width = client.getWindow().getScaledWidth();
        boolean left = box.x() < SLIDE_EDGE;
        if (t < 0 || t >= 1 || !left && box.right() < width - SLIDE_EDGE) return 0;
        float rest = (1 - t) * (1 - t) * (1 - t);
        return left ? -rest * (box.right() + 12) : rest * (width - box.x() + 12);
    }

    /** Cards that the player has moved stay there. The others look for a free place at their spot. */
    private static void arrange(Build build) {
        shown.clear();
        if (build == null) return;
        float width = client.getWindow().getScaledWidth(), height = client.getWindow().getScaledHeight(), scale = HudSettings.scale();
        List<HudBox> taken = HudLink.panels();
        for (HudCard card : cards.stream().sorted(Comparator.comparing(card -> card.place() == null)).toList()) {
            if (!card.visible(build)) continue;
            HudPlace place = card.place();
            float w = HudCard.WIDTH * scale;
            HudBox box;
            if (place == null) {
                box = HudBox.free(card.spot(), width, height, w, card.leastHeight(build) * scale, room -> card.height(build, room / scale) * scale, taken);
            } else {
                float h = card.height(build, height / scale) * scale;
                box = new HudBox(place.right ? width - w - place.x : place.x, place.bottom ? height - h - place.y : place.y, w, h).inside(width, height);
            }
            shown.put(card, box);
            taken.add(box);
        }
    }

    // ---- Mouse -----------------------------------------------------------------------------------------------

    private static HudCard at(double x, double y) {
        for (Map.Entry<HudCard, HudBox> entry : shown.entrySet()) if (entry.getValue().contains(x, y)) return entry.getKey();
        return null;
    }

    /** A pressed button may be the start of a movement, so the screen only gets the click once it is released. */
    private static boolean press(Screen screen, Click click) {
        release();
        // With an item in the hand the mouse belongs to the inventory.
        if (click.button() != 0 || screen instanceof HandledScreen<?> container && !container.getScreenHandler().getCursorStack().isEmpty()) return false;
        HudCard card = at(click.x(), click.y());
        if (card == null) return false;
        pressed = card;
        press = click;
        grabX = click.x() - shown.get(card).x();
        grabY = click.y() - shown.get(card).y();
        return true;
    }

    private static boolean drag(double x, double y) {
        if (pressed == null) return false;
        HudBox box = shown.get(pressed);
        dragging |= Math.hypot(x - press.x(), y - press.y()) >= DRAG_START;
        if (!dragging || box == null) return true;
        HudLink.update(true);
        List<HudBox> others = new ArrayList<>(HudLink.panels());
        shown.forEach((card, place) -> { if (card != pressed) others.add(place); });
        float width = client.getWindow().getScaledWidth(), height = client.getWindow().getScaledHeight();
        HudBox moved = new HudBox((float) (x - grabX), (float) (y - grabY), box.w(), box.h()).snap(others).inside(width, height);
        // Measured from the nearer edges, the card stays in its corner when the window changes.
        HudPlace place = new HudPlace();
        place.right = moved.x() > (width - moved.w()) / 2;
        place.bottom = moved.y() > (height - moved.h()) / 2;
        place.x = place.right ? width - moved.right() : moved.x();
        place.y = place.bottom ? height - moved.bottom() : moved.y();
        pressed.moveTo(place);
        shown.put(pressed, moved);
        return true;
    }

    /** Returns whether a card was moved. */
    private static boolean drop(Screen screen) {
        if (pressed == null) return false;
        Click click = press;
        boolean moved = dragging;
        release();
        // The cards have no use for a click, so whatever is below gets it.
        if (!moved) screen.mouseClicked(click, false);
        return moved;
    }

    private static void release() {
        if (dragging) ConfigManager.save();
        pressed = null;
        press = null;
        dragging = false;
    }

    private static boolean scroll(double x, double y, double amount) {
        HudCard card = at(x, y);
        Build build = card == null || amount == 0 ? null : build();
        if (build == null) return false;
        // Without Shift the wheel always changes the size, otherwise a long list could not be resized at all.
        if (client.isShiftPressed() && card.scroll(build, amount > 0 ? -1 : 1)) {
            card.picture = null;
            return true;
        }
        HudLink.update(true);
        HudSettings.setScalePercent(HudSettings.scalePercent() + (amount > 0 ? HudSettings.SCALE_STEP : -HudSettings.SCALE_STEP));
        ConfigManager.save();
        return true;
    }

    private HudCards() {}
}
