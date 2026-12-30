package com.icecheat.opmatica.mixin.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftClient.class)
public interface MinecraftClientAccessor {
    /** Unlike {@link MinecraftClient#setCameraEntity} this does not touch the picture. */
    @Accessor("cameraEntity")
    void opmatica$setCameraEntity(Entity entity);
}
