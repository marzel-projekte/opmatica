package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.living.LivingWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Inside a schematic, carpets, flowers and so on can be placed in the air. */
@Mixin(BlockItem.class)
public abstract class BlockItemMixin {
    @WrapOperation(method = "canPlace", at = @At(value = "INVOKE", target = "Lnet/minecraft/block/BlockState;canPlaceAt(Lnet/minecraft/world/WorldView;Lnet/minecraft/util/math/BlockPos;)Z"))
    private boolean opmatica$float(BlockState state, WorldView world, BlockPos pos, Operation<Boolean> original) {
        return world instanceof LivingWorld living && living.canFloat() || original.call(state, world, pos);
    }
}
