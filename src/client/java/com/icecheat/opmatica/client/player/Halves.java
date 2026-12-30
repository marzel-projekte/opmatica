package com.icecheat.opmatica.client.player;

import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.PistonHeadBlock;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;

/** Doors, beds and everything else that consists of two blocks. */
public final class Halves {
    /** True for a half whose other one is gone, so it must not stay alone. */
    public static boolean hasLostOther(BlockView world, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof PistonHeadBlock) return true;
        Direction other;
        if (state.contains(Properties.DOUBLE_BLOCK_HALF)) other = state.get(Properties.DOUBLE_BLOCK_HALF).getOppositeDirection();
        else if (state.getBlock() instanceof BedBlock) other = BedBlock.getOppositePartDirection(state);
        else return false;
        return !world.getBlockState(pos.offset(other)).isOf(state.getBlock());
    }

    private Halves() {}
}
