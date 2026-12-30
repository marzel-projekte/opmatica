package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.hud.HudCards;
import com.icecheat.opmatica.client.ui.HubView;
import com.icecheat.opmatica.client.ui.core.LinkedLook;
import com.icecheat.opmatica.client.ui.core.TextField;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.Window;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/** A screen in the look of OPMatica: scaling, drawing and the input that all of them share. */
abstract class UiScreen extends Screen {
    protected final Ui ui = new Ui();
    private final TextField.Clipboard clipboard = new TextField.Clipboard() {
        @Override public String read() { return client.keyboard.getClipboard(); }
        @Override public void write(String text) { client.keyboard.setClipboard(text); }
    };
    /** Shared by all screens and kept, because making the masks takes several milliseconds. */
    private static final PatchTextures PATCHES = new PatchTextures();
    private static float lastScale;
    private final ImageTextures images = new ImageTextures();
    private long lastFrameNanos;

    UiScreen(Text title) {
        super(title);
        ui.setClickSound(() -> client.getSoundManager().play(
                PositionedSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK, 1.0F)));
    }

    /** Draws one frame. Screen changes have to wait until it is finished. */
    protected abstract void draw(Ui ui);

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        Window window = client.getWindow();
        int width = window.getFramebufferWidth();
        int height = window.getFramebufferHeight();
        float scale = HubView.scaleFor(width, height);
        if (scale != lastScale) {
            // Every radius changes with the scale, so the old masks are of no use any more.
            PATCHES.close();
            lastScale = scale;
        }

        long now = System.nanoTime();
        float delta = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1_000_000_000F;
        lastFrameNanos = now;
        float pointerX = (float) (client.mouse.getX() * width / Math.max(1, window.getWidth()));
        float pointerY = (float) (client.mouse.getY() * height / Math.max(1, window.getHeight()));

        context.getMatrices().pushMatrix();
        context.getMatrices().scale(1F / window.getScaleFactor());
        LinkedLook linked = HudCards.menuLook();
        ui.setLinkedLook(linked);
        ui.beginFrame(new GuiCanvas(context, textRenderer, PATCHES, images, width, height, linked != null), scale, pointerX, pointerY, delta);
        draw(ui);
        ui.endFrame();
        images.endFrame();
        context.getMatrices().popMatrix();
    }

    /** Like in Lyricly the game stays sharp behind the window, which darkens it itself. */
    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        if (client.world == null || HudCards.menuLook() == null) super.renderBackground(context, mouseX, mouseY, deltaTicks);
    }

    @Override
    public void removed() {
        // Frames that are still being built may use the pictures, so release them afterwards.
        client.send(images::close);
        lastFrameNanos = 0;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) ui.mousePressed();
        else ui.secondaryPressed(click.button() == GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
        return true;
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) ui.mouseReleased();
        else ui.secondaryReleased();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        ui.scrolled((float) verticalAmount);
        return true;
    }

    /** Gives the key to the text field in use. Returns false when there is none. */
    protected final boolean edit(KeyInput input) {
        if (ui.typingField() == null || input.isEscape() || input.isTab()) return false;
        TextField.Action action = editAction(input);
        if (action != null) ui.typingField().apply(action, input.hasShift(), clipboard);
        return true;
    }

    private static TextField.Action editAction(KeyInput input) {
        if (input.isEnter()) return TextField.Action.SUBMIT;
        if (input.isSelectAll()) return TextField.Action.SELECT_ALL;
        if (input.isCopy()) return TextField.Action.COPY;
        if (input.isCut()) return TextField.Action.CUT;
        if (input.isPaste()) return TextField.Action.PASTE;
        return switch (input.key()) {
            case GLFW.GLFW_KEY_LEFT -> TextField.Action.LEFT;
            case GLFW.GLFW_KEY_RIGHT -> TextField.Action.RIGHT;
            case GLFW.GLFW_KEY_UP -> TextField.Action.UP;
            case GLFW.GLFW_KEY_DOWN -> TextField.Action.DOWN;
            case GLFW.GLFW_KEY_HOME -> TextField.Action.HOME;
            case GLFW.GLFW_KEY_END -> TextField.Action.END;
            case GLFW.GLFW_KEY_BACKSPACE -> TextField.Action.BACKSPACE;
            case GLFW.GLFW_KEY_DELETE -> TextField.Action.DELETE;
            default -> null;
        };
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (ui.typingField() == null || !input.isValidChar()) return false;
        ui.typingField().type(input.asString());
        return true;
    }

    /** Moves between the controls and presses the chosen one. Returns false for all other keys. */
    protected final boolean navigate(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_TAB) {
            ui.moveFocus(!input.hasShift());
            return true;
        }
        return (input.isEnter() || input.key() == GLFW.GLFW_KEY_SPACE) && ui.activateFocused();
    }
}
