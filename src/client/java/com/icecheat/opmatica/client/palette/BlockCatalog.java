package com.icecheat.opmatica.client.palette;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.view3d.Look;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.BuddingAmethystBlock;
import net.minecraft.block.BulbBlock;
import net.minecraft.block.CarvedPumpkinBlock;
import net.minecraft.block.CoralBlockBlock;
import net.minecraft.block.CartographyTableBlock;
import net.minecraft.block.CraftingTableBlock;
import net.minecraft.block.ExperienceDroppingBlock;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.GlazedTerracottaBlock;
import net.minecraft.block.IceBlock;
import net.minecraft.block.InfestedBlock;
import net.minecraft.block.LoomBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.NyliumBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.Oxidizable;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.RedstoneLampBlock;
import net.minecraft.block.RedstoneOreBlock;
import net.minecraft.block.SculkBlock;
import net.minecraft.block.SnowyBlock;
import net.minecraft.block.TargetBlock;
import net.minecraft.block.TntBlock;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * All full blocks that a player can get, with the colours of the active resource packs. It is filled little by little
 * while the page is open, because block models can only be read on the main thread.
 */
public final class BlockCatalog {
    private static final long NANOS_PER_FRAME = 4_000_000L;

    /** Blocks with a function or a pattern that have no class of their own. */
    private static final Set<Block> SPECIAL = Set.of(Blocks.FLETCHING_TABLE, Blocks.SMITHING_TABLE, Blocks.LODESTONE, Blocks.RESPAWN_ANCHOR, Blocks.BOOKSHELF);

    private Object source;
    private Function<BlockState, Look> looks;
    private List<Block> waiting = List.of();
    private int next;
    private final List<PaletteBlock> blocks = new ArrayList<>();
    private final Map<Block, PaletteBlock> byBlock = new HashMap<>();
    /** Blocks with the same average colour, to find those that look the same. */
    private final Map<Tone, List<PaletteBlock>> byTone = new HashMap<>();

    /** Starts again when the source is another one, because other resource packs are active then. */
    public void setSource(Object source, Function<BlockState, Look> looks) {
        if (this.source == source) return;
        this.source = source;
        this.looks = looks;
        waiting = Registries.BLOCK.stream().filter(BlockCatalog::isUsable).toList();
        next = 0;
        blocks.clear();
        byBlock.clear();
        byTone.clear();
    }

    /** Reads the next blocks. Returns true once all of them are known. */
    public boolean load() {
        long end = System.nanoTime() + NANOS_PER_FRAME;
        while (next < waiting.size() && System.nanoTime() < end) add(waiting.get(next++));
        return isLoaded();
    }

    public boolean isLoaded() { return next >= waiting.size(); }
    public float progress() { return waiting.isEmpty() ? 1 : (float) next / waiting.size(); }

    /** Every look once, in the order of the game. */
    public List<PaletteBlock> blocks() { return blocks; }

    /** Null when it is not a full block. */
    public PaletteBlock get(Block block) { return byBlock.get(block); }

    private void add(Block block) {
        Look look = looks.apply(block.getDefaultState());
        PixelImage wall = look.face(Look.NORTH), floor = look.face(Look.UP);
        if (wall == null || floor == null) return;
        boolean seeThrough = !isSolid(wall) || !isSolid(floor);
        PaletteBlock added = new PaletteBlock(block, PaletteBlock.Face.of(wall), PaletteBlock.Face.of(floor), changes(block), seeThrough, isSpecial(block),
                block instanceof SnowyBlock || block instanceof NyliumBlock);
        byBlock.put(block, added);
        List<PaletteBlock> sameTone = byTone.computeIfAbsent(added.wall().tone(), key -> new ArrayList<>());
        for (int i = 0; i < sameTone.size(); i++) {
            PaletteBlock known = sameTone.get(i);
            if (!known.looksLike(added)) continue;
            // Waxed copper looks like the usual one, but keeps its colour.
            if (known.changes() && !added.changes()) {
                sameTone.set(i, added);
                blocks.set(blocks.indexOf(known), added);
            }
            return;
        }
        sameTone.add(added);
        blocks.add(added);
    }

    private static boolean isUsable(Block block) {
        BlockState state = block.getDefaultState();
        if (state.isAir() || block.asItem() == Items.AIR || block.getHardness() < 0) return false;
        if (block instanceof InfestedBlock || block instanceof BuddingAmethystBlock) return false;
        if (block == Blocks.REINFORCED_DEEPSLATE || block == Blocks.POWDER_SNOW || block == Blocks.SPAWNER
                || block == Blocks.TRIAL_SPAWNER || block == Blocks.VAULT) return false;
        return state.isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
    }

    private static boolean changes(Block block) {
        return block instanceof FallingBlock || block instanceof IceBlock || block instanceof CoralBlockBlock
                || block instanceof Oxidizable copper && copper.getDegradationLevel() != Oxidizable.OxidationLevel.OXIDIZED;
    }

    private static boolean isSpecial(Block block) {
        return block.getDefaultState().hasBlockEntity() || block instanceof ExperienceDroppingBlock && !(block instanceof SculkBlock)
                || block instanceof RedstoneOreBlock || block instanceof CraftingTableBlock || block instanceof CartographyTableBlock
                || block instanceof LoomBlock || block instanceof GlazedTerracottaBlock || block instanceof TntBlock || block instanceof NoteBlock
                || block instanceof ObserverBlock || block instanceof TargetBlock || block instanceof CarvedPumpkinBlock
                || block instanceof RedstoneLampBlock || block instanceof BulbBlock || block instanceof PistonBlock || SPECIAL.contains(block);
    }

    private static boolean isSolid(PixelImage picture) {
        for (int y = 0; y < picture.height(); y++) {
            for (int x = 0; x < picture.width(); x++) {
                if (picture.pixel(x, y) >>> 24 < 250) return false;
            }
        }
        return true;
    }
}
