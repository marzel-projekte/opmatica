package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.mixin.client.ClientPlayNetworkHandlerAccessor;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientCommandSource;
import net.minecraft.client.network.ClientConnectionState;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.session.telemetry.TelemetrySender;
import net.minecraft.client.session.telemetry.WorldSession;
import net.minecraft.client.world.ClientChunkLoadProgress;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.Packet;
import net.minecraft.registry.DynamicRegistryManager;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

/** Minecraft's own packet handler for the world of a schematic. Chat, commands and the player list stay those of the server. */
final class SchematicNetwork extends ClientPlayNetworkHandler {
    private final ClientPlayNetworkHandler server;
    private final MinecraftClient client;
    /** Commands that work inside the schematic and never reach the server, by their first word. */
    private final Map<String, Own> ownCommands = new HashMap<>();
    /** The commands of the server together with the own ones. */
    private CommandDispatcher<ClientCommandSource> merged;
    private CommandDispatcher<ClientCommandSource> mergedFrom;

    private record Own(Consumer<String> runner, Function<SuggestionsBuilder, Suggestions> suggester) {}

    /** @param registries what the world of the schematic consists of. It can be another one than that of the server. */
    SchematicNetwork(MinecraftClient client, ClientPlayNetworkHandler server, DynamicRegistryManager.Immutable registries, Consumer<Packet<?>> receiver) {
        super(client, new SchematicConnection(receiver), new ClientConnectionState(new ClientChunkLoadProgress(), server.getProfile(),
                new WorldSession(TelemetrySender.NOOP, false, null, null), registries, server.getEnabledFeatures(),
                server.getBrand(), server.getServerInfo(), null, Map.of(), null, Map.of(), server.getServerLinks(), Map.of(), true));
        this.server = server;
        this.client = client;
    }

    void addCommands(Set<String> commands, Consumer<String> runner, Function<SuggestionsBuilder, Suggestions> suggester) {
        Own own = new Own(runner, suggester);
        for (String command : commands) ownCommands.put(command, own);
    }

    private boolean runOwn(String command) {
        Own own = ownCommands.get(command.split(" ", 2)[0]);
        if (own == null) return false;
        own.runner().accept(command);
        return true;
    }

    private CommandDispatcher<ClientCommandSource> merge(CommandDispatcher<ClientCommandSource> dispatcher) {
        // The server can send other commands at any time.
        if (mergedFrom == dispatcher) return merged;
        CommandDispatcher<ClientCommandSource> result = new CommandDispatcher<>();
        dispatcher.getRoot().getChildren().stream().filter(node -> !ownCommands.containsKey(node.getName())).forEach(result.getRoot()::addChild);
        ownCommands.forEach((name, own) -> result.register(LiteralArgumentBuilder.<ClientCommandSource>literal(name).executes(context -> 0)
                    .then(RequiredArgumentBuilder.<ClientCommandSource, String>argument("args", StringArgumentType.greedyString())
                            .suggests((context, builder) -> CompletableFuture.completedFuture(own.suggester().apply(builder))).executes(context -> 0))));
        mergedFrom = dispatcher;
        return merged = result;
    }

    void setWorld(ClientWorld world) {
        ClientPlayNetworkHandlerAccessor self = (ClientPlayNetworkHandlerAccessor) (Object) this;
        self.opmatica$setWorld(world);
        self.opmatica$setWorldProperties(world.getLevelProperties());
    }

    /**
     * Minecraft only fills the search of the creative inventory when it changes the tabs, and it does so when somebody opens
     * the inventory and they do not fit. Every handler has its own search, so those that fit already are filled here.
     */
    static void fillSearch(ClientPlayNetworkHandler... handlers) {
        List<ItemStack> stacks = List.copyOf(ItemGroups.getSearchGroup().getDisplayStacks());
        for (ClientPlayNetworkHandler handler : handlers) {
            handler.getSearchManager().addItemTooltipReloader(handler.getRegistryManager(), stacks);
            handler.getSearchManager().addItemTagReloader(stacks);
        }
    }

    @Override public boolean isLoaded() { return true; }

    @Override public void sendChatMessage(String content) { server.sendChatMessage(content); }
    
    @Override
    public void sendChatCommand(String command) {
        if (!runOwn(command)) server.sendChatCommand(command);
    }

    @Override
    public void runClickEventCommand(String command, Screen afterActionScreen) {
        if (runOwn(command)) client.setScreen(afterActionScreen);
        else server.runClickEventCommand(command, afterActionScreen);
    }

    // The other constructor values are not set yet while Minecraft's constructor runs.
    @Override public CommandDispatcher<ClientCommandSource> getCommandDispatcher() { return server == null ? super.getCommandDispatcher() : merge(server.getCommandDispatcher()); }
    @Override public ClientCommandSource getCommandSource() { return server == null ? super.getCommandSource() : server.getCommandSource(); }
    @Override public Collection<PlayerListEntry> getListedPlayerListEntries() { return server.getListedPlayerListEntries(); }
    @Override public Collection<PlayerListEntry> getPlayerList() { return server.getPlayerList(); }
    @Override public PlayerListEntry getPlayerListEntry(UUID uuid) { return server.getPlayerListEntry(uuid); }
    @Override public PlayerListEntry getPlayerListEntry(String profileName) { return server.getPlayerListEntry(profileName); }
}
