package com.icecheat.opmatica.client.ui.core;

/** Text sizes of the interface in points. */
public enum TextStyle {
    LARGE_TITLE(FontFace.BOLD, 24),
    TITLE(FontFace.BOLD, 20),
    HEADLINE(FontFace.SEMIBOLD, 15),
    LABEL(FontFace.SEMIBOLD, 12.5F),
    BODY(FontFace.REGULAR, 13),
    CAPTION(FontFace.REGULAR, 11.5F);

    public final FontFace face;
    public final float size;

    TextStyle(FontFace face, float size) {
        this.face = face;
        this.size = size;
    }
}
