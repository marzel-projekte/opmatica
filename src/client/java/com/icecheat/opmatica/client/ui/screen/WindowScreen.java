package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.TextStyle;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;

/** One window with a title, a content that scrolls when there is too much of it, and buttons that stay in sight. */
abstract class WindowScreen extends UiScreen {
    private static final float WIDTH = 600, INSET = 28, TOP = 66, FOOTER = 66;
    /** Nothing of this is visible or can be clicked. */
    private static final Rect NOWHERE = new Rect(0, 0, 0, 0);

    /** Height of the content in the last frame. */
    private float contentHeight;

    WindowScreen(Text title) { super(title); }

    /** Draws everything between the title and the buttons. {@code area} has no height, the content decides it. Returns its bottom. */
    protected abstract float content(Ui ui, Rect area);

    /** Draws the buttons on one line. */
    protected abstract void footer(Ui ui, Rect area);

    @Override
    protected final void draw(Ui ui) {
        float width = Math.min(WIDTH, ui.width() - 24), inner = width - 2 * INSET;
        if (contentHeight == 0) {
            // The window has the right size from its first frame on.
            ui.clip(NOWHERE);
            contentHeight = content(ui, new Rect(0, 0, inner, 0));
            ui.unclip();
        }
        float height = Math.min(TOP + contentHeight + 16 + FOOTER, ui.height() - 24);
        Rect window = new Rect((ui.width() - width) / 2, (ui.height() - height) / 2, width, height);
        ui.window(window, 20);
        float x = window.x() + INSET;
        ui.textFit(title.getString(), TextStyle.LARGE_TITLE, x, window.y() + 38, inner, Theme.TEXT);

        // On a small screen the content moves, while the buttons stay in sight.
        Rect viewport = new Rect(window.x(), window.y() + TOP, width, height - TOP - FOOTER);
        float scroll = ui.scrollArea("window", viewport, contentHeight + 16);
        ui.clip(viewport);
        ui.setOffsetY(-scroll);
        contentHeight = content(ui, new Rect(x, viewport.y(), inner, 0)) - viewport.y();
        ui.setOffsetY(0);
        ui.unclip();

        ui.line(window.x(), window.bottom() - FOOTER, width);
        footer(ui, new Rect(x, window.bottom() - FOOTER / 2 - 17, inner, 34));
        ui.outline(window, 20, 0.7F, Theme.EDGE);
        ui.renderTooltip();
    }

    /** The button at the right end of the footer that closes the window. */
    protected final void doneButton(Ui ui, Rect footer, Ui.ButtonStyle style) {
        String done = Ui.t("window.done");
        float width = ui.buttonWidth(done) + 24;
        if (ui.button("window/done", new Rect(footer.right() - width, footer.y(), width, footer.h()), done, style)) {
            later(this::close);
        }
    }

    /** Runs something that may change the screen after the current frame, unless another screen was faster. */
    protected final void later(Runnable action) {
        client.send(() -> {
            if (client.currentScreen == this) action.run();
        });
    }

    @Override
    public boolean keyPressed(KeyInput input) { return edit(input) || navigate(input) || super.keyPressed(input); }
}
