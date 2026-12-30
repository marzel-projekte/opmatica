package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.ui.core.LinkedLook;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/** The background of the window: a mesh whose corners are cut out by the mask of a rounded rectangle. */
record GradientElement(TextureSetup textureSetup, Matrix3x2fc pose, int x, int y, int w, int h, int margin, LinkedLook linked, double time,
                       ScreenRect scissorArea, ScreenRect bounds) implements SimpleGuiElementRenderState {
    private static final int COLUMNS = 40, ROWS = 24;

    static GradientElement of(PatchTextures.Patch patch, Matrix3x2fc pose, int x, int y, int w, int h, LinkedLook linked, double time, ScreenRect scissor) {
        ScreenRect bounds = new ScreenRect(x, y, w, h).transformEachVertex(pose);
        if (scissor != null) bounds = scissor.intersection(bounds);
        TextureSetup setup = TextureSetup.of(patch.texture().getGlTextureView(), patch.texture().getSampler());
        return new GradientElement(setup, new Matrix3x2f(pose), x, y, w, h, patch.margin(), linked, time, scissor, bounds);
    }

    @Override
    public RenderPipeline pipeline() { return RenderPipelines.GUI_TEXTURED; }

    @Override
    public void setupVertices(VertexConsumer vertices) {
        int[] xs = steps(w, COLUMNS), ys = steps(h, ROWS);
        int[][] colors = new int[ys.length][xs.length];
        for (int row = 0; row < ys.length; row++) {
            for (int column = 0; column < xs.length; column++) {
                colors[row][column] = linked.backgroundAt(xs[column] / (float) w, ys[row] / (float) h, time);
            }
        }
        for (int row = 0; row + 1 < ys.length; row++) {
            for (int column = 0; column + 1 < xs.length; column++) {
                boolean corner = (row == 0 || row + 2 == ys.length) && (column == 0 || column + 2 == xs.length);
                vertex(vertices, xs[column], ys[row], colors[row][column], corner);
                vertex(vertices, xs[column], ys[row + 1], colors[row + 1][column], corner);
                vertex(vertices, xs[column + 1], ys[row + 1], colors[row + 1][column + 1], corner);
                vertex(vertices, xs[column + 1], ys[row], colors[row][column + 1], corner);
            }
        }
    }

    /** The first and the last step are as large as a corner. */
    private int[] steps(int length, int count) {
        int[] steps = new int[count + 3];
        for (int i = 0; i <= count; i++) steps[i + 1] = margin + (length - 2 * margin) * i / count;
        steps[count + 2] = length;
        return steps;
    }

    private void vertex(VertexConsumer vertices, int dx, int dy, int color, boolean corner) {
        float size = margin * 2 + 1, middle = margin + 0.5F;
        float u = !corner ? middle : dx <= margin ? dx : size - (w - dx), v = !corner ? middle : dy <= margin ? dy : size - (h - dy);
        vertices.vertex(pose, x + dx, y + dy).texture(u / size, v / size).color(color);
    }
}
