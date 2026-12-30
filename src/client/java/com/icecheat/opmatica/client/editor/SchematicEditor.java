package com.icecheat.opmatica.client.editor;

import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.Leashes;
import com.icecheat.opmatica.client.library.Passengers;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Scene.Area;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtByte;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtFloat;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Changes a schematic and remembers every step for undo and redo. Knows nothing about the interface. */
public final class SchematicEditor {
    private static final int MAX_STEPS = 500;
    /** Limits the memory of the history. One changed block needs eight bytes. */
    private static final long MAX_REMEMBERED_BLOCKS = 24L << 20;

    /** Joining bigger steps again and again would take too long. */
    private static final int MAX_JOINED = 20_000;

    private sealed interface Step {
        long weight();
    }

    /** Blocks that changed inside the same grid, and entities that came or went with them. */
    private record Blocks(int[] positions, char[] before, char[] after, Map<BlockPos, NbtCompound> removedData,
                          Map<BlockPos, NbtCompound> addedData, List<NbtCompound> removedEntities, List<NbtCompound> entities) implements Step {
        @Override public long weight() { return positions.length; }
    }

    /** The whole schematic was replaced, for example by a turned one. */
    private record Whole(SchematicDocument before, SchematicDocument after) implements Step {
        @Override public long weight() {
            return (long) before.grid().width * before.grid().height * before.grid().length / 2;
        }
    }

    private SchematicDocument document;
    private final Deque<Step> undo = new ArrayDeque<>();
    private final Deque<Step> redo = new ArrayDeque<>();
    /** The step that was on top when the schematic was saved. */
    private Step savedAt;
    private boolean savedStepLost;
    private int revision;
    /** Hears about every change while others build in the same schematic, otherwise null. */
    private Sharing shared;

    /** Hears what changes in the schematic. */
    public interface Sharing {
        /**
         * @param places   packed positions, relative to the origin of a placement because that stays the same when the schematic grows
         * @param entities numbers of those that have come or gone
         */
        void changed(LongSet places, Set<UUID> entities);
    }

    public SchematicEditor(SchematicDocument document) {
        // Entities can be added later.
        this.document = new SchematicDocument(document.grid(), document.offset(), document.blockEntities(), new ArrayList<>(document.entities()),
                document.author(), document.description());
    }

    public SchematicDocument document() { return document; }
    public BlockGrid grid() { return document.grid(); }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    /** Changes with everything that happens to the schematic. */
    public int revision() { return revision; }
    public boolean isChanged() { return savedStepLost || undo.peekLast() != savedAt; }

    public void markSaved() {
        savedAt = undo.peekLast();
        savedStepLost = false;
    }

    /** Saving has failed after all. */
    public void markUnsaved() { savedStepLost = true; }

    // ---- Building together -----------------------------------------------------------------------------------

    /**
     * From now on others build in the same schematic. Undoing then only takes back what is still as the own step has left
     * it, and never makes the schematic smaller again. That is why steps that replaced everything are forgotten.
     *
     * @param changed hears about everything that changes here. Null when the player is alone again.
     */
    public void share(Sharing changed) {
        shared = changed;
        if (changed == null) return;
        boolean lost = redo.contains(savedAt);
        redo.clear();
        if (undo.stream().anyMatch(Whole.class::isInstance)) {
            lost |= savedAt == null;
            boolean whole;
            do {
                Step dropped = undo.removeFirst();
                lost |= dropped == savedAt;
                whole = undo.stream().anyMatch(Whole.class::isInstance);
            } while (whole || undo.peekFirst() instanceof Whole);
        }
        savedStepLost |= lost;
    }

    /** Where the player may build, relative to the origin of a placement. Null means everywhere. */
    private BlockBox limit;

    public void limit(BlockBox limit) { this.limit = limit; }
    public boolean isLimited() { return limit != null; }
    /** @param pos in the grid */
    public boolean isFree(BlockPos pos) { return limit == null || limit.contains(pos.add(document.offset())); }

    /** Removes the blocks that the player may not change. */
    public void keepInside(Long2ObjectMap<BlockState> changes) {
        if (limit != null) changes.keySet().removeIf((long pos) -> !isFree(BlockPos.fromLong(pos)));
    }

    /** Nothing that has happened until now can be undone any more. */
    public void forgetSteps() {
        savedStepLost |= isChanged();
        savedAt = null;
        undo.clear();
        redo.clear();
    }

    /**
     * Takes over what somebody else has built. It is not a step of the own history.
     *
     * @param changes blocks by packed position in the grid. Whatever a chest or a sign there contained is gone.
     * @param data    contents that belong to the new blocks
     * @return where contents are different now, or null when the schematic would get too big. Nothing is changed then.
     */
    public Set<BlockPos> takeOver(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data) {
        Area area = areaWith(changes);
        BlockPos shift = BlockPos.ORIGIN;
        if (!isWhole(area)) {
            if (area.volume() > BlockGrid.MAX_VOLUME) return null;
            grow(area);
            shift = new BlockPos(-area.x0(), -area.y0(), -area.z0());
        }
        Set<BlockPos> newData = new HashSet<>();
        for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
            BlockPos before = BlockPos.fromLong(change.getLongKey()), pos = before.add(shift);
            if (!grid().contains(pos.getX(), pos.getY(), pos.getZ())) continue;
            grid().set(pos.getX(), pos.getY(), pos.getZ(), change.getValue());
            NbtCompound now = data.get(before);
            NbtCompound old = now == null ? document.blockEntities().remove(pos) : document.blockEntities().put(pos, now);
            if (!Objects.equals(old, now)) newData.add(before);
        }
        savedStepLost = true;
        revision++;
        return newData;
    }

    /**
     * Takes over entities that somebody else has added or removed. Those that are already here stay as they are.
     *
     * @param entities relative to the origin of a placement
     * @return the numbers of those that are new here
     */
    public Set<UUID> takeOver(List<NbtCompound> entities, Set<UUID> gone) {
        removeEntities(gone);
        Map<UUID, NbtCompound> added = EntityData.byNumber(entities);
        added.keySet().removeAll(EntityData.byNumber(document.entities()).keySet());
        added.replaceAll((number, entity) -> EntityData.move(entity, document.offset().multiply(-1)));
        Area area = areaWith(Long2ObjectMaps.emptyMap(), added.values());
        if (!isWhole(area) && area.volume() <= BlockGrid.MAX_VOLUME) {
            grow(area);
            added.replaceAll((number, entity) -> EntityData.move(entity, new BlockPos(-area.x0(), -area.y0(), -area.z0())));
        }
        document.entities().addAll(added.values());
        savedStepLost = true;
        revision++;
        return added.keySet();
    }

    private void removeEntities(Set<UUID> numbers) {
        if (!numbers.isEmpty()) document.entities().removeIf(entity -> EntityData.number(entity).filter(numbers::contains).isPresent());
    }

    /** Makes room without a step of its own. The steps so far still fit afterwards. */
    private void grow(Area area) {
        BlockGrid old = grid();
        document = part(area);
        renew(undo, old, area);
        renew(redo, old, area);
    }

    private void renew(Deque<Step> steps, BlockGrid old, Area area) {
        List<Step> moved = new ArrayList<>(steps.size());
        for (Step step : steps) {
            Step result = step instanceof Blocks blocks ? moved(blocks, old, area) : step;
            if (step == savedAt) savedAt = result;
            moved.add(result);
        }
        steps.clear();
        steps.addAll(moved);
    }

    private static Blocks moved(Blocks step, BlockGrid old, Area area) {
        int[] positions = new int[step.positions().length];
        for (int i = 0; i < positions.length; i++) {
            int position = step.positions()[i], layer = position / old.width;
            int x = position % old.width - area.x0(), y = layer / old.length - area.y0(), z = layer % old.length - area.z0();
            positions[i] = (y * area.length() + z) * area.width() + x;
        }
        return new Blocks(positions, step.before(), step.after(), moved(step.removedData(), area), moved(step.addedData(), area),
                moved(step.removedEntities(), area), moved(step.entities(), area));
    }

    private static Map<BlockPos, NbtCompound> moved(Map<BlockPos, NbtCompound> data, Area area) {
        Map<BlockPos, NbtCompound> result = new HashMap<>();
        data.forEach((pos, nbt) -> result.put(pos.add(-area.x0(), -area.y0(), -area.z0()), nbt));
        return result;
    }

    private static List<NbtCompound> moved(List<NbtCompound> entities, Area area) {
        return entities.stream().map(entity -> EntityData.move(entity, new BlockPos(-area.x0(), -area.y0(), -area.z0()))).toList();
    }

    private void tell(Blocks step) {
        if (shared == null) return;
        // In the same order, so that neighbours are sent together.
        LongSet places = new LongLinkedOpenHashSet(step.positions().length);
        for (int cell : step.positions()) places.add(place(cell).add(document.offset()).asLong());
        for (BlockPos pos : step.addedData().keySet()) places.add(pos.add(document.offset()).asLong());
        for (BlockPos pos : step.removedData().keySet()) places.add(pos.add(document.offset()).asLong());
        Set<UUID> entities = new HashSet<>(EntityData.byNumber(step.removedEntities()).keySet());
        entities.addAll(EntityData.byNumber(step.entities()).keySet());
        shared.changed(places, entities);
    }

    // ---- Blocks ----------------------------------------------------------------------------------------------

    public boolean set(int x, int y, int z, BlockState state) {
        return fill(new Area(x, y, z, x, y, z), state) > 0;
    }

    /** Fills the area. Null removes the blocks. Returns the number of changed blocks. */
    public int fill(Area area, BlockState state) {
        int index = grid().indexOf(state);
        return change(area, (x, y, z, old) -> index);
    }

    /** Fills only the empty places of the area. */
    public int fillEmpty(Area area, BlockState state) {
        int index = grid().indexOf(state);
        return change(area, (x, y, z, old) -> old == 0 ? index : old);
    }

    /** Decides what becomes of a place. Gets and returns an index of the palette. */
    interface CellChange {
        int apply(int x, int y, int z, int old);
    }

    /** Replaces one kind of block inside the area, including all of its orientations. */
    public int replace(Area area, BlockState from, BlockState to) {
        BlockGrid grid = grid();
        int target = grid.indexOf(to);
        boolean[] matches = new boolean[grid.palette().size()];
        for (int i = 1; i < matches.length; i++) matches[i] = grid.palette().get(i).isOf(from.getBlock());
        // Keep the orientation where the new block has one as well.
        int[] result = new int[matches.length];
        for (int i = 1; i < matches.length; i++) {
            if (matches[i]) result[i] = to == null ? target : grid.indexOf(to.getBlock().getStateWithProperties(grid.palette().get(i)));
        }
        return change(area, (x, y, z, old) -> old < matches.length && matches[old] ? result[old] : old);
    }

    /** Goes through the area once. Returns the number of changed blocks. */
    int change(Area requested, CellChange operator) {
        Map<BlockPos, NbtCompound> removed = new HashMap<>();
        Cells cells = apply(requested, operator, removed);
        if (cells.positions().length > 0) {
            remember(new Blocks(cells.positions(), cells.before(), cells.after(), removed, Map.of(), List.of(), List.of()));
        }
        return cells.positions().length;
    }

    /** The blocks of a step. */
    private record Cells(int[] positions, char[] before, char[] after) {}

    /** @param removed gets the contents that are gone together with their blocks */
    private Cells apply(Area requested, CellChange operator, Map<BlockPos, NbtCompound> removed) {
        BlockGrid grid = grid();
        Area area = new Area(Math.max(0, requested.x0()), Math.max(0, requested.y0()), Math.max(0, requested.z0()),
                Math.min(grid.width - 1, requested.x1()), Math.min(grid.height - 1, requested.y1()),
                Math.min(grid.length - 1, requested.z1()));
        int[] positions = new int[64];
        char[] before = new char[64], after = new char[64];
        int count = 0;
        for (int y = area.y0(); y <= area.y1(); y++) {
            for (int z = area.z0(); z <= area.z1(); z++) {
                for (int x = area.x0(); x <= area.x1(); x++) {
                    int old = grid.index(x, y, z), next = operator.apply(x, y, z, old);
                    if (old == next) continue;
                    if (count == positions.length) {
                        positions = Arrays.copyOf(positions, count * 2);
                        before = Arrays.copyOf(before, count * 2);
                        after = Arrays.copyOf(after, count * 2);
                    }
                    positions[count] = (y * grid.length + z) * grid.width + x;
                    before[count] = (char) old;
                    after[count++] = (char) next;
                    grid.setIndex(x, y, z, next);
                    if (!document.blockEntities().isEmpty() && !isSameKind(old, next)) {
                        BlockPos pos = new BlockPos(x, y, z);
                        NbtCompound data = document.blockEntities().remove(pos);
                        if (data != null) removed.put(pos, data);
                    }
                }
            }
        }
        return new Cells(Arrays.copyOf(positions, count), Arrays.copyOf(before, count), Arrays.copyOf(after, count));
    }

    /** A sign made of another wood keeps its text. */
    private boolean isSameKind(int old, int next) {
        return old != 0 && next != 0 && grid().palette().get(old).getBlock().getClass() == grid().palette().get(next).getBlock().getClass();
    }

    /**
     * Changes single blocks in one step. The schematic grows when some of the new ones lie outside of it.
     *
     * @param changes by packed position
     * @param data    new contents of chests, texts of signs and so on
     * @return false when it would get too big. Nothing is changed then.
     */
    public boolean build(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data) { return build(changes, data, List.of()); }

    /** @param entities come in the same step. Everyone needs a number of its own. */
    public boolean build(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data, List<NbtCompound> entities) {
        Area area = areaWith(changes, entities);
        if (isWhole(area)) {
            buildInside(changes, data, entities);
            return true;
        }
        if (area.volume() > BlockGrid.MAX_VOLUME) return false;
        if (shared != null) {
            grow(area);
            Long2ObjectMap<BlockState> movedChanges = new Long2ObjectLinkedOpenHashMap<>(changes.size());
            for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
                movedChanges.put(BlockPos.add(change.getLongKey(), -area.x0(), -area.y0(), -area.z0()), change.getValue());
            }
            buildInside(movedChanges, moved(data, area), moved(entities, area));
            return true;
        }
        SchematicDocument grown = part(area);
        for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
            BlockPos inside = BlockPos.fromLong(change.getLongKey()).add(-area.x0(), -area.y0(), -area.z0());
            if (!grown.grid().contains(inside.getX(), inside.getY(), inside.getZ())) continue;
            grown.grid().set(inside.getX(), inside.getY(), inside.getZ(), change.getValue());
            grown.blockEntities().remove(inside);
        }
        data.forEach((pos, nbt) -> {
            BlockPos inside = pos.add(-area.x0(), -area.y0(), -area.z0());
            if (grown.grid().contains(inside.getX(), inside.getY(), inside.getZ())) grown.blockEntities().put(inside, nbt);
        });
        grown.entities().addAll(moved(entities, area));
        replaceDocument(grown);
        return true;
    }

    private boolean isWhole(Area area) {
        return area.width() == grid().width && area.height() == grid().height && area.length() == grid().length;
    }

    /** The whole schematic together with all new blocks, which may lie outside of it. */
    private Area areaWith(Long2ObjectMap<BlockState> changes) { return areaWith(changes, List.of()); }

    private Area areaWith(Long2ObjectMap<BlockState> changes, Collection<NbtCompound> entities) {
        BlockGrid grid = grid();
        int x0 = 0, y0 = 0, z0 = 0, x1 = grid.width - 1, y1 = grid.height - 1, z1 = grid.length - 1;
        for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
            if (change.getValue().isAir()) continue;
            long pos = change.getLongKey();
            int x = BlockPos.unpackLongX(pos), y = BlockPos.unpackLongY(pos), z = BlockPos.unpackLongZ(pos);
            x0 = Math.min(x0, x);
            y0 = Math.min(y0, y);
            z0 = Math.min(z0, z);
            x1 = Math.max(x1, x);
            y1 = Math.max(y1, y);
            z1 = Math.max(z1, z);
        }
        for (NbtCompound entity : entities) {
            BlockPos pos = EntityData.block(entity);
            x0 = Math.min(x0, pos.getX());
            y0 = Math.min(y0, pos.getY());
            z0 = Math.min(z0, pos.getZ());
            x1 = Math.max(x1, pos.getX());
            y1 = Math.max(y1, pos.getY());
            z1 = Math.max(z1, pos.getZ());
        }
        return new Area(x0, y0, z0, x1, y1, z1);
    }

    private void buildInside(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data, List<NbtCompound> entities) {
        BlockGrid grid = grid();
        int[] positions = new int[changes.size()];
        char[] before = new char[positions.length], after = new char[positions.length];
        int count = 0, next = 0;
        BlockState last = null;
        Map<BlockPos, NbtCompound> removed = new HashMap<>(), added = new HashMap<>();
        for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
            long packed = change.getLongKey();
            int x = BlockPos.unpackLongX(packed), y = BlockPos.unpackLongY(packed), z = BlockPos.unpackLongZ(packed);
            if (!grid.contains(x, y, z)) continue;
            // Millions of blocks at once are mostly the same.
            if (change.getValue() != last) next = grid.indexOf(last = change.getValue());
            int old = grid.index(x, y, z);
            if (old == next) continue;
            positions[count] = (y * grid.length + z) * grid.width + x;
            before[count] = (char) old;
            after[count++] = (char) next;
            // A door that opens keeps its data, another block does not.
            boolean same = old != 0 && next != 0 && grid.palette().get(old).isOf(grid.palette().get(next).getBlock());
            grid.setIndex(x, y, z, next);
            if (same || document.blockEntities().isEmpty()) continue;
            BlockPos pos = BlockPos.fromLong(packed);
            NbtCompound oldData = document.blockEntities().remove(pos);
            if (oldData != null) removed.put(pos, oldData);
        }
        data.forEach((pos, nbt) -> {
            if (!grid.contains(pos.getX(), pos.getY(), pos.getZ())) return;
            NbtCompound old = document.blockEntities().put(pos, nbt);
            if (nbt.equals(old)) return;
            if (old != null) removed.put(pos, old);
            added.put(pos, nbt);
        });
        document.entities().addAll(entities);
        if (count > 0 || !added.isEmpty() || !entities.isEmpty()) {
            Blocks step = new Blocks(Arrays.copyOf(positions, count), Arrays.copyOf(before, count), Arrays.copyOf(after, count), removed, added,
                    List.of(), List.copyOf(entities));
            remember(step);
            tell(step);
        }
    }

    /**
     * Takes an entity out in one step.
     *
     * @param next comes in its place with a number of its own, or null
     */
    public void replaceEntity(NbtCompound old, NbtCompound next) {
        removeEntities(EntityData.byNumber(List.of(old)).keySet());
        List<NbtCompound> come = next == null ? List.of() : List.of(next);
        document.entities().addAll(come);
        Blocks step = new Blocks(new int[0], new char[0], new char[0], Map.of(), Map.of(), List.of(old), come);
        remember(step);
        tell(step);
    }

    /**
     * Changes that follow from the last step, for example sand that falls after a block below it is gone. They are undone
     * together with it. Apart from that it is the same as {@link #build}.
     */
    public boolean buildAlong(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data) {
        Step last = undo.peekLast();
        // A saved step has to stay as it is, or nobody would know that there is something new.
        Blocks before = last != savedAt && redo.isEmpty() && last instanceof Blocks blocks && blocks.weight() <= MAX_JOINED ? blocks : null;
        int width = grid().width, length = grid().length, height = grid().height;
        if (!build(changes, data)) return false;
        // Building together, the steps have been renewed when the schematic has grown.
        if (width != grid().width || length != grid().length || height != grid().height) return true;
        if (before == null || undo.peekLast() == last || !(undo.peekLast() instanceof Blocks after) || after.weight() > MAX_JOINED) return true;
        undo.removeLast();
        // Old steps may have been forgotten in the meantime.
        if (undo.peekLast() == last) undo.removeLast();
        undo.addLast(join(before, after));
        return true;
    }

    private static Blocks join(Blocks first, Blocks second) {
        Int2IntMap places = new Int2IntOpenHashMap();
        places.defaultReturnValue(-1);
        int[] positions = Arrays.copyOf(first.positions(), first.positions().length + second.positions().length);
        char[] before = Arrays.copyOf(first.before(), positions.length), after = Arrays.copyOf(first.after(), positions.length);
        int count = first.positions().length;
        for (int i = 0; i < count; i++) places.put(positions[i], i);
        for (int i = 0; i < second.positions().length; i++) {
            int at = places.get(second.positions()[i]);
            if (at < 0) {
                at = count++;
                positions[at] = second.positions()[i];
                before[at] = second.before()[i];
            }
            after[at] = second.after()[i];
        }
        Map<BlockPos, NbtCompound> removed = new HashMap<>(second.removedData()), added = new HashMap<>(first.addedData());
        // What only existed between the two steps does not come back.
        removed.keySet().removeAll(first.addedData().keySet());
        removed.putAll(first.removedData());
        added.keySet().removeAll(second.removedData().keySet());
        added.putAll(second.addedData());
        List<NbtCompound> gone = new ArrayList<>(first.removedEntities()), entities = new ArrayList<>(first.entities());
        gone.addAll(second.removedEntities());
        entities.addAll(second.entities());
        return new Blocks(Arrays.copyOf(positions, count), Arrays.copyOf(before, count), Arrays.copyOf(after, count), removed, added, gone, entities);
    }

    // ---- Going back to an earlier state ----------------------------------------------------------------------

    /** Whether the schematic can become like this one. Building together, it never gets smaller. */
    public boolean canRestore(SchematicDocument wanted) { return shared == null || areaWith(wanted).volume() <= BlockGrid.MAX_VOLUME; }

    private Area areaWith(SchematicDocument wanted) {
        BlockPos shift = wanted.offset().subtract(document.offset());
        return new Area(Math.min(0, shift.getX()), Math.min(0, shift.getY()), Math.min(0, shift.getZ()),
                Math.max(grid().width, shift.getX() + wanted.grid().width) - 1, Math.max(grid().height, shift.getY() + wanted.grid().height) - 1,
                Math.max(grid().length, shift.getZ() + wanted.grid().length) - 1);
    }

    /**
     * Makes the schematic like another state of it, in one step that can be undone. Ask {@link #canRestore} first.
     *
     * @return the same as {@link #undo}
     */
    public Touched restore(SchematicDocument wanted) {
        BlockGrid now = grid(), then = wanted.grid();
        boolean fits = wanted.offset().equals(document.offset()) && then.width == now.width && then.height == now.height && then.length == now.length;
        if (!fits) {
            if (shared == null) {
                List<NbtCompound> entities = haveMoved(wanted) ? EntityData.renew(wanted.entities()) : wanted.entities();
                replaceDocument(new SchematicDocument(then, wanted.offset(), new HashMap<>(wanted.blockEntities()), new ArrayList<>(entities),
                        document.author(), document.description()));
                return null;
            }
            Area area = areaWith(wanted);
            if (!isWhole(area)) grow(area);
        }
        BlockGrid grid = grid();
        BlockPos shift = wanted.offset().subtract(document.offset());
        int[] known = new int[then.palette().size()];
        for (int i = 1; i < known.length; i++) known[i] = grid.indexOf(then.palette().get(i));
        Map<BlockPos, NbtCompound> removed = new HashMap<>(), added = new HashMap<>(), data = document.blockEntities();
        Cells cells = apply(new Area(0, 0, 0, grid.width - 1, grid.height - 1, grid.length - 1), (x, y, z, old) -> {
            int inX = x - shift.getX(), inY = y - shift.getY(), inZ = z - shift.getZ();
            return then.contains(inX, inY, inZ) ? known[then.index(inX, inY, inZ)] : 0;
        }, removed);
        for (BlockPos pos : List.copyOf(data.keySet())) {
            if (!wanted.blockEntities().containsKey(pos.subtract(shift))) removed.put(pos, data.remove(pos));
        }
        wanted.blockEntities().forEach((place, nbt) -> {
            BlockPos pos = place.add(shift);
            NbtCompound old = data.get(pos);
            if (old != null && SchematicTransfer.withoutPlace(old).equals(SchematicTransfer.withoutPlace(nbt))) return;
            data.put(pos, nbt);
            if (old != null) removed.put(pos, old);
            added.put(pos, nbt);
        });

        Map<UUID, NbtCompound> gone = EntityData.byNumber(document.entities()), come = new HashMap<>();
        for (Map.Entry<UUID, NbtCompound> entity : EntityData.byNumber(wanted.entities()).entrySet()) {
            come.put(entity.getKey(), EntityData.move(entity.getValue(), shift));
        }
        List<NbtCompound> entities;
        if (haveMoved(wanted)) {
            entities = EntityData.renew(List.copyOf(come.values()));
        } else {
            Set<UUID> before = Set.copyOf(gone.keySet());
            gone.keySet().removeAll(come.keySet());
            come.keySet().removeAll(before);
            entities = List.copyOf(come.values());
        }
        removeEntities(gone.keySet());
        document.entities().addAll(entities);

        Blocks step = new Blocks(cells.positions(), cells.before(), cells.after(), removed, added, List.copyOf(gone.values()), entities);
        if (step.weight() > 0 || !removed.isEmpty() || !added.isEmpty() || !gone.isEmpty() || !entities.isEmpty()) {
            remember(step);
            tell(step);
        }
        return touched(step);
    }

    /**
     * Whether an entity stands somewhere else in the other state, for example because the schematic has been turned since
     * then. They come back with new numbers, because whoever shows the old ones would keep them where they are.
     */
    private boolean haveMoved(SchematicDocument wanted) {
        BlockPos shift = wanted.offset().subtract(document.offset());
        Map<UUID, NbtCompound> now = EntityData.byNumber(document.entities());
        return EntityData.byNumber(wanted.entities()).entrySet().stream().anyMatch(entity -> now.containsKey(entity.getKey())
                && !EntityData.move(entity.getValue(), shift).equals(EntityData.move(now.get(entity.getKey()), BlockPos.ORIGIN)));
    }

    // ---- Whole schematic -------------------------------------------------------------------------------------

    public void rotateClockwise() {
        BlockGrid old = grid();
        transform(new BlockGrid(old.length, old.height, old.width), state -> state.rotate(BlockRotation.CLOCKWISE_90),
                pos -> new BlockPos(old.length - 1 - pos.getZ(), pos.getY(), pos.getX()),
                pos -> new double[]{old.length - pos[2], pos[1], pos[0]}, yaw -> yaw + 90, Direction::rotateYClockwise);
    }

    /** Mirrors along the x axis (west and east change places) or along the z axis. */
    public void mirror(boolean alongX) {
        BlockGrid old = grid();
        BlockMirror mirror = alongX ? BlockMirror.FRONT_BACK : BlockMirror.LEFT_RIGHT;
        transform(new BlockGrid(old.width, old.height, old.length), state -> state.mirror(mirror),
                pos -> alongX ? new BlockPos(old.width - 1 - pos.getX(), pos.getY(), pos.getZ())
                        : new BlockPos(pos.getX(), pos.getY(), old.length - 1 - pos.getZ()),
                pos -> alongX ? new double[]{old.width - pos[0], pos[1], pos[2]} : new double[]{pos[0], pos[1], old.length - pos[2]},
                yaw -> alongX ? -yaw : 180 - yaw, mirror::apply);
    }

    /** Cuts away everything outside of the area. */
    public void crop(Area area) {
        replaceDocument(part(area));
    }

    /** The blocks and entities of an area, which may reach beyond the schematic. */
    private SchematicDocument part(Area area) {
        BlockGrid cropped = grid().part(area.x0(), area.y0(), area.z0(), area.width(), area.height(), area.length());
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        document.blockEntities().forEach((pos, tag) -> {
            if (area.contains(pos.getX(), pos.getY(), pos.getZ())) data.put(pos.add(-area.x0(), -area.y0(), -area.z0()), tag);
        });
        List<NbtCompound> entities = new ArrayList<>();
        for (NbtCompound entity : document.entities()) {
            double[] pos = position(entity);
            if (!area.contains((int) Math.floor(pos[0]), (int) Math.floor(pos[1]), (int) Math.floor(pos[2]))) continue;
            entities.add(EntityData.move(entity, new BlockPos(-area.x0(), -area.y0(), -area.z0())));
        }
        return new SchematicDocument(cropped, document.offset().add(area.x0(), area.y0(), area.z0()), data, entities,
                document.author(), document.description());
    }

    /** Repeats the area. Empty places of it leave alone what is already there. Returns false when it would get too big. */
    boolean stack(Area area, Direction direction, int times) {
        BlockGrid old = grid();
        int dx = direction.getOffsetX() * area.width(), dy = direction.getOffsetY() * area.height(), dz = direction.getOffsetZ() * area.length();
        Area all = new Area(Math.min(0, area.x0() + dx * times), Math.min(0, area.y0() + dy * times), Math.min(0, area.z0() + dz * times),
                Math.max(old.width - 1, area.x1() + dx * times), Math.max(old.height - 1, area.y1() + dy * times),
                Math.max(old.length - 1, area.z1() + dz * times));
        if (all.volume() > BlockGrid.MAX_VOLUME) return false;
        SchematicDocument grown = part(all);
        for (int i = 1; i <= times; i++) {
            for (int y = area.y0(); y <= area.y1(); y++) {
                for (int z = area.z0(); z <= area.z1(); z++) {
                    for (int x = area.x0(); x <= area.x1(); x++) {
                        int index = old.index(x, y, z);
                        if (index == 0) continue;
                        BlockPos target = new BlockPos(x + dx * i - all.x0(), y + dy * i - all.y0(), z + dz * i - all.z0());
                        grown.grid().setIndex(target.getX(), target.getY(), target.getZ(), index);
                        NbtCompound data = document.blockEntities().get(new BlockPos(x, y, z));
                        if (data == null) grown.blockEntities().remove(target);
                        else grown.blockEntities().put(target, data);
                    }
                }
            }
        }
        replaceDocument(grown);
        return true;
    }

    /** Inserts an empty layer, or a copy of the layer, above the given one. */
    public boolean insertLayer(int layer, boolean copy) {
        BlockGrid old = grid();
        if ((long) old.width * (old.height + 1) * old.length > BlockGrid.MAX_VOLUME) return false;
        shiftLayers(new BlockGrid(old.width, old.height + 1, old.length), layer, 1, copy);
        return true;
    }

    /** Removes a layer and lowers everything above it. The last layer stays. */
    public boolean removeLayer(int layer) {
        BlockGrid old = grid();
        if (old.height == 1) return false;
        shiftLayers(new BlockGrid(old.width, old.height - 1, old.length), layer, -1, false);
        return true;
    }

    private void shiftLayers(BlockGrid changed, int layer, int shift, boolean copy) {
        BlockGrid old = grid();
        for (int y = 0; y < changed.height; y++) {
            int source;
            if (shift > 0) source = y <= layer ? y : y == layer + 1 ? (copy ? layer : -1) : y - 1;
            else source = y < layer ? y : y + 1;
            if (source < 0) continue;
            for (int z = 0; z < old.length; z++) {
                for (int x = 0; x < old.width; x++) changed.set(x, y, z, old.get(x, source, z));
            }
        }
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        document.blockEntities().forEach((pos, tag) -> {
            if (shift < 0 && pos.getY() == layer) return;
            data.put(pos.getY() > layer ? pos.up(shift) : pos, tag);
            if (copy && pos.getY() == layer) data.put(pos.up(), tag);
        });
        List<NbtCompound> entities = new ArrayList<>();
        for (NbtCompound entity : document.entities()) {
            double[] pos = position(entity);
            int y = (int) Math.floor(pos[1]);
            if (shift < 0 && y == layer) continue;
            NbtCompound result = moved(entity, new double[]{pos[0], y > layer ? pos[1] + shift : pos[1], pos[2]});
            Leashes.move(result, fence -> fence.getY() > layer ? fence.up(shift) : fence);
            entities.add(result);
        }
        replaceDocument(new SchematicDocument(changed, document.offset(), data, entities, document.author(), document.description()));
    }

    private void transform(BlockGrid changed, UnaryOperator<BlockState> turn, UnaryOperator<BlockPos> move,
                           UnaryOperator<double[]> moveExact, UnaryOperator<Float> turnYaw, UnaryOperator<Direction> turnFace) {
        BlockGrid old = grid();
        int[] mapping = new int[old.palette().size()];
        for (int i = 1; i < mapping.length; i++) mapping[i] = changed.indexOf(turn.apply(old.palette().get(i)));
        for (int y = 0; y < old.height; y++) {
            for (int z = 0; z < old.length; z++) {
                for (int x = 0; x < old.width; x++) {
                    int index = old.index(x, y, z);
                    if (index == 0) continue;
                    BlockPos target = move.apply(new BlockPos(x, y, z));
                    changed.setIndex(target.getX(), target.getY(), target.getZ(), mapping[index]);
                }
            }
        }
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        document.blockEntities().forEach((pos, tag) -> data.put(move.apply(pos), tag));
        List<NbtCompound> entities = new ArrayList<>();
        for (NbtCompound entity : document.entities()) {
            NbtCompound result = moved(entity, moveExact.apply(position(entity)));
            Leashes.move(result, move);
            Passengers.forAll(result, part -> turn(part, turnYaw));
            // Item frames and paintings store the side of the block they hang on.
            if (result.contains("Facing")) {
                Direction face = turnFace(turnFace, Direction.byIndex(result.getByte("Facing", (byte) 0)));
                result.put("Facing", NbtByte.of((byte) face.getIndex()));
            }
            if (result.contains("facing")) {
                Direction face = turnFace(turnFace, Direction.fromHorizontalQuarterTurns(result.getByte("facing", (byte) 0)));
                result.put("facing", NbtByte.of((byte) face.getHorizontalQuarterTurns()));
            }
            entities.add(result);
        }
        replaceDocument(new SchematicDocument(changed, document.offset(), data, entities, document.author(), document.description()));
    }

    private static void turn(NbtCompound entity, UnaryOperator<Float> turnYaw) {
        NbtList rotation = entity.getListOrEmpty("Rotation");
        if (rotation.size() != 2) return;
        NbtList turned = new NbtList();
        turned.add(NbtFloat.of(turnYaw.apply(rotation.getFloat(0, 0))));
        turned.add(NbtFloat.of(rotation.getFloat(1, 0)));
        entity.put("Rotation", turned);
    }

    private static Direction turnFace(UnaryOperator<Direction> turn, Direction face) {
        return face.getAxis().isVertical() ? face : turn.apply(face);
    }

    private static double[] position(NbtCompound entity) {
        NbtList pos = entity.getListOrEmpty("Pos");
        return new double[]{pos.getDouble(0, 0), pos.getDouble(1, 0), pos.getDouble(2, 0)};
    }

    private static NbtCompound moved(NbtCompound entity, double[] position) {
        NbtCompound result = entity.copy();
        NbtList pos = new NbtList();
        for (double value : position) pos.add(NbtDouble.of(value));
        result.put("Pos", pos);
        if (result.contains("block_pos")) {
            result.putIntArray("block_pos", new int[]{(int) Math.floor(position[0]), (int) Math.floor(position[1]),
                    (int) Math.floor(position[2])});
        }
        return result;
    }

    // ---- History ---------------------------------------------------------------------------------------------

    private void replaceDocument(SchematicDocument changed) {
        Whole step = new Whole(document, changed);
        document = changed;
        remember(step);
    }

    private void remember(Step step) {
        revision++;
        if (redo.contains(savedAt)) savedStepLost = true;
        redo.clear();
        undo.addLast(step);
        long weight = 0;
        for (Step remembered : undo) weight += remembered.weight();
        while (undo.size() > 1 && (undo.size() > MAX_STEPS || weight > MAX_REMEMBERED_BLOCKS)) {
            Step dropped = undo.removeFirst();
            weight -= dropped.weight();
            // The state on disk can no longer be reached by undoing.
            if (dropped == savedAt || savedAt == null) savedStepLost = true;
        }
    }

    /** What an undone or repeated step has touched: places as in {@link #place}, and new contents of chests and so on. */
    public record Touched(int[] cells, Set<BlockPos> data) {}

    /** The position that belongs to a cell of {@link Touched}. */
    public BlockPos place(int cell) {
        int layer = cell / grid().width;
        return new BlockPos(cell % grid().width, layer / grid().length, layer % grid().length);
    }

    /** Returns null when there was nothing to undo or when the whole schematic was replaced. */
    public Touched undo() {
        if (undo.isEmpty()) return null;
        Step step = undo.removeLast();
        redo.addLast(step);
        revision++;
        switch (step) {
            case Whole whole -> {
                document = whole.before();
                return null;
            }
            case Blocks blocks -> {
                apply(blocks.positions(), blocks.after(), blocks.before());
                swapData(blocks.addedData(), blocks.removedData());
                removeEntities(EntityData.byNumber(blocks.entities()).keySet());
                addEntities(blocks.removedEntities());
                tell(blocks);
                return touched(blocks);
            }
        }
    }

    /** Returns the same as {@link #undo}. */
    public Touched redo() {
        if (redo.isEmpty()) return null;
        Step step = redo.removeLast();
        undo.addLast(step);
        revision++;
        switch (step) {
            case Whole whole -> {
                document = whole.after();
                return null;
            }
            case Blocks blocks -> {
                apply(blocks.positions(), blocks.before(), blocks.after());
                swapData(blocks.removedData(), blocks.addedData());
                removeEntities(EntityData.byNumber(blocks.removedEntities()).keySet());
                addEntities(blocks.entities());
                tell(blocks);
                return touched(blocks);
            }
        }
    }

    /** Building together, somebody else may have brought them back already. */
    private void addEntities(List<NbtCompound> entities) {
        if (entities.isEmpty()) return;
        removeEntities(EntityData.byNumber(entities).keySet());
        document.entities().addAll(entities);
    }

    private static Touched touched(Blocks step) {
        Set<BlockPos> data = new HashSet<>(step.removedData().keySet());
        data.addAll(step.addedData().keySet());
        return new Touched(step.positions(), data);
    }

    /** Somebody else may have changed the same chest or sign since then. That stays as it is. */
    private void swapData(Map<BlockPos, NbtCompound> expected, Map<BlockPos, NbtCompound> next) {
        Map<BlockPos, NbtCompound> known = document.blockEntities();
        Set<BlockPos> places = new HashSet<>(expected.keySet());
        places.addAll(next.keySet());
        for (BlockPos pos : places) {
            if (shared != null && !Objects.equals(known.get(pos), expected.get(pos))) continue;
            NbtCompound value = next.get(pos);
            if (value == null) known.remove(pos);
            else known.put(pos, value);
        }
    }

    /** Somebody else may have built something else there since then. That stays as well. */
    private void apply(int[] positions, char[] expected, char[] values) {
        BlockGrid grid = grid();
        for (int i = 0; i < positions.length; i++) {
            int position = positions[i], layer = position / grid.width;
            int x = position % grid.width, y = layer / grid.length, z = layer % grid.length;
            if (shared == null || grid.index(x, y, z) == expected[i]) grid.setIndex(x, y, z, values[i]);
        }
    }
}
