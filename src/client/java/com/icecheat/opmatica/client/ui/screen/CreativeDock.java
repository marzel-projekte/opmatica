package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.hud.HudCards;
import com.icecheat.opmatica.client.ui.HubView;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.LinkedLook;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.util.Window;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** The bar below the buttons of Minecraft's own menu. Its tiles are real buttons, so keyboard and narrator work as usual. */
public final class CreativeDock {
    public enum Tone { NORMAL, MAIN, LEAVE }

    /** Sizes in points. */
    private static final float TILE_WIDTH = 88, TILE_HEIGHT = 50, PADDING = 7, GROUP_GAP = 11, MARGIN = 6;

    // One bar at a time is on screen, and it keeps its masks until the menu closes.
    private static final PatchTextures PATCHES = new PatchTextures();
    private static final ImageTextures IMAGES = new ImageTextures();

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Ui ui = new Ui();
    private final Screen screen;
    private final Runnable refresh;
    private final List<Tile> tiles = new ArrayList<>();
    private int groups = 1;
    private float scale = 1;
    private long lastFrameNanos;

    /** @param refresh runs before every frame */
    public CreativeDock(Screen screen, Runnable refresh) {
        this.screen = screen;
        this.refresh = refresh;
        ui.setAnimation("open", 0);
    }

    public ButtonWidget add(Icon icon, Text label, Tone tone, ButtonWidget.PressAction action) {
        Tile tile = new Tile(icon, label, tone, groups - 1, action);
        tiles.add(tile);
        return tile;
    }

    public void nextGroup() { groups++; }

    public void show() {
        Screens.getButtons(screen).addAll(tiles);
        update();
        ScreenEvents.beforeRender(screen).register((shown, context, mouseX, mouseY, delta) -> update());
        // The frame that is still being built may use the masks.
        ScreenEvents.remove(screen).register(closed -> client.send(PATCHES::close));
    }

    private void update() {
        refresh.run();
        Window window = client.getWindow();
        float factor = window.getScaleFactor();
        int below = 0;
        for (ClickableWidget widget : Screens.getButtons(screen)) {
            boolean central = widget.getX() <= screen.width / 2 && widget.getRight() >= screen.width / 2;
            if (!(widget instanceof Tile) && widget.visible && central) below = Math.max(below, widget.getBottom());
        }
        float width = tiles.size() * TILE_WIDTH + (groups - 1) * GROUP_GAP + 2 * PADDING, height = TILE_HEIGHT + 2 * PADDING;
        float fitting = Math.min(window.getFramebufferWidth() / (width + 2 * MARGIN), (screen.height - below) * factor / (height + 2 * MARGIN));
        float wanted = Math.min(HubView.scaleFor(window.getFramebufferWidth(), window.getFramebufferHeight()), Math.max(0.6F, fitting));
        if (wanted != scale) {
            PATCHES.close();
            scale = wanted;
        }

        // Buttons only know whole units of the game's own scale.
        float unit = scale / factor;
        int tileWidth = (int) (TILE_WIDTH * unit), tileHeight = Math.round(TILE_HEIGHT * unit);
        float gap = GROUP_GAP * unit, x = (screen.width - tiles.size() * tileWidth - (groups - 1) * gap) / 2;
        float y = Math.min(below + 2 * MARGIN * unit, screen.height - MARGIN * unit - height * unit) + PADDING * unit;
        for (int i = 0; i < tiles.size(); i++) {
            Tile tile = tiles.get(i);
            tile.setDimensionsAndPosition(tileWidth, tileHeight, Math.round(x + i * tileWidth + tile.group * gap), Math.round(y));
        }
    }

    private void draw(DrawContext context) {
        Window window = client.getWindow();
        long now = System.nanoTime();
        float delta = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1_000_000_000F;
        lastFrameNanos = now;
        int width = window.getFramebufferWidth(), height = window.getFramebufferHeight();
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(1F / window.getScaleFactor());
        LinkedLook linked = HudCards.menuLook();
        ui.setLinkedLook(linked);
        ui.beginFrame(new GuiCanvas(context, client.textRenderer, PATCHES, IMAGES, width, height, linked != null), scale,
                (float) (client.mouse.getX() * width / Math.max(1, window.getWidth())),
                (float) (client.mouse.getY() * height / Math.max(1, window.getHeight())), delta);
        float open = ui.animate("open", 1, 14);
        ui.setAlpha(open);
        ui.setOffsetY((1 - open) * 10);

        Rect first = area(tiles.getFirst()), last = area(tiles.getLast());
        ui.popup(new Rect(first.x(), first.y(), last.right() - first.x(), first.h()).inset(-PADDING), 16, 20, 0x80000000);
        for (int i = 0; i < tiles.size(); i++) {
            Tile tile = tiles.get(i);
            Rect r = area(tile);
            if (i > 0 && tiles.get(i - 1).group != tile.group) {
                float middle = (area(tiles.get(i - 1)).right() + r.x()) / 2;
                ui.rounded(new Rect(ui.wholePixels(middle), r.y() + 10, Math.max(1, Math.round(scale)) / scale, r.h() - 20), 0, Theme.EDGE);
            }
            drawTile(tile, r, "tile" + i);
        }
        ui.setAlpha(1);
        ui.setOffsetY(0);
        ui.renderTooltip();
        ui.endFrame();
        context.getMatrices().popMatrix();
    }

    private void drawTile(Tile tile, Rect r, String id) {
        boolean keyboard = tile.isFocused() && client.getNavigationType().isKeyboard();
        float hover = ui.animate(id, tile.active && (tile.isHovered() || keyboard) ? 1 : 0, 16);
        boolean main = tile.tone == Tone.MAIN && tile.active;
        int color = tile.active ? Theme.TEXT : 0xFF636368;
        if (main && !ui.isLinked()) {
            ui.gradient(r, 11, Theme.mix(ui.accent().light(), Theme.WHITE, hover * 0.15F), ui.accent().base());
        } else if (main) {
            // Lyricly keeps its colour for switches, its main buttons are white.
            ui.rounded(r, 11, Theme.mix(Theme.WHITE, 0xFFE4E4E8, hover));
            color = 0xFF1C1C1E;
        } else {
            ui.rounded(r, 11, Theme.withAlpha(tile.tone == Tone.LEAVE ? Theme.DANGER : Theme.CONTROL_HOVER, hover));
        }
        if (keyboard) ui.outline(r, 11, 2, ui.accent().light());
        int icon = main || !tile.active ? color : tile.tone == Tone.LEAVE ? Theme.mix(0xFFFF6961, Theme.WHITE, hover) : Theme.mix(ui.accent().light(), Theme.WHITE, hover);
        ui.icon(tile.icon, r.centerX(), r.y() + 18 - hover, 20, icon);
        ui.textCentered(tile.getMessage().getString(), TextStyle.CAPTION, r.centerX(), r.bottom() - 11, r.w() - 4, color);
    }

    /** Where a button is, in points. */
    private Rect area(Tile tile) {
        float points = client.getWindow().getScaleFactor() / scale;
        return new Rect(tile.getX() * points, tile.getY() * points, tile.getWidth() * points, tile.getHeight() * points);
    }

    private final class Tile extends ButtonWidget {
        private final Icon icon;
        private final Tone tone;
        private final int group;

        Tile(Icon icon, net.minecraft.text.Text label, Tone tone, int group, PressAction action) {
            super(0, 0, 0, 0, label, action, DEFAULT_NARRATION_SUPPLIER);
            this.icon = icon;
            this.tone = tone;
            this.group = group;
        }

        /** The last button draws the whole bar, because by then all of them know whether the mouse is on them. */
        @Override
        protected void drawIcon(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
            if (this == tiles.getLast()) draw(context);
        }
    }
}
