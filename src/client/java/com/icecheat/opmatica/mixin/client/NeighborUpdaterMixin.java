package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.living.LivingWorld;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.block.NeighborUpdater;
import net.minecraft.world.block.WireOrientation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Inside a schematic, redstone can be switched off. */
@Mixin(NeighborUpdater.class)
public interface NeighborUpdaterMixin {
    @Inject(method = "tryNeighborUpdate", at = @At("HEAD"), cancellable = true)
    private static void opmatica$stayStill(World world, BlockState state, BlockPos pos, Block source, WireOrientation orientation, boolean notify, CallbackInfo info) {
        if (world instanceof LivingWorld living && !living.canReact(state, pos)) info.cancel();
    }
}
