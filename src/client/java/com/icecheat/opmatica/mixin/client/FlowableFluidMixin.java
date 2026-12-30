package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.living.LivingWorld;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.BlockState;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.fluid.Fluid;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Inside a schematic, water only washes blocks away when the player wants it to. */
@Mixin(FlowableFluid.class)
public abstract class FlowableFluidMixin {
    @ModifyReturnValue(method = "canFillWithFluid", at = @At("RETURN"))
    private static boolean opmatica$keepBlocks(boolean original, BlockView world, BlockPos pos, BlockState state, Fluid fluid) {
        return original && (!(world instanceof LivingWorld living) || living.canWashAway(state));
    }
}
