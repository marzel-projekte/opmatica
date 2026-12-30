package com.icecheat.opmatica.client.plot;

/** The plot worlds of OPSUCHT. Plots have the same size everywhere, only the roads between them differ. */
public enum Citybuild {
    CB1(11), CB2(13), CB3(11), CB4(11), CB5(11), CB6(11);

    /** Width of the road between two plots in blocks. It becomes part of the plot when both are merged. */
    public final int roadWidth;

    Citybuild(int roadWidth) { this.roadWidth = roadWidth; }

    /** The plot world with this number, or null. */
    static Citybuild of(int number) { return number >= 1 && number <= values().length ? values()[number - 1] : null; }
}
