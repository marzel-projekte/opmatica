package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.PacketApplyBatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    /** What the server sends belongs to the world of the server, also while the player is inside a schematic. */
    @WrapOperation(method = "render(Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketApplyBatcher;apply()V"))
    private void opmatica$applyPackets(PacketApplyBatcher batcher, Operation<Void> original) {
        CreativeMode.applyPackets(() -> original.call(batcher));
    }

    @WrapOperation(method = "tick()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Screen;tick()V"))
    private void opmatica$tickScreen(Screen screen, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(screen));
    }

    @WrapOperation(method = "onResolutionChanged()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Screen;resize(II)V"))
    private void opmatica$resizeScreen(Screen screen, int width, int height, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(screen, width, height));
    }
}
