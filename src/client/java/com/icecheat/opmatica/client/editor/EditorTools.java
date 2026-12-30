package com.icecheat.opmatica.client.editor;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Scene.Area;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.AbstractPressurePlateBlock;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.CarpetBlock;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.RedstoneWireBlock;
import net.minecraft.block.SnowBlock;
import net.minecraft.state.property.Property;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.EmptyBlockView;

import java.util.BitSet;
import java.util.Map;
import java.util.function.Predicate;

/** Bigger changes of a schematic. Each one is a single step for undo. The numbers returned are changed blocks. */
public final class EditorTools {
    /** How the new block spreads: everywhere, on some places, or more and more towards the top. */
    public enum Spread { ALL, MIXED, GRADIENT }
    public enum Shape { WALLS, BOX, FRAME, SPHERE, CYLINDER, PYRAMID }
    /** The half that stays and is copied to the other side. */
    public enum Half { WEST, EAST, NORTH, SOUTH }

    /** The schematic would get too big. */
    public static final int TOO_BIG = -1;

    private final SchematicEditor editor;

    public EditorTools(SchematicEditor editor) { this.editor = editor; }

    // ---- Replace ---------------------------------------------------------------------------------------------

    /** @param to null removes the blocks */
    public static int count(BlockGrid grid, Area area, Block from, Block to, boolean variants) {
        boolean[] matches = new boolean[grid.palette().size()];
        Block[] targets = targets(grid, from, to, variants, matches);
        int count = 0;
        if (area.volume() == (long) grid.width * grid.height * grid.length) {
            int[] counts = grid.count();
            for (int i = 1; i < counts.length; i++) if (matches[i] && !grid.palette().get(i).isOf(targets[i])) count += counts[i];
            return count;
        }
        for (int y = area.y0(); y <= area.y1(); y++) {
            for (int z = area.z0(); z <= area.z1(); z++) {
                for (int x = area.x0(); x <= area.x1(); x++) {
                    int index = grid.index(x, y, z);
                    if (matches[index] && !grid.palette().get(index).isOf(targets[index])) count++;
                }
            }
        }
        return count;
    }

    private static Block[] targets(BlockGrid grid, Block from, Block to, boolean variants, boolean[] matches) {
        BlockFamily family = variants && to != null ? new BlockFamily(from, to) : null;
        Block[] targets = new Block[matches.length];
        for (int i = 1; i < matches.length; i++) {
            Block block = grid.palette().get(i).getBlock();
            targets[i] = family != null ? family.counterpart(block) : block == from ? to : null;
            matches[i] = targets[i] != null || block == from;
        }
        return targets;
    }

    /**
     * @param variants also exchanges stairs, slabs and so on of the same material
     * @param percent  share of the new block, only for {@link Spread#MIXED}
     */
    public int replace(Area area, Block from, BlockState to, boolean variants, Spread spread, int percent) {
        BlockGrid grid = editor.grid();
        boolean[] matches = new boolean[grid.palette().size()];
        Block[] targets = targets(grid, from, to == null ? null : to.getBlock(), variants, matches);
        int[] results = new int[matches.length];
        for (int i = 1; i < matches.length; i++) {
            if (targets[i] == null) continue;
            results[i] = grid.indexOf(keepProperties(grid.palette().get(i), targets[i] == to.getBlock() ? to : targets[i].getDefaultState()));
        }
        int bottom = area.y0(), top = area.y1();
        if (spread == Spread.GRADIENT) {
            // The gradient begins and ends where the blocks do.
            while (bottom < top && !contains(grid, area, bottom, matches)) bottom++;
            while (top > bottom && !contains(grid, area, top, matches)) top--;
        }
        int first = bottom, height = top - bottom + 1;
        return editor.change(area, (x, y, z, old) -> {
            if (old >= matches.length || !matches[old]) return old;
            double share = switch (spread) {
                case ALL -> 1;
                case MIXED -> percent / 100.0;
                case GRADIENT -> (y - first + 0.5) / height;
            };
            return share >= 1 || noise(x, y, z) < share ? results[old] : old;
        });
    }

    private static boolean contains(BlockGrid grid, Area area, int y, boolean[] matches) {
        for (int z = area.z0(); z <= area.z1(); z++) {
            for (int x = area.x0(); x <= area.x1(); x++) if (matches[grid.index(x, y, z)]) return true;
        }
        return false;
    }

    /** Evenly spread numbers from 0 to 1 that only depend on the place. */
    private static double noise(int x, int y, int z) {
        long hash = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        hash = (hash ^ hash >>> 32) * 0xD6E8FEB86659FD93L;
        hash = (hash ^ hash >>> 32) * 0xD6E8FEB86659FD93L;
        return (hash >>> 11) * 0x1.0p-53;
    }

    private static BlockState keepProperties(BlockState old, BlockState state) {
        for (Property<?> property : old.getProperties()) state = keep(old, state, property);
        return state;
    }

    private static <T extends Comparable<T>> BlockState keep(BlockState old, BlockState state, Property<T> property) {
        return state.contains(property) ? state.with(property, old.get(property)) : state;
    }

    // ---- Shapes ----------------------------------------------------------------------------------------------

    /** Builds a shape that fills the area. Other blocks inside of the area stay. */
    public int shape(Area area, Shape shape, boolean hollow, BlockState block) {
        int index = editor.grid().indexOf(block);
        return editor.change(area, (x, y, z, old) -> {
            int dx = x - area.x0(), dy = y - area.y0(), dz = z - area.z0();
            return isPart(area, shape, hollow, dx, dy, dz) ? index : old;
        });
    }

    private static boolean isPart(Area area, Shape shape, boolean hollow, int x, int y, int z) {
        boolean sideX = x == 0 || x == area.width() - 1, sideY = y == 0 || y == area.height() - 1, sideZ = z == 0 || z == area.length() - 1;
        return switch (shape) {
            case WALLS -> sideX || sideZ;
            case BOX -> sideX || sideY || sideZ;
            case FRAME -> (sideX ? 1 : 0) + (sideY ? 1 : 0) + (sideZ ? 1 : 0) >= 2;
            default -> isInside(area, shape, x, y, z) && !(hollow
                    && isInside(area, shape, x - 1, y, z) && isInside(area, shape, x + 1, y, z)
                    && isInside(area, shape, x, y, z - 1) && isInside(area, shape, x, y, z + 1)
                    // A hollow cylinder is a tube.
                    && (shape == Shape.CYLINDER || isInside(area, shape, x, y - 1, z) && isInside(area, shape, x, y + 1, z)));
        };
    }

    private static boolean isInside(Area area, Shape shape, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= area.width() || y >= area.height() || z >= area.length()) return false;
        if (shape == Shape.PYRAMID) return x >= y && z >= y && x < area.width() - y && z < area.length() - y;
        double dx = (2 * x + 1.0) / area.width() - 1, dz = (2 * z + 1.0) / area.length() - 1;
        double dy = shape == Shape.SPHERE ? (2 * y + 1.0) / area.height() - 1 : 0;
        return dx * dx + dy * dy + dz * dz <= 1;
    }

    // ---- Surfaces --------------------------------------------------------------------------------------------

    /**
     * Lays a block on everything that has a flat top.
     *
     * @param swap    changes the block at the surface instead of adding one
     * @param topmost only what can be seen from above, so rooms stay as they are
     */
    public int cover(Area area, BlockState block, boolean swap, boolean topmost) {
        BlockGrid grid = editor.grid();
        boolean[] flat = matching(grid, state -> state.isSideSolidFullSquare(EmptyBlockView.INSTANCE, BlockPos.ORIGIN, Direction.UP));
        Long2ObjectOpenHashMap<BlockState> changes = new Long2ObjectOpenHashMap<>();
        for (int z = area.z0(); z <= area.z1(); z++) {
            for (int x = area.x0(); x <= area.x1(); x++) {
                for (int y = area.y1(); y >= area.y0(); y--) {
                    int index = grid.index(x, y, z);
                    if (index == 0) continue;
                    if (flat[index] && grid.get(x, y + 1, z) == null && !grid.palette().get(index).isOf(block.getBlock())) {
                        changes.put(BlockPos.asLong(x, swap ? y : y + 1, z), block);
                    }
                    if (topmost) break;
                }
            }
        }
        return build(changes);
    }

    /** Puts a block below everything that would fall down or break without one. */
    public int support(Area area, BlockState block) {
        BlockGrid grid = editor.grid();
        boolean[] needy = matching(grid, state -> state.getBlock() instanceof FallingBlock || state.getBlock() instanceof CarpetBlock
                || state.getBlock() instanceof AbstractRailBlock || state.getBlock() instanceof AbstractPressurePlateBlock
                || state.getBlock() instanceof AbstractRedstoneGateBlock || state.getBlock() instanceof RedstoneWireBlock
                || state.getBlock() instanceof SnowBlock);
        Long2ObjectOpenHashMap<BlockState> changes = new Long2ObjectOpenHashMap<>();
        for (int y = area.y0(); y <= area.y1(); y++) {
            for (int z = area.z0(); z <= area.z1(); z++) {
                for (int x = area.x0(); x <= area.x1(); x++) {
                    if (needy[grid.index(x, y, z)] && grid.get(x, y - 1, z) == null) changes.put(BlockPos.asLong(x, y - 1, z), block);
                }
            }
        }
        return build(changes);
    }

    private int build(Long2ObjectOpenHashMap<BlockState> changes) {
        if (changes.isEmpty()) return 0;
        return editor.build(changes, Map.of()) ? changes.size() : TOO_BIG;
    }

    private static boolean[] matching(BlockGrid grid, Predicate<BlockState> test) {
        boolean[] matches = new boolean[grid.palette().size()];
        for (int i = 1; i < matches.length; i++) matches[i] = test.test(grid.palette().get(i));
        return matches;
    }

    /** Removes the full blocks that nobody can see. What is left has walls of the given thickness. */
    public int hollow(Area area, int thickness) {
        BlockGrid grid = editor.grid();
        boolean[] full = matching(grid, BlockState::isOpaqueFullCube);
        int row = grid.width, layer = grid.width * grid.length, cells = layer * grid.height;
        BitSet inside = new BitSet(cells);
        for (int y = 0, cell = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++, cell++) if (full[grid.index(x, y, z)]) inside.set(cell);
            }
        }
        for (int i = 0; i < thickness; i++) {
            BitSet previous = inside;
            inside = new BitSet(cells);
            for (int cell = previous.nextSetBit(0); cell >= 0; cell = previous.nextSetBit(cell + 1)) {
                int x = cell % row, z = cell % layer / row, y = cell / layer;
                if (x > 0 && z > 0 && y > 0 && x < grid.width - 1 && z < grid.length - 1 && y < grid.height - 1
                        && previous.get(cell - 1) && previous.get(cell + 1) && previous.get(cell - row) && previous.get(cell + row)
                        && previous.get(cell - layer) && previous.get(cell + layer)) inside.set(cell);
            }
        }
        BitSet unseen = inside;
        return editor.change(area, (x, y, z, old) -> unseen.get(y * layer + z * row + x) ? 0 : old);
    }

    // ---- Copies ----------------------------------------------------------------------------------------------

    /** Makes one half of the area the mirror image of the other one. */
    public int mirror(Area area, Half half) {
        BlockGrid grid = editor.grid();
        boolean alongX = half == Half.WEST || half == Half.EAST, low = half == Half.WEST || half == Half.NORTH;
        BlockMirror mirror = alongX ? BlockMirror.FRONT_BACK : BlockMirror.LEFT_RIGHT;
        int[] mirrored = new int[grid.palette().size()];
        for (int i = 1; i < mirrored.length; i++) mirrored[i] = grid.indexOf(grid.palette().get(i).mirror(mirror));
        int sum = alongX ? area.x0() + area.x1() : area.z0() + area.z1();
        return editor.change(area, (x, y, z, old) -> {
            int here = alongX ? x : z, there = sum - here;
            if (here == there || low == here < there) return old;
            return mirrored[alongX ? grid.index(there, y, z) : grid.index(x, y, there)];
        });
    }

    /** Repeats the area in one direction. The schematic grows as needed. */
    public int stack(Area area, Direction direction, int times) { return editor.stack(area, direction, times) ? times : TOO_BIG; }

    /** Cuts empty space off all sides. Returns false when there is none, or nothing but empty space. */
    public boolean trim() {
        BlockGrid grid = editor.grid();
        int x0 = grid.width, y0 = grid.height, z0 = grid.length, x1 = -1, y1 = -1, z1 = -1;
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++) {
                    if (grid.index(x, y, z) == 0) continue;
                    x0 = Math.min(x0, x);
                    x1 = Math.max(x1, x);
                    y0 = Math.min(y0, y);
                    y1 = y;
                    z0 = Math.min(z0, z);
                    z1 = Math.max(z1, z);
                }
            }
        }
        if (x1 < 0 || x1 - x0 + 1 == grid.width && y1 - y0 + 1 == grid.height && z1 - z0 + 1 == grid.length) return false;
        editor.crop(new Area(x0, y0, z0, x1, y1, z1));
        return true;
    }
}
