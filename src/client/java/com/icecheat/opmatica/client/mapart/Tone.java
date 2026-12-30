package com.icecheat.opmatica.client.mapart;

/** Brightness of a map colour. It depends on the height of the block compared to its northern neighbour. */
public enum Tone {
    /** Lower than the block to the north. */
    DARK("dark"),
    /** Same height. */
    NORMAL("normal"),
    /** Higher than the block to the north. */
    LIGHT("light");

    final String key;

    Tone(String key) { this.key = key; }
}
