package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.ui.core.Theme;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/** Nine-patch quad mesh with a colour gradient, either diagonal or from the top to the bottom. */
record PatchElement(TextureSetup textureSetup, Matrix3x2fc pose, int x, int y, int w, int h, int margin,
                    int topLeft, int bottomRight, boolean vertical, ScreenRect scissorArea, ScreenRect bounds)
        implements SimpleGuiElementRenderState {

    static PatchElement of(PatchTextures.Patch patch, Matrix3x2fc pose, int x, int y, int w, int h,
                           int topLeft, int bottomRight, boolean vertical, ScreenRect scissor) {
        ScreenRect bounds = new ScreenRect(x, y, w, h).transformEachVertex(pose);
        if (scissor != null) bounds = scissor.intersection(bounds);
        TextureSetup setup = TextureSetup.of(patch.texture().getGlTextureView(), patch.texture().getSampler());
        return new PatchElement(setup, new Matrix3x2f(pose), x, y, w, h, patch.margin(), topLeft, bottomRight,
                vertical, scissor, bounds);
    }

    @Override
    public RenderPipeline pipeline() {
        return RenderPipelines.GUI_TEXTURED;
    }

    @Override
    public void setupVertices(VertexConsumer vertices) {
        // Shapes smaller than two corners use only the outer part of each corner.
        int left = Math.min(margin, w / 2), right = Math.min(margin, w - left);
        int top = Math.min(margin, h / 2), bottom = Math.min(margin, h - top);
        int size = margin * 2 + 1;
        int[] xs = {0, left, w - right, w};
        int[] ys = {0, top, h - bottom, h};
        int[] us = {0, left, size - right, size};
        int[] vs = {0, top, size - bottom, size};
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                if (xs[column] == xs[column + 1] || ys[row] == ys[row + 1]) continue;
                vertex(vertices, xs[column], ys[row], us[column], vs[row], size);
                vertex(vertices, xs[column], ys[row + 1], us[column], vs[row + 1], size);
                vertex(vertices, xs[column + 1], ys[row + 1], us[column + 1], vs[row + 1], size);
                vertex(vertices, xs[column + 1], ys[row], us[column + 1], vs[row], size);
            }
        }
    }

    private void vertex(VertexConsumer vertices, int dx, int dy, int u, int v, int size) {
        int color = topLeft == bottomRight ? topLeft
                : Theme.mix(topLeft, bottomRight, vertical ? dy / (float) h : (dx / (float) w + dy / (float) h) / 2);
        vertices.vertex(pose, x + dx, y + dy).texture(u / (float) size, v / (float) size).color(color);
    }
}
