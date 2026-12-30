package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.beta.BetaKey;
import com.icecheat.opmatica.client.easymarket.EasyPlaceMarket;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.gui.hud.InGameHud", remap = true)
public abstract class EasyPlaceFailMixin {

    @Inject(
            method = "setOverlayMessage",
            at = @At("HEAD"),
            remap = true
    )
    private void onSetOverlayMessage(Text message, boolean tinted, CallbackInfo ci) {

        if (!BetaKey.isActive() || !EasyPlaceMarket.isEnabled()) return;

        // Compare the translation key, because the visible text depends on the game language.
        if (message != null && message.getContent() instanceof TranslatableTextContent content
                && content.getKey().equals("litematica.message.easy_place_fail")) {

            EasyPlaceMarket.onEasyPlaceTick(MinecraftClient.getInstance());
        }
    }
}