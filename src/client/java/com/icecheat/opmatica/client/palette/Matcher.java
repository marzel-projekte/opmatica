package com.icecheat.opmatica.client.palette;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Finds blocks for colours. */
public final class Matcher {
    /** How much a restless texture counts compared with another colour. */
    private static final float ROUGH_WEIGHT = 0.9F;
    /** Colours that are closer than this look the same. */
    private static final float SAME = 0.02F;
    /** From here on two colours have nothing in common. */
    private static final float DIFFERENT = 0.5F;
    /** Blocks that are tried for every step of a gradient. */
    private static final int CANDIDATES = 60;

    /** A colour to look for. {@code rough} is how restless the texture should be. */
    public record Target(Tone tone, float rough) {
        public Target mix(Target other, float amount) { return new Target(tone.mix(other.tone, amount), rough + (other.rough - rough) * amount); }
    }

    private final List<PaletteBlock> blocks;
    private final boolean floor;

    public Matcher(Collection<PaletteBlock> blocks, boolean floor) {
        this.blocks = List.copyOf(blocks);
        this.floor = floor;
    }

    public float difference(PaletteBlock block, Target target) {
        PaletteBlock.Face face = block.face(floor);
        float tone = face.tone().distance(target.tone), rough = ROUGH_WEIGHT * (face.rough() - target.rough);
        return (float) Math.sqrt(tone * tone + rough * rough);
    }

    /** How well a block fits in percent. */
    public int percent(PaletteBlock block, Target target) {
        return Math.round(100 * (1 - Math.min(1, difference(block, target) / DIFFERENT)));
    }

    /** The blocks that fit best, the best one first. Of those that look the same from this side, only the first one is taken. */
    public List<PaletteBlock> closest(Target target, int count, Set<PaletteBlock> without) {
        Set<Tone> known = new HashSet<>();
        without.forEach(block -> known.add(block.face(floor).tone()));
        return sorted(target).stream().filter(block -> known.add(block.face(floor).tone())).limit(count).toList();
    }

    private List<PaletteBlock> sorted(Target target) {
        record Rated(PaletteBlock block, float difference) {}
        return blocks.stream().map(block -> new Rated(block, difference(block, target)))
                .sorted(Comparator.comparingDouble(Rated::difference)).map(Rated::block).toList();
    }

    /**
     * Blocks that lead from one colour to another in even steps. No block appears twice, and every one is closer to the
     * end than the one before. There are fewer steps when the game does not have enough blocks in between.
     *
     * @param first the block at the beginning, or null to look for one
     * @param last  the block at the end, or null to look for one
     */
    public List<PaletteBlock> gradient(Target from, Target to, PaletteBlock first, PaletteBlock last, int steps) {
        if (blocks.isEmpty() && (first == null || last == null)) return List.of();
        PaletteBlock start = first != null ? first : sorted(from).getFirst();
        PaletteBlock end = last != null ? last : sorted(to).getFirst();
        if (start == end || from.tone.distance(to.tone) < SAME) return start == end ? List.of(start) : List.of(start, end);
        for (int count = steps; count > 2; count--) {
            PaletteBlock[][] choices = choices(from, to, start, end, count);
            // Even steps are nicer, but uneven ones are better than fewer.
            for (float gap : new float[]{0.4F, 0.1F}) {
                List<PaletteBlock> found = path(from, to, choices, gap / (count - 1));
                if (found != null) return found;
            }
        }
        return List.of(start, end);
    }

    /** What fits best for every step on its own. */
    private PaletteBlock[][] choices(Target from, Target to, PaletteBlock start, PaletteBlock end, int steps) {
        PaletteBlock[][] choices = new PaletteBlock[steps][];
        choices[0] = new PaletteBlock[]{start};
        choices[steps - 1] = new PaletteBlock[]{end};
        for (int i = 1; i < steps - 1; i++) {
            choices[i] = closest(from.mix(to, (float) i / (steps - 1)), CANDIDATES, Set.of(start, end)).toArray(PaletteBlock[]::new);
        }
        return choices;
    }

    /** The best choice for all steps together, or null when there is none with the smallest allowed gap. */
    private List<PaletteBlock> path(Target from, Target to, PaletteBlock[][] choices, float gap) {
        int steps = choices.length;
        float[] costs = {0};
        int[][] before = new int[steps][];
        float[] places = {0};
        for (int i = 1; i < steps; i++) {
            Target target = from.mix(to, (float) i / (steps - 1));
            float[] nextCosts = new float[choices[i].length], nextPlaces = new float[choices[i].length];
            before[i] = new int[choices[i].length];
            for (int j = 0; j < choices[i].length; j++) {
                PaletteBlock block = choices[i][j];
                nextPlaces[j] = i == steps - 1 ? 1 : place(block, from.tone, to.tone);
                float best = Float.POSITIVE_INFINITY;
                for (int k = 0; k < costs.length; k++) {
                    if (nextPlaces[j] - places[k] >= gap && costs[k] < best) {
                        best = costs[k];
                        before[i][j] = k;
                    }
                }
                float difference = i == steps - 1 ? 0 : difference(block, target);
                nextCosts[j] = best + difference * difference;
            }
            costs = nextCosts;
            places = nextPlaces;
        }
        if (costs[0] == Float.POSITIVE_INFINITY) return null;
        PaletteBlock[] path = new PaletteBlock[steps];
        for (int i = steps - 1, chosen = 0; i >= 0; i--) {
            path[i] = choices[i][chosen];
            if (i > 0) chosen = before[i][chosen];
        }
        return List.of(path);
    }

    /** How far a block is on the way between two colours, from 0 to 1. */
    private float place(PaletteBlock block, Tone from, Tone to) {
        Tone tone = block.face(floor).tone();
        float dl = to.light() - from.light(), dg = to.green() - from.green(), db = to.blue() - from.blue();
        return ((tone.light() - from.light()) * dl + (tone.green() - from.green()) * dg + (tone.blue() - from.blue()) * db)
                / (dl * dl + dg * dg + db * db);
    }
}
