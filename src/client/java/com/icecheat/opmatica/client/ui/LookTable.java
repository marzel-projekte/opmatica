package com.icecheat.opmatica.client.ui;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** The looks of all blocks of a grid by palette index. Main thread only. */
public final class LookTable {
    private static final long NANOS_PER_FRAME = 5_000_000L;

    private Look[] looks = new Look[0];
    private BlockGrid of;

    /** Loads a few missing block models per frame and returns all known ones. */
    public Look[] of(BlockGrid grid, Function<BlockState, Look> source) {
        List<BlockState> palette = grid.palette();
        int known = of == grid ? looks.length : 1;
        if (of == grid && known >= palette.size()) return looks;
        List<Look> added = new ArrayList<>();
        long end = System.nanoTime() + NANOS_PER_FRAME;
        for (int i = known; i < palette.size() && (added.isEmpty() || System.nanoTime() < end); i++) added.add(source.apply(palette.get(i)));
        // Pictures that are being drawn keep the old array.
        Look[] grown = Arrays.copyOf(of == grid ? looks : new Look[1], known + added.size());
        for (int i = 0; i < added.size(); i++) grown[known + i] = added.get(i);
        of = grid;
        looks = grown;
        return looks;
    }

    public void clear() {
        looks = new Look[0];
        of = null;
    }
}
