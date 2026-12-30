package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.living.WorldRules.Switch;
import com.icecheat.opmatica.mixin.client.MinecraftServerAccessor;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.resource.v1.DataResourceStore;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.command.permission.PermissionPredicate;
import net.minecraft.datafixer.Schemas;
import net.minecraft.network.packet.s2c.play.WorldTimeUpdateS2CPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.SaveLoader;
import net.minecraft.server.ServerTask;
import net.minecraft.server.dedicated.management.listener.BlankManagementListener;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ApiServices;
import net.minecraft.util.SystemDetails;
import net.minecraft.util.Util;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.profiler.MultiValueDebugSampleLogImpl;
import net.minecraft.util.profiler.log.DebugSampleLog;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkLoadProgress;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.level.ServerWorldProperties;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.rule.GameRules;

import java.net.Proxy;
import java.util.NoSuchElementException;

/**
 * The part of Minecraft that lets a world live, for one schematic and one player. It has no thread and no network of its
 * own: the game calls {@link #advance} once per tick. It is never saved and nobody else can join.
 */
final class LivingServer extends MinecraftServer {
    private static final long NOON = 6000;
    /** How long making chunks may hold up the game in one tick. */
    private static final long CHUNK_NANOS = 8_000_000;

    private final DebugSampleLog samples = new MultiValueDebugSampleLogImpl(1);
    private final LivingWorld world;

    LivingServer(LivingData data, SaveLoader loader, LevelStorage.Session files, ApiServices services, GameProfile owner, int viewDistance, int simulationDistance) {
        super(Thread.currentThread(), files, data.packs(), loader, Proxy.NO_PROXY, Schemas.getFixer(), services, new NoProgress());
        setHostProfile(owner);
        PlayerManager players = new PlayerManager(this, getCombinedDynamicRegistries(), saveHandler, new BlankManagementListener()) {
            /** Nobody has to know that somebody has joined. */
            @Override public void broadcast(Text message, boolean overlay) {}
            /** The game never sees them, and collecting them takes long. */
            @Override public void sendCommandTree(ServerPlayerEntity player) {}
            @Override protected void savePlayerData(ServerPlayerEntity player) {}
        };
        setPlayerManager(players);
        players.setViewDistance(viewDistance);
        players.setSimulationDistance(simulationDistance);
        ServerWorldProperties properties = saveProperties.getMainWorldProperties();
        properties.setTimeOfDay(NOON);
        properties.setInitialized(true);
        world = new LivingWorld(this, Util.getMainWorkerExecutor(), files, properties, getRegistryManager().getOrThrow(RegistryKeys.DIMENSION).get(DimensionOptions.OVERWORLD));
        ((MinecraftServerAccessor) (Object) this).opmatica$getWorlds().put(World.OVERWORLD, world);
        players.setMainWorld(world);
        applyRules();
    }

    LivingWorld world() { return world; }

    /** Call it after the player has changed the {@link WorldRules}. */
    void applyRules() {
        GameRules rules = world.getGameRules();
        boolean nature = WorldRules.has(Switch.NATURE), spawning = WorldRules.has(Switch.SPAWNING);
        rules.setValue(GameRules.ADVANCE_TIME, false, this);
        rules.setValue(GameRules.ADVANCE_WEATHER, false, this);
        rules.setValue(GameRules.RANDOM_TICK_SPEED, nature ? 3 : 0, this);
        rules.setValue(GameRules.SPREAD_VINES, nature, this);
        rules.setValue(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, WorldRules.has(Switch.FIRE) ? 128 : 0, this);
        rules.setValue(GameRules.DO_MOB_SPAWNING, spawning, this);
        rules.setValue(GameRules.SPAWN_MONSTERS, spawning, this);
        rules.setValue(GameRules.SPAWNER_BLOCKS_WORK, spawning || WorldRules.has(Switch.MOBS), this);
    }

    /** One tick. */
    void advance() {
        MinecraftServerAccessor self = (MinecraftServerAccessor) (Object) this;
        self.opmatica$setTicks(getTicks() + 1);
        getTickManager().step();
        while (runTask()) Thread.onSpinWait();
        if (getTicks() % 20 == 0) getPlayerManager().sendToAll(new WorldTimeUpdateS2CPacket(world.getTime(), world.getTimeOfDay(), false));
        long begin = System.nanoTime();
        world.tick(() -> System.nanoTime() - begin < CHUNK_NANOS);
        for (ServerPlayerEntity player : getPlayerManager().getPlayerList()) {
            // Minecraft would stop the game until the chunk of the player is there.
            if (world.hasChunk(player)) player.networkHandler.tick();
            player.networkHandler.chunkDataSender.sendChunkBatches(player);
        }
        makeChunks(CHUNK_NANOS);
    }

    /** Other threads make the chunks, but between two steps they need this one. */
    void makeChunks(long nanos) {
        long begin = System.nanoTime();
        while (System.nanoTime() - begin < nanos && world.getChunkManager().executeQueuedTasks()) Thread.onSpinWait();
    }

    /** Fabric adds this to every server for the data of other mods, but here is only the data of Minecraft. */
    @Override
    public <T> T getOrThrow(DataResourceStore.Key<T> key) { throw new NoSuchElementException("A schematic has no data of other mods"); }

    @Override protected boolean canExecute(ServerTask task) { return true; }

    @Override protected boolean setupServer() { return true; }
    @Override public LeveledPermissionPredicate getOpPermissionLevel() { return LeveledPermissionPredicate.OWNERS; }
    @Override public PermissionPredicate getFunctionPermissions() { return LeveledPermissionPredicate.OWNERS; }
    @Override public LeveledPermissionPredicate getPermissionLevel(PlayerConfigEntry player) { return LeveledPermissionPredicate.OWNERS; }
    @Override public boolean isHost(PlayerConfigEntry player) { return true; }
    @Override public boolean isDedicated() { return false; }
    @Override public boolean isRemote() { return false; }
    @Override public boolean isUsingNativeTransport() { return false; }
    @Override public boolean shouldBroadcastRconToOps() { return false; }
    @Override public boolean shouldBroadcastConsoleToOps() { return false; }
    @Override public int getMaxPlayerCount() { return 1; }
    @Override public int getRateLimit() { return 0; }
    @Override protected DebugSampleLog getDebugSampleLog() { return samples; }
    @Override public boolean shouldPushTickTimeLog() { return false; }
    @Override public SystemDetails addExtraSystemDetails(SystemDetails details) { return details; }

    private static final class NoProgress implements ChunkLoadProgress {
        @Override public void init(Stage stage, int chunks) {}
        @Override public void progress(Stage stage, int full, int total) {}
        @Override public void finish(Stage stage) {}
        @Override public void initSpawnPos(RegistryKey<World> world, ChunkPos chunk) {}
    }
}
