package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    /** A menu of the server shows the player of the server, also while the player is inside a schematic. */
    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screen/Screen;renderWithTooltip(Lnet/minecraft/client/gui/DrawContext;IIF)V"))
    private void opmatica$renderScreen(Screen screen, DrawContext context, int mouseX, int mouseY, float delta, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(screen, context, mouseX, mouseY, delta));
    }
}
