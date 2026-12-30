package com.icecheat.opmatica.mixin.client;

import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientPlayNetworkHandler.class)
public interface ClientPlayNetworkHandlerAccessor {
    @Accessor("world")
    void opmatica$setWorld(ClientWorld world);

    @Accessor("worldProperties")
    void opmatica$setWorldProperties(ClientWorld.Properties properties);
}
