package com.icecheat.opmatica.client.progress;

import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares one placement with the world. The work is cut into cells of at most 16 x 16 x 16 blocks that are checked
 * when something changes there, so that a frame never waits for a large schematic. Cells in chunks that are not loaded
 * keep what was last seen there. Main thread only.
 */
final class BuildProgress {
    private static final int CELL = 16;
    private static final long FIRST_COUNT_NANOS = 2_000_000, CHECK_NANOS = 500_000;
    /** The slow round through all cells: how often one is checked, and how many are looked at to find one that is loaded. */
    private static final int ROUND_TICKS = 4, ROUND_STEPS = 32;

    /** Everything that decides where which block belongs. A different layout needs a new count. */
    record Layout(BlockPos origin, BlockRotation rotation, BlockMirror mirror, List<Region> regions) {
        /** The containers have no equals of their own, so a file that was read again counts as another layout. */
        record Region(String name, BlockPos position, BlockRotation rotation, BlockMirror mirror, LitematicaBlockStateContainer blocks) {}

        static Layout of(SchematicPlacement placement) {
            LitematicaSchematic schematic = placement.getSchematic();
            List<Region> regions = new ArrayList<>();
            for (SubRegionPlacement region : placement.getEnabledRelativeSubRegionPlacements().values()) {
                LitematicaBlockStateContainer blocks = schematic.getSubRegionContainer(region.getName());
                if (blocks != null) regions.add(new Region(region.getName(), region.getPos(), region.getRotation(), region.getMirror(), blocks));
            }
            return new Layout(placement.getOrigin(), placement.getRotation(), placement.getMirror(), regions);
        }
    }

    /** What a block of the schematic needs in the world. {@code state} is null when it does not count. */
    static final class Wanted {
        final BlockState state;
        final List<ItemStack> items;
        /** How often it was found in the cell that is being checked. */
        private int found, absent;

        Wanted(BlockState state, List<ItemStack> items) {
            this.state = state;
            this.items = items;
        }
    }

    private static final Wanted NOTHING = new Wanted(null, List.of());

    /** One region with the way from the world back into its container. */
    static final class Part {
        final LitematicaBlockStateContainer blocks;
        /** World position of the first block and the steps in the world for one block along each axis of the container. */
        final BlockPos start, stepX, stepY, stepZ;
        final BlockMirror mirrorMain, mirrorRegion;
        final BlockRotation rotation;
        final Map<BlockState, Wanted> wanted = new IdentityHashMap<>();
        /** Null when this is not a map made of carpets. */
        private final MapFloor floor;

        Part(SchematicPlacement placement, Layout.Region region) {
            blocks = region.blocks;
            floor = MapFloor.of(blocks);
            SubRegionPlacement sub = placement.getRelativeSubRegionPlacement(region.name);
            Vec3i size = placement.getSchematic().getAreaSizeAsVec3i(region.name);
            BlockPos end = PositionUtils.getRelativeEndPositionFromAreaSize(size);
            BlockPos corner = PositionUtils.getMinCorner(BlockPos.ORIGIN, end);
            start = PositionUtils.getTransformedPlacementPosition(corner, placement, sub)
                    .add(PositionUtils.getTransformedBlockPos(region.position, placement.getMirror(), placement.getRotation()))
                    .add(placement.getOrigin());
            stepX = PositionUtils.getTransformedPlacementPosition(new BlockPos(1, 0, 0), placement, sub);
            stepY = PositionUtils.getTransformedPlacementPosition(new BlockPos(0, 1, 0), placement, sub);
            stepZ = PositionUtils.getTransformedPlacementPosition(new BlockPos(0, 0, 1), placement, sub);
            mirrorMain = placement.getMirror();
            rotation = placement.getRotation().rotate(region.rotation);
            boolean turned = placement.getRotation() == BlockRotation.CLOCKWISE_90 || placement.getRotation() == BlockRotation.COUNTERCLOCKWISE_90;
            // Litematica swaps the axis of the inner mirror in the same way when it shows or pastes a region.
            mirrorRegion = !turned || region.mirror == BlockMirror.NONE ? region.mirror
                    : region.mirror == BlockMirror.FRONT_BACK ? BlockMirror.LEFT_RIGHT : BlockMirror.FRONT_BACK;
        }

        BlockPos end() {
            Vec3i size = blocks.getSize();
            return start.add(stepX.multiply(size.getX() - 1)).add(stepY.multiply(size.getY() - 1)).add(stepZ.multiply(size.getZ() - 1));
        }

        Wanted at(int worldX, int worldY, int worldZ) {
            int x = worldX - start.getX(), y = worldY - start.getY(), z = worldZ - start.getZ();
            int blockX = along(stepX, x, y, z), blockY = along(stepY, x, y, z), blockZ = along(stepZ, x, y, z);
            if (floor != null && floor.contains(blockX, blockY, blockZ)) return NOTHING;
            BlockState state = blocks.get(blockX, blockY, blockZ);
            Wanted known = wanted.get(state);
            if (known == null) wanted.put(state, known = create(state));
            return known;
        }

        private static int along(BlockPos step, int x, int y, int z) { return step.getX() * x + step.getY() * y + step.getZ() * z; }

        private Wanted create(BlockState state) {
            if (!counts(state)) return NOTHING;
            List<ItemStack> items = items(state);
            return new Wanted(state.mirror(mirrorMain).mirror(mirrorRegion).rotate(rotation), items);
        }
    }

    private static final class Cell {
        final Part part;
        final int minX, minY, minZ, maxX, maxY, maxZ;
        int total, built, wrong;
        boolean seen;
        /** A single block has changed there, so the difference was built and has not just been loaded. */
        boolean touched;
        Object2IntOpenHashMap<Item> needed, missing;

        Cell(Part part, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.part = part;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }
    }

    private final Layout layout;
    private List<Cell> cells = new ArrayList<>();
    /** The cells by their chunk. */
    private final Long2ObjectMap<List<Cell>> columns = new Long2ObjectOpenHashMap<>();
    /** Where something has changed. */
    private final Set<Cell> outdated = new LinkedHashSet<>();
    private final Object2IntOpenHashMap<Item> needed = new Object2IntOpenHashMap<>();
    private final Object2IntOpenHashMap<Item> missing = new Object2IntOpenHashMap<>();
    /** The different blocks in the cell that is being checked. */
    private final List<Wanted> found = new ArrayList<>();
    private int total, built, wrong, unseen, placed;
    private int next, ticks;
    private boolean counted;
    private int changes;

    BuildProgress(SchematicPlacement placement, Layout layout) {
        this.layout = layout;
        for (Layout.Region region : layout.regions) addCells(new Part(placement, region));
        for (Cell cell : cells) columns.computeIfAbsent(ChunkPos.toLong(cell.minX >> 4, cell.minZ >> 4), chunk -> new ArrayList<>()).add(cell);
    }

    private void addCells(Part part) {
        BlockPos end = part.end();
        BlockPos min = PositionUtils.getMinCorner(part.start, end), max = PositionUtils.getMaxCorner(part.start, end);
        // Along the borders of the chunks, so that every cell lies in a single one.
        for (int y = min.getY() & -CELL; y <= max.getY(); y += CELL) {
            for (int z = min.getZ() & -CELL; z <= max.getZ(); z += CELL) {
                for (int x = min.getX() & -CELL; x <= max.getX(); x += CELL) {
                    cells.add(new Cell(part, Math.max(x, min.getX()), Math.max(y, min.getY()), Math.max(z, min.getZ()),
                            Math.min(x + CELL - 1, max.getX()), Math.min(y + CELL - 1, max.getY()), Math.min(z + CELL - 1, max.getZ())));
                }
            }
        }
    }

    boolean fits(Layout other) { return layout.equals(other); }

    /** False until every block of the schematic was counted once. */
    boolean isCounted() { return counted; }
    int total() { return total; }
    int built() { return built; }
    int wrong() { return wrong; }
    /** True while there are parts that the player has not been near to yet. */
    boolean hasUnseen() { return unseen > 0; }
    Object2IntMap<Item> needed() { return needed; }
    Object2IntMap<Item> missing() { return missing; }
    /** Changes whenever one of the numbers does. */
    int changes() { return changes; }

    /** How many blocks were placed since the last call. */
    int takePlaced() {
        int result = placed;
        placed = 0;
        return result;
    }

    /** Checks everything again, because changes have been missed. */
    void recheck() {
        for (Cell cell : cells) cell.touched = false;
        outdated.addAll(cells);
    }

    void tick(ClientWorld world) {
        long start = System.nanoTime();
        for (long chunk : WorldChanges.chunks) {
            for (Cell cell : columns.getOrDefault(chunk, List.of())) {
                cell.touched = false;
                outdated.add(cell);
            }
        }
        for (long section : WorldChanges.sections) {
            for (Cell cell : columns.getOrDefault(ChunkPos.toLong(ChunkSectionPos.unpackX(section), ChunkSectionPos.unpackZ(section)), List.of())) {
                if (cell.minY >> 4 != ChunkSectionPos.unpackY(section)) continue;
                cell.touched = true;
                outdated.add(cell);
            }
        }
        if (!counted) {
            while (next < cells.size()) {
                check(cells.get(next++), world);
                if (System.nanoTime() - start > FIRST_COUNT_NANOS) return;
            }
            // Large schematics are mostly air.
            cells = new ArrayList<>(cells.stream().filter(cell -> cell.total > 0).toList());
            outdated.removeIf(cell -> cell.total == 0);
            unseen = (int) cells.stream().filter(cell -> !cell.seen).count();
            next = 0;
            counted = true;
            changes++;
            return;
        }
        if (cells.isEmpty()) return;

        for (Iterator<Cell> rest = outdated.iterator(); rest.hasNext(); ) {
            check(rest.next(), world);
            rest.remove();
            if (System.nanoTime() - start > CHECK_NANOS) return;
        }
        // Another mod may change blocks without telling anybody, so all cells are checked anyway, one after the other.
        if (ticks++ % ROUND_TICKS != 0) return;
        for (int i = 0; i < Math.min(ROUND_STEPS, cells.size()); i++) if (check(cells.get(next++ % cells.size()), world)) return;
    }

    /** Returns false for a cell that is not loaded. */
    private boolean check(Cell cell, ClientWorld world) {
        WorldChunk chunk = world.getChunkManager().getChunk(cell.minX >> 4, cell.minZ >> 4, ChunkStatus.FULL, false);
        if (chunk == null && counted) return false;

        // A cell never reaches beyond one section of the chunk.
        int index = chunk == null ? -1 : chunk.getSectionIndex(cell.minY);
        ChunkSection section = index < 0 || index >= chunk.getSectionArray().length ? null : chunk.getSection(index);
        int newTotal = 0, newBuilt = 0, newWrong = 0;
        Object2IntOpenHashMap<Item> newNeeded = new Object2IntOpenHashMap<>(), newMissing = new Object2IntOpenHashMap<>();
        for (int y = cell.minY; y <= cell.maxY; y++) {
            for (int z = cell.minZ; z <= cell.maxZ; z++) {
                for (int x = cell.minX; x <= cell.maxX; x++) {
                    Wanted wanted = cell.part.at(x, y, z);
                    if (wanted.state == null) continue;
                    newTotal++;
                    if (wanted.found++ == 0) found.add(wanted);
                    BlockState actual = chunk == null ? null : section == null ? Blocks.VOID_AIR.getDefaultState() : section.getBlockState(x & 15, y & 15, z & 15);
                    if (actual != null && BlockMatch.matches(wanted.state, actual)) {
                        newBuilt++;
                        continue;
                    }
                    List<ItemStack> rest = actual == null ? null : rest(wanted, actual);
                    if (rest == null) wanted.absent++;
                    else add(newMissing, rest, 1);
                    if (rest == null && actual != null && !actual.isReplaceable()) newWrong++;
                }
            }
        }
        // Counting every single block in the maps would take most of the time.
        for (Wanted wanted : found) {
            add(newNeeded, wanted.items, wanted.found);
            if (wanted.absent > 0) add(newMissing, wanted.items, wanted.absent);
            wanted.found = wanted.absent = 0;
        }
        found.clear();
        if (cell.touched && counted && cell.seen) placed += newBuilt - cell.built;
        cell.touched = false;
        if (chunk != null && !cell.seen) {
            cell.seen = true;
            if (counted) unseen--;
            changes++;
        }
        if (cell.needed != null && newTotal == cell.total && newBuilt == cell.built && newWrong == cell.wrong
                && newMissing.equals(cell.missing) && newNeeded.equals(cell.needed)) return true;
        total += newTotal - cell.total;
        built += newBuilt - cell.built;
        wrong += newWrong - cell.wrong;
        if (cell.needed != null) {
            cell.needed.object2IntEntrySet().forEach(entry -> subtract(needed, entry));
            cell.missing.object2IntEntrySet().forEach(entry -> subtract(missing, entry));
        }
        newNeeded.object2IntEntrySet().forEach(entry -> needed.addTo(entry.getKey(), entry.getIntValue()));
        newMissing.object2IntEntrySet().forEach(entry -> missing.addTo(entry.getKey(), entry.getIntValue()));
        cell.total = newTotal;
        cell.built = newBuilt;
        cell.wrong = newWrong;
        cell.needed = newNeeded;
        cell.missing = newMissing;
        changes++;
        return true;
    }

    private static void subtract(Object2IntOpenHashMap<Item> counts, Object2IntMap.Entry<Item> entry) {
        int before = counts.addTo(entry.getKey(), -entry.getIntValue());
        if (before == entry.getIntValue()) counts.removeInt(entry.getKey());
    }

    private static void add(Object2IntOpenHashMap<Item> counts, List<ItemStack> items, int factor) {
        for (ItemStack stack : items) counts.addTo(stack.getItem(), stack.getCount() * factor);
    }

    /**
     * What has to be added when the right block is there and only a part of it is missing, for example the second half of
     * a double slab. Otherwise null, also for a block that is turned the wrong way: it needs everything again.
     */
    static List<ItemStack> rest(Wanted wanted, BlockState actual) {
        if (actual.getBlock() != wanted.state.getBlock()) return null;
        Object2IntOpenHashMap<Item> counts = new Object2IntOpenHashMap<>();
        add(counts, wanted.items, 1);
        add(counts, items(actual), -1);
        List<ItemStack> rest = new ArrayList<>();
        counts.object2IntEntrySet().forEach(entry -> { if (entry.getIntValue() > 0) rest.add(new ItemStack(entry.getKey(), entry.getIntValue())); });
        return rest.isEmpty() ? null : rest;
    }

    /** Blocks that appear by themselves are left out. */
    private static boolean counts(BlockState state) {
        Block block = state.getBlock();
        if (state.isAir() || block == Blocks.STRUCTURE_VOID || block == Blocks.PISTON_HEAD || block == Blocks.MOVING_PISTON) return false;
        return !(block instanceof FluidBlock) || state.get(FluidBlock.LEVEL) == 0;
    }

    private static List<ItemStack> items(BlockState state) {
        List<ItemStack> items = new ArrayList<>(MaterialCache.getInstance().getItems(state));
        items.removeIf(ItemStack::isEmpty);
        if (state.contains(Properties.WATERLOGGED) && state.get(Properties.WATERLOGGED)) items.add(new ItemStack(Items.WATER_BUCKET));
        return items;
    }
}
