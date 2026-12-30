package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.world.ClientChunkManager;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The same as {@link ClientWorldMixin} for changes of the light. */
@Mixin(ClientChunkManager.class)
public abstract class ClientChunkManagerMixin {
    @Shadow @Final ClientWorld world;

    @WrapWithCondition(method = "onLightUpdate", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;scheduleChunkRender(III)V"))
    private boolean opmatica$render(WorldRenderer renderer, int x, int y, int z) { return !CreativeMode.isHidden(world); }
}
