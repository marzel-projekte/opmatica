package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.progress.WorldChanges;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * There can be two worlds, but only one is drawn, and a copied plot lies exactly where the real one is. Changes in the
 * other world would only draw the same place again. Changing to it draws everything anew.
 */
@Mixin(ClientWorld.class)
public abstract class ClientWorldMixin {
    @Inject(method = "handleBlockUpdate", at = @At("HEAD"), cancellable = true)
    private void opmatica$answer(BlockPos pos, BlockState state, int flags, CallbackInfo info) {
        if (SprayCanHandler.onServerBlock((ClientWorld) (Object) this, pos, state)) info.cancel();
    }

    private boolean opmatica$isShown() { return !CreativeMode.isHidden((ClientWorld) (Object) this); }

    @WrapWithCondition(method = "onChunkUnload(J)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;onChunkUnload(J)V"))
    private boolean opmatica$unload(WorldRenderer renderer, long section) { return opmatica$isShown(); }

    @WrapWithCondition(method = "updateListeners", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;updateBlock(Lnet/minecraft/world/BlockView;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;Lnet/minecraft/block/BlockState;I)V"))
    private boolean opmatica$update(WorldRenderer renderer, BlockView world, BlockPos pos, BlockState old, BlockState now, int flags) {
        WorldChanges.add(pos);
        return opmatica$isShown();
    }

    @WrapWithCondition(method = "scheduleBlockRerenderIfNeeded", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;scheduleBlockRerenderIfNeeded(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;Lnet/minecraft/block/BlockState;)V"))
    private boolean opmatica$rerender(WorldRenderer renderer, BlockPos pos, BlockState old, BlockState now) { return opmatica$isShown(); }

    @WrapWithCondition(method = "scheduleBlockRenders", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;scheduleChunkRenders3x3x3(III)V"))
    private boolean opmatica$renderAround(WorldRenderer renderer, int x, int y, int z) { return opmatica$isShown(); }

    @WrapWithCondition(method = "scheduleChunkRenders", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;scheduleChunkRenders(IIIIII)V"))
    private boolean opmatica$renderAll(WorldRenderer renderer, int x0, int y0, int z0, int x1, int y1, int z1) { return opmatica$isShown(); }

    @WrapWithCondition(method = "setBlockBreakingInfo", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;setBlockBreakingInfo(ILnet/minecraft/util/math/BlockPos;I)V"))
    private boolean opmatica$crack(WorldRenderer renderer, int entity, BlockPos pos, int progress) { return opmatica$isShown(); }
}
