package com.icecheat.opmatica.client.worldedit;

import com.sk89q.worldedit.world.registry.BlockMaterial;
import net.minecraft.block.Block;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.BlockState;
import net.minecraft.block.piston.PistonBehavior;
import net.minecraft.util.Clearable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

/** Tells WorldEdit how a block behaves. */
@SuppressWarnings("deprecation")
record Material(BlockState state) implements BlockMaterial {
    @Override public boolean isAir() { return state.isAir(); }
    @Override public boolean isFullCube() { return Block.isShapeFullCube(state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)); }
    @Override public boolean isOpaque() { return state.isOpaque(); }
    @Override public boolean isPowerSource() { return state.emitsRedstonePower(); }
    @Override public boolean isLiquid() { return state.isLiquid(); }
    @Override public boolean isSolid() { return state.isSolid(); }
    @Override public float getHardness() { return state.getHardness(EmptyBlockView.INSTANCE, BlockPos.ORIGIN); }
    @Override public float getResistance() { return state.getBlock().getBlastResistance(); }
    @Override public float getSlipperiness() { return state.getBlock().getSlipperiness(); }
    @Override public int getLightValue() { return state.getLuminance(); }
    @Override public boolean isFragileWhenPushed() { return state.getPistonBehavior() == PistonBehavior.DESTROY; }
    @Override public boolean isUnpushable() { return state.getPistonBehavior() == PistonBehavior.BLOCK; }
    @Override public boolean isTicksRandomly() { return state.hasRandomTicks(); }
    @Override public boolean isMovementBlocker() { return state.blocksMovement(); }
    @Override public boolean isBurnable() { return state.isBurnable(); }
    @Override public boolean isToolRequired() { return state.isToolRequired(); }
    @Override public boolean isReplacedDuringPlacement() { return state.isReplaceable(); }
    @Override public boolean isTranslucent() { return !state.isOpaque(); }

    @Override
    public boolean hasContainer() {
        return state.getBlock() instanceof BlockEntityProvider provider && provider.createBlockEntity(BlockPos.ORIGIN, state) instanceof Clearable;
    }
}
