package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.beta.BetaKey;
import com.icecheat.opmatica.client.hud.HudCards;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public abstract class ScreenMixin {
    /** ScreenEvents.afterRender comes after the tooltips, the cards have to be above the slots but below the tooltips. */
    @Inject(method = "renderWithTooltip", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/DrawContext;drawDeferredElements()V"))
    private void opmatica$renderCards(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo info) {
        if (BetaKey.isActive()) HudCards.renderOver((Screen) (Object) this, context);
    }
}
