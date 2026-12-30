package com.icecheat.opmatica.client.ui.page;

import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Icon;
import com.icecheat.opmatica.client.ui.core.Rect;
import com.icecheat.opmatica.client.ui.core.Ui;

/** One destination of the sidebar. */
public interface Page {
    /** Stable id, used in the config and for the translation key {@code opmatica.ui.page.<id>}. */
    String id();

    Icon icon();

    /**
     * Draws the page below its title.
     *
     * @param area x, y and width of the content, and the height of the visible part. The page may be as tall as it needs to be.
     * @return the used height
     */
    float render(Ui ui, Rect area);

    /** The page is only shown while the player allows these requests. Null for pages that work without them. */
    default Online.Service service() { return null; }

    /** Name in the sidebar. */
    default String title() { return Ui.t("page." + id()); }

    /** Large title above the content. */
    default String heading() { return title(); }

    /** One sentence below the title that says what the page is for. */
    default String hint() { return Ui.t("page." + id() + ".hint"); }

    /** Changes when the page shows something else. Every view has its own scroll position. */
    default String view() { return id(); }

    /** Goes back one step inside of the page. Null when there is none. */
    default Runnable back() { return null; }

    /** Draws the most important buttons beside the title. */
    default void header(HeaderBar bar) {}

    /** Free space below the content. */
    default float bottomPadding() { return 28; }

    /** Called when the page is chosen in the sidebar. */
    default void reset() {}
}
