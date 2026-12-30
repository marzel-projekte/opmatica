package com.icecheat.opmatica.client.palette;

import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the player has chosen on the palette page, and the blocks that fit. Results are only calculated when something changes. */
public final class PaletteStudio {
    public enum Mode { SIMILAR, GRADIENT }
    public enum Blend { STRIPES, MIXED }

    public static final int MIN_STEPS = 3, MAX_STEPS = 12, MAX_SIZE = 64;
    private static final int SIMILAR = 18, OTHERS = 9;
    /** How much brighter or darker the other suggestions are. */
    private static final float SHADE = 0.13F, LEAST_SHADE = 0.04F;
    /** How far the blocks of neighbouring steps reach into each other, in steps. */
    private static final float MIXING = 1.5F;
    /** How many blocks take turns when the player exchanges a step. */
    private static final int ALTERNATIVES = 8;

    /** A block or a colour. Both are kept, so that switching between them loses nothing. */
    public record Pick(Block block, int color, boolean byBlock) {}

    /** Which blocks are suggested. */
    public record Filter(boolean floor, boolean changes, boolean seeThrough, boolean special) {
        boolean allows(PaletteBlock block) {
            return (changes || !block.changes()) && (seeThrough || !block.seeThrough()) && (special || !block.special() && (floor || !block.overgrown()));
        }
    }

    public record Similar(List<PaletteBlock> same, List<PaletteBlock> lighter, List<PaletteBlock> darker, List<PaletteBlock> contrast) {}

    private record SimilarKey(Pick pick, Filter filter) {}
    private record GradientKey(Pick from, Pick to, Filter filter, int steps) {}

    private final BlockCatalog catalog = new BlockCatalog();
    public Mode mode = Mode.SIMILAR;
    public Blend blend = Blend.MIXED;
    private final Pick[] picks = {new Pick(Blocks.DEEPSLATE, 0xFF4C6FA5, true), new Pick(Blocks.CALCITE, 0xFFF2D6A2, true)};
    private Filter filter = new Filter(false, false, false, false);
    private int steps = 6, width = 24, height = 18;

    private Matcher matcher;
    private Filter matcherFilter;
    private int matcherBlocks;
    private Similar similar;
    private SimilarKey similarKey;
    private List<PaletteBlock> gradient = List.of();
    private GradientKey gradientKey;
    /** Steps for which the player has chosen another block. */
    private final Map<Integer, PaletteBlock> exchanged = new HashMap<>();

    public BlockCatalog catalog() { return catalog; }

    public Pick pick(int index) { return picks[index]; }
    public void setPick(int index, Pick pick) { picks[index] = pick; }

    public void swap() {
        Pick first = picks[0];
        picks[0] = picks[1];
        picks[1] = first;
    }

    public Filter filter() { return filter; }
    public void setFilter(Filter filter) { this.filter = filter; }

    public int steps() { return steps; }
    public void setSteps(int steps) {
        this.steps = Math.clamp(steps, MIN_STEPS, MAX_STEPS);
        height = Math.max(height, this.steps);
    }

    public int width() { return width; }
    public void setWidth(int width) { this.width = Math.clamp(width, 1, MAX_SIZE); }
    public int height() { return height; }
    public void setHeight(int height) { this.height = Math.clamp(height, steps, MAX_SIZE); }

    /** The chosen block, or null when a colour was chosen. */
    public PaletteBlock block(int index) { return picks[index].byBlock() ? catalog.get(picks[index].block()) : null; }

    public Matcher.Target target(int index) {
        PaletteBlock block = block(index);
        if (block == null) return new Matcher.Target(Tone.of(picks[index].color()), 0);
        PaletteBlock.Face face = block.face(filter.floor());
        return new Matcher.Target(face.tone(), face.rough());
    }

    /** Only complete once the catalogue is loaded. */
    public Matcher matcher() {
        if (matcher == null || !filter.equals(matcherFilter) || matcherBlocks != catalog.blocks().size()) {
            matcher = new Matcher(catalog.blocks().stream().filter(filter::allows).toList(), filter.floor());
            matcherFilter = filter;
            matcherBlocks = catalog.blocks().size();
            similarKey = null;
            gradientKey = null;
        }
        return matcher;
    }

    public Similar similar() {
        Matcher matcher = matcher();
        SimilarKey key = new SimilarKey(picks[0], filter);
        if (key.equals(similarKey)) return similar;
        similarKey = key;
        Matcher.Target target = target(0);
        Set<PaletteBlock> shown = new HashSet<>();
        PaletteBlock own = block(0);
        if (own != null) {
            // Blocks that look exactly the same are only listed once, under one of them.
            shown.add(own);
            catalog.blocks().stream().filter(own::looksLike).forEach(shown::add);
        }
        List<PaletteBlock> same = matcher.closest(target, SIMILAR, shown);
        shown.addAll(same);
        List<PaletteBlock> lighter = shades(target, SHADE, shown), darker = shades(target, -SHADE, shown);
        List<PaletteBlock> contrast = matcher.closest(new Matcher.Target(target.tone().opposite(), target.rough()), OTHERS, shown);
        return similar = new Similar(same, lighter, darker, contrast);
    }

    private List<PaletteBlock> shades(Matcher.Target target, float amount, Set<PaletteBlock> shown) {
        Matcher.Target wanted = new Matcher.Target(target.tone().lighter(amount), target.rough());
        List<PaletteBlock> found = matcher().closest(wanted, OTHERS, shown).stream()
                .filter(block -> (block.face(filter.floor()).tone().light() - target.tone().light()) * Math.signum(amount) > LEAST_SHADE).toList();
        shown.addAll(found);
        return found;
    }

    /** The blocks from the beginning to the end. Fewer than two when both are the same. */
    public List<PaletteBlock> gradient() {
        Matcher matcher = matcher();
        GradientKey key = new GradientKey(picks[0], picks[1], filter, steps);
        if (!key.equals(gradientKey)) {
            gradientKey = key;
            exchanged.clear();
            gradient = matcher.gradient(target(0), target(1), block(0), block(1), steps);
        }
        if (exchanged.isEmpty()) return gradient;
        List<PaletteBlock> result = new ArrayList<>(gradient);
        exchanged.forEach(result::set);
        return result;
    }

    /** Takes the next best block for one step. */
    public void exchange(int step) {
        List<PaletteBlock> blocks = gradient();
        if (step <= 0 || step >= blocks.size() - 1) return;
        Set<PaletteBlock> others = new HashSet<>(blocks);
        others.remove(blocks.get(step));
        Matcher.Target target = target(0).mix(target(1), (float) step / (blocks.size() - 1));
        List<PaletteBlock> choices = matcher().closest(target, ALTERNATIVES, others);
        if (!choices.isEmpty()) exchanged.put(step, choices.get((choices.indexOf(blocks.get(step)) + 1) % choices.size()));
    }

    /** Which step lies at a place of the wall. {@code y} counts from the beginning of the gradient. */
    public int stepAt(int x, int y, int count) {
        if (blend == Blend.STRIPES) return y * count / height;
        float step = (y + 0.5F) * count / height + (noise(x, y) - 0.5F) * MIXING;
        return Math.clamp((int) Math.floor(step), 0, count - 1);
    }

    /** The same for the same place, but without a pattern. */
    public static float noise(int x, int y) {
        int hash = x * 374761393 + y * 668265263;
        hash = (hash ^ hash >>> 13) * 1274126177;
        return ((hash ^ hash >>> 16) & 0xFFFF) / 65536F;
    }

    /** The gradient as a wall, or lying on the ground. */
    public SchematicDocument create(String author) {
        List<PaletteBlock> blocks = gradient();
        boolean floor = filter.floor();
        BlockGrid grid = new BlockGrid(width, floor ? 1 : height, floor ? height : 1);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Block block = blocks.get(stepAt(x, y, blocks.size())).block();
                // From above, the beginning is at the bottom of the picture, which is in the south.
                grid.set(x, floor ? 0 : y, floor ? height - 1 - y : 0, block.getDefaultState());
            }
        }
        return new SchematicDocument(grid, BlockPos.ORIGIN, new HashMap<>(), new ArrayList<>(), author, "");
    }
}
