package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.TimeLapseView;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/** Plays how a schematic came to be. */
public final class TimeLapseScreen extends UiScreen {
    private static final float WIDTH = 980, HEIGHT = 640, INSET = 28, TOP = 66;

    private final Screen parent;
    private final String name;
    private final TimeLapseView view;

    public TimeLapseScreen(Screen parent, SchematicInfo info, Workspace workspace) {
        super(Text.translatable("opmatica.ui.timelapse.title"));
        this.parent = parent;
        name = info.title();
        view = new TimeLapseView(info, workspace::look);
    }

    @Override
    protected void draw(Ui ui) {
        float width = Math.min(WIDTH, ui.width() - 24), height = Math.min(HEIGHT, ui.height() - 24);
        Rect window = new Rect((ui.width() - width) / 2, (ui.height() - height) / 2, width, height);
        ui.window(window, 20);
        ui.textFit(title.getString() + " · " + name, TextStyle.LARGE_TITLE, window.x() + INSET, window.y() + 37, width - 2 * INSET - 40, Theme.TEXT);
        view.render(ui, new Rect(window.x() + INSET, window.y() + TOP, width - 2 * INSET, height - TOP - 20));
        if (ui.quietButton("timelapse/close", new Rect(window.right() - 46, window.y() + 22, 30, 30), Icon.CLOSE, Ui.t("close"), Theme.TEXT_SECONDARY, true)) {
            client.send(() -> {
                if (client.currentScreen == this) close();
            });
        }
        ui.outline(window, 20, 0.7F, Theme.EDGE);
        ui.renderTooltip();
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_SPACE) {
            view.togglePlaying();
            return true;
        }
        return navigate(input) || super.keyPressed(input);
    }

    @Override
    public void removed() {
        super.removed();
        view.close();
    }

    @Override public void close() { client.setScreen(parent); }
}
