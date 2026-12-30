package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.ui.core.Ui;

/** The controls beside the title of a page. They are added from right to left. */
public final class HeaderBar {
    private static final float HEIGHT = 32;

    private final Ui ui;
    private final float centerY;
    private float x;
    private Rect last;

    public HeaderBar(Ui ui, float right, float centerY) {
        this.ui = ui;
        this.centerY = centerY;
        x = right;
    }

    /** Where the controls begin, so that the title can end before them. */
    public float left() { return x; }

    /** The place of the control that was added last, for a menu that opens there. */
    public Rect last() { return last; }

    public boolean button(String id, String label, Ui.ButtonStyle style) {
        return ui.button(id, take(ui.buttonWidth(label)), label, style);
    }

    public boolean icon(String id, Icon icon, String tooltip, boolean enabled) {
        return ui.quietButton(id, take(HEIGHT), icon, tooltip, Theme.TEXT_SECONDARY, enabled);
    }

    public int segmented(String id, float width, String[] labels, int selected) {
        return ui.segmented(id, take(width), labels, selected);
    }

    private Rect take(float width) {
        x -= width + 8;
        return last = new Rect(x, centerY - HEIGHT / 2, width, HEIGHT);
    }
}
