package com.icecheat.opmatica.client.living;

import com.mojang.authlib.GameProfile;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.recipe.RecipeEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

import java.util.Collection;

/** The player on the side of the living world. Nothing can hurt them, not even the emptiness below the schematic. */
final class LivingPlayer extends ServerPlayerEntity {
    LivingPlayer(LivingServer server, ServerWorld world, GameProfile profile, SyncedClientOptions options) {
        super(server, world, profile, options);
    }

    @Override public boolean isInvulnerableTo(ServerWorld world, DamageSource source) { return true; }

    /** Otherwise every new item would tell the player about its recipes. */
    @Override public int unlockRecipes(Collection<RecipeEntry<?>> recipes) { return 0; }
}
