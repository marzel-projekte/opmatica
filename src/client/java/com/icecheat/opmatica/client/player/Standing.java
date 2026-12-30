package com.icecheat.opmatica.client.player;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.EmptyBlockView;

import java.util.List;

/** Finds places inside a schematic where a player can stand. */
public final class Standing {
    private static final double HALF_WIDTH = 0.3, HEIGHT = 1.8;

    /** True when a person fits here and has something to stand on. */
    public static boolean canStand(BlockGrid grid, BlockPos feet) {
        if (!grid.contains(feet.getX(), Math.clamp(feet.getY(), 0, grid.height - 1), feet.getZ()) || feet.getY() < 0) return false;
        Box body = new Box(feet.getX() + 0.5 - HALF_WIDTH, feet.getY(), feet.getZ() + 0.5 - HALF_WIDTH,
                feet.getX() + 0.5 + HALF_WIDTH, feet.getY() + HEIGHT, feet.getZ() + 0.5 + HALF_WIDTH).contract(1e-6);
        return !touches(grid, body) && (feet.getY() == 0 || touches(grid, body.offset(0, -0.55, 0)));
    }

    /** The first place at or above a block where a person can stand, or null. */
    public static BlockPos findPlace(BlockGrid grid, int x, int y, int z) {
        for (int feet = y; feet <= Math.min(grid.height, y + 24); feet++) {
            BlockPos place = new BlockPos(x, feet, z);
            if (canStand(grid, place)) return place;
        }
        return null;
    }

    private static boolean touches(BlockGrid grid, Box body) {
        // Fences and walls reach half a block higher than their own space.
        BlockPos from = BlockPos.ofFloored(body.minX, body.minY - 1, body.minZ), to = BlockPos.ofFloored(body.maxX, body.maxY, body.maxZ);
        for (BlockPos pos : BlockPos.iterate(from, to)) {
            BlockState state = grid.get(pos.getX(), pos.getY(), pos.getZ());
            if (state == null) continue;
            for (Box box : shape(state)) {
                if (body.intersects(box.offset(pos))) return true;
            }
        }
        return false;
    }

    private static List<Box> shape(BlockState state) {
        try {
            return state.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN).getBoundingBoxes();
        } catch (RuntimeException e) {
            // Shapes of other mods may need a real world.
            return List.of(new Box(0, 0, 0, 1, 1, 1));
        }
    }

    private Standing() {}
}
