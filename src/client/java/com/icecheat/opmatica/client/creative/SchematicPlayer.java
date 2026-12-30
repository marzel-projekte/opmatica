package com.icecheat.opmatica.client.creative;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.recipebook.ClientRecipeBook;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.stat.StatHandler;
import net.minecraft.util.PlayerInput;
import net.minecraft.world.GameMode;

/** The player inside a schematic, with a game mode of its own, whatever the server has chosen for the real one. */
final class SchematicPlayer extends ClientPlayerEntity {
    private GameMode gameMode = GameMode.CREATIVE;

    SchematicPlayer(MinecraftClient client, ClientWorld world, ClientPlayNetworkHandler network) {
        super(client, world, network, new StatHandler(), new ClientRecipeBook(), PlayerInput.DEFAULT, false);
    }

    @Override public GameMode getGameMode() { return gameMode; }
    void setGameMode(GameMode gameMode) { this.gameMode = gameMode; }

    @Override
    public void closeHandledScreen() {
        if (!CreativeMode.closeServerMenu()) super.closeHandledScreen();
    }

    /** Minecraft only starts gliding by itself. To end it is up to the server, which does not know this player. */
    @Override
    protected void tickGliding() {
        super.tickGliding();
        if (!canGlide()) stopGliding();
    }
}
