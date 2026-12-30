package com.icecheat.opmatica.client.worldedit;

import com.icecheat.opmatica.client.creative.BuildTools;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.MaxChangedBlocksException;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.blocks.BaseItemStack;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.SideEffectSet;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.util.concurrency.LazyReference;
import com.sk89q.worldedit.world.AbstractWorld;
import com.sk89q.worldedit.world.RegenOptions;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import com.sk89q.worldedit.world.generation.TreeType;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.math.BlockPos;
import org.enginehub.linbus.stream.LinBinaryIO;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.enginehub.linbus.tree.LinRootEntry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The opened schematic as a world of WorldEdit. */
final class SchematicWorld extends AbstractWorld {
    /** More changes at once could need more memory than the game has. */
    private static final int MAX_CHANGES = 4_000_000;
    private static final String BIOME = "minecraft:plains";

    private final int minY, maxY;
    private BuildTools.Site site;
    /** Changed blocks whose neighbours have not adjusted yet, and what was there before. */
    private final LongArrayList unsettled = new LongArrayList();
    private final ArrayList<net.minecraft.block.BlockState> before = new ArrayList<>();
    private boolean settlingLater;

    SchematicWorld(BuildTools.Site site) {
        this.site = site;
        minY = site.world().getBottomY();
        maxY = site.world().getTopYInclusive();
    }

    /** Lets go of the schematic. After that only the name and the height of this world are left. */
    void close() { site = null; }

    private BlockPos inGrid(BlockVector3 pos) {
        BlockPos origin = site.origin();
        return new BlockPos(pos.x() - origin.getX(), pos.y() - origin.getY(), pos.z() - origin.getZ());
    }

    @Override public String getName() { return "schematic"; }
    @Override public String id() { return "opmatica:schematic"; }
    @Override public int getMinY() { return minY; }
    @Override public int getMaxY() { return maxY; }
    @Override public BlockVector3 getSpawnPosition() { return BlockVector3.at(site.origin().getX(), site.origin().getY(), site.origin().getZ()); }

    // ---- Blocks ----------------------------------------------------------------------------------------------

    @Override public BlockState getBlock(BlockVector3 pos) { return Blocks.toWorldEdit(site.rules().block(inGrid(pos))); }

    @Override
    public BaseBlock getFullBlock(BlockVector3 pos) {
        BlockPos place = inGrid(pos);
        BlockState state = Blocks.toWorldEdit(site.rules().block(place));
        NbtCompound data = site.rules().data(place);
        return data == null ? state.toBaseBlock() : state.toBaseBlock(LazyReference.from(() -> toWorldEdit(data)));
    }

    @Override
    public <B extends BlockStateHolder<B>> boolean setBlock(BlockVector3 pos, B block, SideEffectSet effects) throws WorldEditException {
        if (site.rules().unfinished() >= MAX_CHANGES) throw new MaxChangedBlocksException(MAX_CHANGES);
        NbtCompound data = null;
        if (block instanceof BaseBlock full && full.getNbt() != null) {
            data = toMinecraft(full.getNbt());
            if (!full.getNbtId().isBlank()) data.putString("id", full.getNbtId());
        }
        BlockPos place = inGrid(pos);
        net.minecraft.block.BlockState state = Blocks.toMinecraft(block.toImmutableState());
        boolean neighbors = effects.shouldApply(SideEffect.NEIGHBORS);
        if (!settlingLater) return site.rules().put(place, state, data, neighbors, effects.shouldApply(SideEffect.VALIDATION));
        net.minecraft.block.BlockState old = site.rules().block(place);
        boolean changed = site.rules().put(place, state, data, false, false);
        if (changed && neighbors) {
            unsettled.add(place.asLong());
            before.add(old);
        }
        return changed;
    }

    /**
     * Lets all neighbours adjust together in {@link #settle}. WorldEdit can do this itself, but the table it uses for that
     * gets slower with every block: 3.7 million blocks took almost a minute.
     */
    void settleLater(boolean later) { settlingLater = later; }

    /** The neighbours of all blocks that were placed since the last time adjust themselves. */
    void settle() {
        for (int i = 0; i < unsettled.size(); i++) site.rules().adjustNeighbors(BlockPos.fromLong(unsettled.getLong(i)), before.get(i));
        unsettled.clear();
        unsettled.trim();
        before.clear();
        before.trimToSize();
    }

    /** WorldEdit usually places all blocks first and lets the neighbours adjust at the end. */
    @Override
    public Set<SideEffect> applySideEffects(BlockVector3 pos, BlockState previous, SideEffectSet effects) {
        if (!effects.shouldApply(SideEffect.NEIGHBORS)) return Set.of();
        site.rules().adjustNeighbors(inGrid(pos), Blocks.toMinecraft(previous));
        return Set.of(SideEffect.NEIGHBORS);
    }

    private static LinCompoundTag toWorldEdit(NbtCompound data) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompound(data, new DataOutputStream(bytes));
            return LinBinaryIO.readUsing(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())), LinRootEntry::readFrom).value();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static NbtCompound toMinecraft(LinCompoundTag data) {
        try {
            return NbtIo.readCompound(new DataInputStream(new ByteArrayInputStream(new LinRootEntry("", data).writeToArray())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public boolean clearContainerBlockContents(BlockVector3 pos) {
        BlockPos place = inGrid(pos);
        NbtCompound data = site.rules().data(place);
        if (data == null || !data.contains("Items")) return false;
        NbtCompound empty = data.copy();
        empty.remove("Items");
        return site.rules().put(place, site.rules().block(place), empty, false, false);
    }

    @Override
    public void simulateBlockMine(BlockVector3 pos) {
        site.rules().put(inGrid(pos), net.minecraft.block.Blocks.AIR.getDefaultState(), null, true, false);
    }

    @Override public int getBlockLightLevel(BlockVector3 pos) { return site.world().getLightLevel(new BlockPos(pos.x(), pos.y(), pos.z())); }

    // ---- What a schematic does not have ----------------------------------------------------------------------

    @Override public BiomeType getBiome(BlockVector3 pos) { return BiomeType.REGISTRY.get(BIOME); }
    @Override public boolean setBiome(BlockVector3 pos, BiomeType biome) { return false; }
    @Override public void dropItem(Vector3 pos, BaseItemStack item) {}
    @Override public boolean regenerate(Region region, Extent extent, RegenOptions options) { return false; }
    @Override public boolean generateTree(TreeType type, EditSession session, BlockVector3 pos) { return false; }
    @Override public List<? extends Entity> getEntities(Region region) { return List.of(); }
    @Override public List<? extends Entity> getEntities() { return List.of(); }
    @Override public Entity createEntity(Location location, BaseEntity entity) { return null; }
}
