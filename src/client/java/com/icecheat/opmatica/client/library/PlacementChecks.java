package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.ui.Placements.Check;
import com.icecheat.opmatica.client.ui.Placements.CheckState;
import com.icecheat.opmatica.client.ui.Placements.Difference;
import com.icecheat.opmatica.client.ui.Placements.Mistake;
import com.icecheat.opmatica.client.ui.Placements.Side;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier.BlockMismatch;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier.MismatchType;
import fi.dy.masa.litematica.util.BlockInfoListType;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.state.property.Property;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads what Litematica has found out about a placement. Main thread only. */
final class PlacementChecks {
    /** Reading it in every frame would be too much for a result with thousands of differences. */
    private static final long FRESH_NANOS = 300_000_000L;

    private SchematicPlacement placement;
    private Check check;
    private long readAt;

    void outdated() { check = null; }

    Check get(SchematicPlacement wanted) {
        if (wanted == null) return null;
        long now = System.nanoTime();
        if (check == null || placement != wanted || now - readAt > FRESH_NANOS) {
            placement = wanted;
            check = read(wanted);
            readAt = now;
        }
        return check;
    }

    static boolean isStarted(SchematicPlacement placement) { return placement.hasVerifier() && state(placement.getSchematicVerifier()) != CheckState.NEW; }

    private static CheckState state(SchematicVerifier verifier) {
        return verifier.isFinished() ? CheckState.DONE : verifier.isActive() ? CheckState.RUNNING : verifier.isPaused() ? CheckState.PAUSED : CheckState.NEW;
    }

    private static Check read(SchematicPlacement placement) {
        boolean layers = placement.getSchematicVerifierType() == BlockInfoListType.RENDER_LAYERS;
        if (!placement.hasVerifier()) return new Check(CheckState.NEW, 0, 0, layers, 0, Map.of(), Set.of(), 0, List.of());
        SchematicVerifier verifier = placement.getSchematicVerifier();
        Map<Mistake, Integer> counts = new EnumMap<>(Mistake.class);
        Set<Mistake> marked = EnumSet.noneOf(Mistake.class);
        List<Difference> differences = new ArrayList<>();
        for (Mistake mistake : Mistake.values()) {
            boolean all = verifier.isMismatchCategorySelected(type(mistake));
            if (all) marked.add(mistake);
            int count = 0;
            for (BlockMismatch mismatch : verifier.getMismatchOverviewFor(type(mistake))) {
                count += mismatch.count;
                boolean sameBlock = mistake == Mistake.WRONG_STATE;
                differences.add(new Difference(mismatch, mistake, side(mismatch.stateExpected, sameBlock ? mismatch.stateFound : null),
                        side(mismatch.stateFound, sameBlock ? mismatch.stateExpected : null), mismatch.count, all || verifier.isMismatchEntrySelected(mismatch)));
            }
            if (count > 0) counts.put(mistake, count);
        }
        differences.sort((a, b) -> Integer.compare(b.count(), a.count()));
        return new Check(state(verifier), verifier.getTotalChunks(), verifier.getTotalChunks() - verifier.getUnseenChunks(), layers,
                verifier.getCorrectStatesCount(), counts, marked, verifier.getIgnoredMismatches().size(), List.copyOf(differences));
    }

    static MismatchType type(Mistake mistake) {
        return switch (mistake) {
            case MISSING -> MismatchType.MISSING;
            case WRONG_BLOCK -> MismatchType.WRONG_BLOCK;
            case WRONG_STATE -> MismatchType.WRONG_STATE;
            case EXTRA -> MismatchType.EXTRA;
            case SIMILAR_BLOCK -> MismatchType.DIFF_BLOCK;
        };
    }

    /** @param other the state to compare with, or null when the blocks themselves are different */
    private static Side side(BlockState state, BlockState other) {
        ItemStack stack = state.isOf(Blocks.WATER) ? Items.WATER_BUCKET.getDefaultStack() : state.isOf(Blocks.LAVA) ? Items.LAVA_BUCKET.getDefaultStack()
                : state.getBlock().asItem().getDefaultStack();
        StringBuilder different = new StringBuilder();
        if (other != null) {
            for (Property<?> property : state.getProperties()) {
                if (!other.contains(property) || state.get(property).equals(other.get(property))) continue;
                different.append(different.isEmpty() ? "" : ", ").append(property.getName()).append(" = ").append(value(state, property));
            }
        }
        return new Side(stack, state.getBlock().getName().getString(), different.toString());
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> property) { return property.name(state.get(property)); }
}
