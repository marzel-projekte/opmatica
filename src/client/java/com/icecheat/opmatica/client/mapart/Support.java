package com.icecheat.opmatica.client.mapart;

/** Which blocks get additional blocks below them. */
public enum Support {
    NONE,
    /** Only below blocks that would fall or break. */
    NEEDED,
    /** Enough to place every block against another one. */
    ALL,
    /** Two layers wherever heights change. */
    DOUBLE
}
