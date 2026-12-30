package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Keyboard;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.spongepowered.asm.mixin.Mixin;

/** While the player is inside a schematic, a menu of the server still gets its input as in the world of the server. */
@Mixin(Keyboard.class)
public abstract class KeyboardMixin {
    @WrapMethod(method = "onKey")
    private void opmatica$key(long window, int action, KeyInput input, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(window, action, input));
    }

    @WrapMethod(method = "onChar")
    private void opmatica$character(long window, CharInput input, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(window, input));
    }
}
