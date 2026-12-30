package com.icecheat.opmatica.client.progress;

import com.icecheat.opmatica.client.progress.BuildProgress.Part;
import com.icecheat.opmatica.client.progress.BuildProgress.Wanted;
import fi.dy.masa.malilib.util.LayerRange;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.debug.gizmo.GizmoDrawer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What is open or wrong in 16 x 16 x 16 blocks of the world. */
final class OpenSection {
    private static final int SIZE = 16, BLOCKS = SIZE * SIZE * SIZE;
    /** From the middle to a corner, with room for blocks that stick out. */
    static final double RADIUS = SIZE * 0.87 + 1;
    private static final Box FULL = new Box(0, 0, 0, 1, 1, 1);

    /** Neighbouring places of the same kind, drawn as one box. */
    static final class Glow {
        private static final int OPEN_FILL = 0x503DF07C, OPEN_EDGE = 0xFF8CFFB0, WRONG_FILL = 0x70FF2038, WRONG_EDGE = 0xFFFF5A66;
        /** Keeps the box apart from the faces of the blocks. */
        private static final double GAP = 0.004;
        private static final float EDGE_WIDTH = 2;

        final Vec3d center;
        final double radius;
        private final Box box;
        private final Vec3d[] corners = new Vec3d[8];
        private final int fill, edge;
        /** Sides with something else behind them than more places of the same kind. The others would only show seams. */
        private final boolean west, east, below, above, north, south;

        Glow(Box box, boolean wrong, boolean west, boolean east, boolean below, boolean above, boolean north, boolean south) {
            this.west = west;
            this.east = east;
            this.below = below;
            this.above = above;
            this.north = north;
            this.south = south;
            this.box = box.expand(GAP);
            center = this.box.getCenter();
            radius = center.distanceTo(this.box.getMinPos());
            for (int i = 0; i < corners.length; i++) {
                corners[i] = new Vec3d((i & 1) == 0 ? this.box.minX : this.box.maxX, (i & 2) == 0 ? this.box.minY : this.box.maxY, (i & 4) == 0 ? this.box.minZ : this.box.maxZ);
            }
            fill = wrong ? WRONG_FILL : OPEN_FILL;
            edge = wrong ? WRONG_EDGE : OPEN_EDGE;
        }

        /** Only the sides that can be seen, at most three of six. */
        void draw(GizmoDrawer drawer, Vec3d eye, boolean edges) {
            boolean west = this.west && eye.x < box.minX, east = this.east && eye.x > box.maxX, below = this.below && eye.y < box.minY,
                    above = this.above && eye.y > box.maxY, north = this.north && eye.z < box.minZ, south = this.south && eye.z > box.maxZ;
            if (west) side(drawer, 0, 4, 6, 2);
            if (east) side(drawer, 1, 3, 7, 5);
            if (below) side(drawer, 0, 1, 5, 4);
            if (above) side(drawer, 2, 6, 7, 3);
            if (north) side(drawer, 0, 2, 3, 1);
            if (south) side(drawer, 4, 5, 7, 6);
            if (!edges) return;
            line(drawer, below || north, 0, 1);
            line(drawer, above || north, 2, 3);
            line(drawer, below || south, 4, 5);
            line(drawer, above || south, 6, 7);
            line(drawer, west || north, 0, 2);
            line(drawer, east || north, 1, 3);
            line(drawer, west || south, 4, 6);
            line(drawer, east || south, 5, 7);
            line(drawer, west || below, 0, 4);
            line(drawer, east || below, 1, 5);
            line(drawer, west || above, 2, 6);
            line(drawer, east || above, 3, 7);
        }

        private void side(GizmoDrawer drawer, int a, int b, int c, int d) { drawer.addQuad(corners[a], corners[b], corners[c], corners[d], fill); }

        private void line(GizmoDrawer drawer, boolean visible, int from, int to) {
            if (visible) drawer.addLine(corners[from], corners[to], edge, EDGE_WIDTH);
        }
    }

    /** Places with the same id can become one box. */
    private record Kind(Box box, boolean wrong) {}

    final int x, y, z;
    final Vec3d center;
    /** Position inside the section of every block that belongs here, in the order x, z, y. Null until it was read. */
    private short[] places;
    private Wanted[] wanted;
    /** What was there at the last look, null in chunks that are not loaded. */
    private BlockState[] actual;
    /** What still has to be put there, or null when nothing fits: it is built, blocked or unknown. */
    private List<ItemStack>[] needs;
    private boolean[] wrong;
    private boolean outdated;
    /** Whether the blocks have to be compared with the world. */
    boolean changed = true;
    private List<Glow> glows = List.of();

    OpenSection(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
        center = new Vec3d(x + 0.5, y + 0.5, z + 0.5).multiply(SIZE);
    }

    int distance(BlockPos pos) { return distance(x, y, z, pos); }

    /** Squared distance from the nearest block of a section. */
    static int distance(int x, int y, int z, BlockPos pos) {
        int dx = distance(x, pos.getX()), dy = distance(y, pos.getY()), dz = distance(z, pos.getZ());
        return dx * dx + dy * dy + dz * dz;
    }

    private static int distance(int section, int block) { return Math.max(0, Math.max(section * SIZE - block, block - section * SIZE - SIZE + 1)); }

    boolean isRead() { return places != null; }
    /** True when the picture no longer fits. */
    boolean isOutdated() { return outdated; }
    List<Glow> glows() { return glows; }

    void redraw() { outdated = isRead(); }

    /** The light for the last block in the hand must not stay for the next one. */
    void forgetPlaces() {
        redraw();
        if (glows.stream().anyMatch(glow -> glow.fill == Glow.OPEN_FILL)) glows = glows.stream().filter(glow -> glow.fill != Glow.OPEN_FILL).toList();
    }

    /** Looks up which blocks the schematic wants here. */
    @SuppressWarnings("unchecked")
    void read(List<Part> parts) {
        Wanted[] all = new Wanted[BLOCKS];
        int count = 0;
        for (Part part : parts) {
            BlockPos end = part.end();
            int minX = from(x, part.start.getX(), end.getX()), maxX = to(x, part.start.getX(), end.getX());
            int minY = from(y, part.start.getY(), end.getY()), maxY = to(y, part.start.getY(), end.getY());
            int minZ = from(z, part.start.getZ(), end.getZ()), maxZ = to(z, part.start.getZ(), end.getZ());
            for (int by = minY; by <= maxY; by++) {
                for (int bz = minZ; bz <= maxZ; bz++) {
                    for (int bx = minX; bx <= maxX; bx++) {
                        Wanted block = part.at(bx, by, bz);
                        if (block.state == null) continue;
                        int place = (by & 15) << 8 | (bz & 15) << 4 | bx & 15;
                        if (all[place] == null) count++;
                        all[place] = block;
                    }
                }
            }
        }
        places = new short[count];
        wanted = new Wanted[count];
        actual = new BlockState[count];
        needs = new List[count];
        wrong = new boolean[count];
        for (int place = 0, i = 0; i < count; place++) {
            if (all[place] == null) continue;
            places[i] = (short) place;
            wanted[i++] = all[place];
        }
    }

    private static int from(int section, int a, int b) { return Math.max(section * SIZE, Math.min(a, b)); }
    private static int to(int section, int a, int b) { return Math.min(section * SIZE + SIZE - 1, Math.max(a, b)); }

    /** Compares with the world. Returns whether something has changed since the last time. */
    boolean check(ClientWorld world) {
        if (places.length == 0) return false;
        WorldChunk chunk = world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
        int index = y - world.getBottomSectionCoord();
        ChunkSection section = chunk == null || index < 0 || index >= chunk.getSectionArray().length ? null : chunk.getSection(index);
        boolean changed = false;
        for (int i = 0; i < places.length; i++) {
            int place = places[i];
            BlockState now = section == null ? null : section.getBlockState(place & 15, place >> 8, place >> 4 & 15);
            if (now == actual[i]) continue;
            actual[i] = now;
            changed = true;
            needs[i] = null;
            wrong[i] = false;
            if (now == null || BlockMatch.matches(wanted[i].state, now)) continue;
            List<ItemStack> rest = BuildProgress.rest(wanted[i], now);
            if (rest != null) needs[i] = rest;
            else if (now.isReplaceable()) needs[i] = wanted[i].items;
            else wrong[i] = true;
        }
        if (changed) outdated = true;
        return changed;
    }

    /** Finds out what lights up for this item. */
    void draw(ClientWorld world, Item held, LayerRange layers) {
        outdated = false;
        byte[] ids = null;
        List<Kind> kinds = new ArrayList<>();
        kinds.add(null);
        List<ItemStack> lastNeed = null;
        boolean lastFits = false;
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int i = 0; i < places.length; i++) {
            if (!wrong[i]) {
                if (needs[i] == null) continue;
                // Mostly the same block as before.
                if (needs[i] != lastNeed) {
                    lastNeed = needs[i];
                    lastFits = needs[i].stream().anyMatch(stack -> stack.isOf(held));
                }
                if (!lastFits) continue;
            }
            int place = places[i];
            pos.set(x * SIZE + (place & 15), y * SIZE + (place >> 8), z * SIZE + (place >> 4 & 15));
            if (!layers.isPositionWithinRange(pos.getX(), pos.getY(), pos.getZ())) continue;
            Kind kind = new Kind(box(wrong[i] ? actual[i] : wanted[i].state, world, pos), wrong[i]);
            int id = kinds.indexOf(kind);
            if (id < 0) {
                // More different shapes than that in one section do not need to fit exactly.
                if (kinds.size() > Byte.MAX_VALUE - 2) kind = new Kind(FULL, wrong[i]);
                id = kinds.indexOf(kind);
                if (id < 0) {
                    id = kinds.size();
                    kinds.add(kind);
                }
            }
            if (ids == null) ids = new byte[BLOCKS];
            ids[place] = (byte) id;
        }
        glows = ids == null ? List.of() : merge(ids, kinds);
    }

    private static Box box(BlockState state, ClientWorld world, BlockPos pos) {
        if (state.isOf(Blocks.WATER) || state.isOf(Blocks.LAVA) || state.isFullCube(world, pos)) return FULL;
        VoxelShape shape = state.getOutlineShape(world, pos);
        return shape.isEmpty() ? FULL : shape.getBoundingBox();
    }

    /** One box for as many neighbours as possible. */
    private List<Glow> merge(byte[] ids, List<Kind> kinds) {
        List<Glow> merged = new ArrayList<>();
        // Boxes that are done disappear from the ids, but their neighbours still have to know them.
        byte[] all = ids.clone();
        for (int start = 0; start < BLOCKS; start++) {
            byte id = ids[start];
            if (id == 0) continue;
            Box box = kinds.get(id).box;
            int left = start & 15, back = start >> 4 & 15, bottom = start >> 8;
            int width = 1, length = 1, height = 1;
            if (box.minX == 0 && box.maxX == 1) while (left + width < SIZE && ids[start + width] == id) width++;
            if (box.minZ == 0 && box.maxZ == 1) while (back + length < SIZE && isFilled(ids, start + (length << 4), width, 1, id)) length++;
            if (box.minY == 0 && box.maxY == 1) while (bottom + height < SIZE && isFilled(ids, start + (height << 8), width, length, id)) height++;
            for (int h = 0; h < height; h++) for (int l = 0; l < length; l++) Arrays.fill(ids, start + (h << 8) + (l << 4), start + (h << 8) + (l << 4) + width, (byte) 0);
            double cornerX = x * SIZE + left, cornerY = y * SIZE + bottom, cornerZ = z * SIZE + back;
            merged.add(new Glow(new Box(cornerX + box.minX, cornerY + box.minY, cornerZ + box.minZ,
                    cornerX + width - 1 + box.maxX, cornerY + height - 1 + box.maxY, cornerZ + length - 1 + box.maxZ), kinds.get(id).wrong,
                    left == 0 || box.minX > 0 || !isFilled(all, start - 1, 1, length, height, id),
                    left + width == SIZE || box.maxX < 1 || !isFilled(all, start + width, 1, length, height, id),
                    bottom == 0 || box.minY > 0 || !isFilled(all, start - (1 << 8), width, length, id),
                    bottom + height == SIZE || box.maxY < 1 || !isFilled(all, start + (height << 8), width, length, id),
                    back == 0 || box.minZ > 0 || !isFilled(all, start - (1 << 4), width, 1, height, id),
                    back + length == SIZE || box.maxZ < 1 || !isFilled(all, start + (length << 4), width, 1, height, id)));
        }
        return merged;
    }

    private static boolean isFilled(byte[] ids, int start, int width, int length, int height, byte id) {
        for (int h = 0; h < height; h++) if (!isFilled(ids, start + (h << 8), width, length, id)) return false;
        return true;
    }

    private static boolean isFilled(byte[] ids, int start, int width, int length, byte id) {
        for (int l = 0; l < length; l++) for (int i = start + (l << 4); i < start + (l << 4) + width; i++) if (ids[i] != id) return false;
        return true;
    }
}
