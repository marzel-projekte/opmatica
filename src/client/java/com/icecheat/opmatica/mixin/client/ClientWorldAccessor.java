package com.icecheat.opmatica.mixin.client;

import net.minecraft.client.network.PendingUpdateManager;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Remembers which blocks the player has changed before the server has answered. */
@Mixin(ClientWorld.class)
public interface ClientWorldAccessor {
    @Accessor("pendingUpdateManager")
    PendingUpdateManager opmatica$getPendingUpdateManager();
}
