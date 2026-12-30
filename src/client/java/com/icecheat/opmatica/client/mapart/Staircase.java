package com.icecheat.opmatica.client.mapart;

import java.util.List;

/** How the blocks of a map art are stacked. Different heights give three times as many colours. */
public enum Staircase {
    FLAT(Tone.NORMAL),
    /** Every column keeps its shape and starts at the ground. */
    CLASSIC(Tone.DARK, Tone.NORMAL, Tone.LIGHT),
    /** Valleys are lowered to the ground, which keeps the map art as flat as possible. */
    VALLEY(Tone.DARK, Tone.NORMAL, Tone.LIGHT),
    ALL_DARK(Tone.DARK),
    ALL_LIGHT(Tone.LIGHT);

    final List<Tone> tones;

    Staircase(Tone... tones) { this.tones = List.of(tones); }
}
