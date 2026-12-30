package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Inside a copied plot the coordinates are the same as on the server, so Litematica would show and place its
 * schematics there as well. It has no event for that, and changing the settings themselves could end up in its file.
 */
@Mixin(value = ConfigBoolean.class, remap = false)
public abstract class ConfigBooleanMixin {
    @ModifyReturnValue(method = "getBooleanValue", at = @At("RETURN"), require = 0)
    private boolean opmatica$offInsideSchematic(boolean value) {
        return value && !CreativeMode.turnsOff((ConfigBoolean) (Object) this);
    }
}
