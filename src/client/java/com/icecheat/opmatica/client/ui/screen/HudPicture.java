package com.icecheat.opmatica.client.ui.screen;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.gui.render.state.TextGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.SpecialGuiElementRenderState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * What a HUD card has drawn. Making texts and items ready takes much longer than showing them, so frames in which nothing
 * changes only show the same again. Must not outlive the fonts, textures and models of the game.
 */
public final class HudPicture {
    /** Writes down what is drawn instead of drawing it. */
    private static final class Recorder extends GuiRenderState {
        private final List<Consumer<GuiRenderState>> steps = new ArrayList<>();

        @Override public void addItem(ItemGuiElementRenderState item) { steps.add(state -> state.addItem(item)); }
        @Override public void addText(TextGuiElementRenderState text) { steps.add(state -> state.addText(text)); }
        @Override public void addSimpleElement(SimpleGuiElementRenderState element) { steps.add(state -> state.addSimpleElement(element)); }
        @Override public void addSpecialElement(SpecialGuiElementRenderState element) { steps.add(state -> state.addSpecialElement(element)); }
        @Override public void goUpLayer() { steps.add(GuiRenderState::goUpLayer); }
    }

    private final List<Consumer<GuiRenderState>> steps;

    private HudPicture(List<Consumer<GuiRenderState>> steps) { this.steps = steps; }

    public static HudPicture of(Consumer<DrawContext> drawing) {
        Recorder recorder = new Recorder();
        drawing.accept(new DrawContext(MinecraftClient.getInstance(), recorder, 0, 0));
        return new HudPicture(recorder.steps);
    }

    /** False when another mod has moved or cut the HUD, which a picture would not follow. */
    public static boolean canShow(DrawContext context) {
        return context.scissorStack.peekLast() == null && context.getMatrices().m00() == 1 && context.getMatrices().m11() == 1 && context.getMatrices().m01() == 0
                && context.getMatrices().m10() == 0 && context.getMatrices().m20() == 0 && context.getMatrices().m21() == 0;
    }

    public void show(DrawContext context) { for (Consumer<GuiRenderState> step : steps) step.accept(context.state); }
}
