package com.icecheat.opmatica.mixin.client;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.spongepowered.asm.mixin.Mixin;

/** While the player is inside a schematic, a menu of the server still gets its input as in the world of the server. */
@Mixin(Mouse.class)
public abstract class MouseMixin {
    @WrapMethod(method = "onMouseButton")
    private void opmatica$button(long window, MouseInput input, int action, Operation<Void> original) {
        CreativeMode.forScreen(() -> original.call(window, input, action));
    }

    @WrapMethod(method = "onMouseScroll")
    private void opmatica$scroll(long window, double horizontal, double vertical, Operation<Void> original) {
        if (!CreativeMode.scroll(vertical)) CreativeMode.forScreen(() -> original.call(window, horizontal, vertical));
    }

    @WrapMethod(method = "tick")
    private void opmatica$move(Operation<Void> original) {
        CreativeMode.forScreen(original::call);
    }
}
