package com.icecheat.opmatica.mixin.client;

import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {
    @Accessor("worlds") Map<RegistryKey<World>, ServerWorld> opmatica$getWorlds();
    @Accessor("ticks") void opmatica$setTicks(int ticks);
}
