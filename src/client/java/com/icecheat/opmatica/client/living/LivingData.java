package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.cache.ClassLoading;
import com.mojang.serialization.Lifecycle;
import net.minecraft.advancement.PlayerAdvancementTracker;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.entity.boss.dragon.EnderDragonFight;
import net.minecraft.registry.CombinedDynamicRegistries;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.MutableRegistry;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryLoader;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.ServerDynamicRegistryType;
import net.minecraft.registry.SimpleRegistry;
import net.minecraft.registry.entry.RegistryEntryInfo;
import net.minecraft.registry.tag.TagGroupLoader;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.resource.LifecycledResourceManager;
import net.minecraft.resource.LifecycledResourceManagerImpl;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.resource.ResourceType;
import net.minecraft.resource.VanillaDataPackProvider;
import net.minecraft.resource.featuretoggle.FeatureFlags;
import net.minecraft.resource.featuretoggle.FeatureSet;
import net.minecraft.server.DataPackContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.SaveLoader;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.debug.SubscriberTracker;
import net.minecraft.server.network.EntityTrackerEntry;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ChunkLevelManager;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.server.world.ServerLightingProvider;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StructureTemplateManager;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.chunk.ChunkGenerating;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.dimension.DimensionTypes;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.level.LevelInfo;
import net.minecraft.world.level.LevelProperties;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.rule.GameRules;
import net.minecraft.world.storage.StorageIoWorker;
import net.minecraft.world.tick.WorldTickScheduler;
import net.minecraft.world.timer.Timer;

import java.lang.invoke.MethodHandles;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

/**
 * Minecraft's own data for a world: recipes, loot, biomes and so on. Loading it takes a moment, so it happens on other
 * threads and only once.
 */
public final class LivingData {
    private static final FeatureSet FEATURES = FeatureFlags.DEFAULT_ENABLED_FEATURES;
    private static CompletableFuture<LivingData> loading;

    private final ResourcePackManager packs;
    private final LifecycledResourceManager resources;
    private final CombinedDynamicRegistries<ServerDynamicRegistryType> registries;
    private final DataPackContents contents;

    private LivingData(ResourcePackManager packs, LifecycledResourceManager resources, CombinedDynamicRegistries<ServerDynamicRegistryType> registries,
                       DataPackContents contents) {
        this.packs = packs;
        this.resources = resources;
        this.registries = registries;
        this.contents = contents;
    }

    /**
     * Begins to load it, or returns what is already there. After a failed attempt it does so until {@link #forget}.
     *
     * @param cache a folder for files that are only needed while a world lives
     * @param files for work that waits. In the other one it could wait for itself.
     */
    public static synchronized CompletableFuture<LivingData> load(Executor worker, Path cache, Executor files) {
        if (loading == null) {
            loading = CompletableFuture.supplyAsync(() -> read(worker), worker).thenCompose(future -> future)
                    .thenCombine(CompletableFuture.runAsync(LivingData::loadClasses, worker), (data, ignored) -> data)
                    .thenApplyAsync(data -> {
                        Living.rehearse(data, cache, files);
                        return data;
                    }, files);
        }
        return loading;
    }

    /** The first living world needs many classes. Loading them would hold up the game when the player enters it. */
    private static void loadClasses() {
        for (Class<?> needed : List.of(LivingServer.class, LivingWorld.class, LivingPlayer.class, LivingConnection.class, PlayerManager.class,
                ServerPlayNetworkHandler.class, ServerPlayerInteractionManager.class, ServerChunkManager.class, ServerChunkLoadingManager.class,
                ServerLightingProvider.class, ServerEntityManager.class, ChunkGenerating.class)) {
            try {
                MethodHandles.lookup().ensureInitialized(needed);
            } catch (IllegalAccessException | LinkageError e) {
                // It is loaded again when it is needed, and then the problem shows up in the log.
            }
        }
        ClassLoading.load(Living.class, LivingServer.class, LivingWorld.class, LivingGenerator.class, MinecraftServer.class, PlayerManager.class, ServerPlayerEntity.class,
                ServerWorld.class, ServerChunkManager.class, ServerChunkLoadingManager.class, ChunkLevelManager.class, ServerEntityManager.class, EntityTrackerEntry.class,
                PlayerAdvancementTracker.class, PointOfInterestStorage.class, StorageIoWorker.class, NoiseConfig.class, EnderDragonFight.class, SpawnHelper.class,
                WorldTickScheduler.class, LevelStorage.class, Timer.class, SubscriberTracker.class, StructureTemplateManager.class, PersistentStateManager.class);
    }

    /** The next call of {@link #load} makes a new attempt. */
    public static synchronized void forget() { loading = null; }

    /**
     * The same steps as Minecraft's SaveLoading, with one difference: the tags of blocks and items stay as they are. The
     * whole game shares them, and they belong to the server that the player is connected to.
     */
    private static CompletableFuture<LivingData> read(Executor worker) {
        ResourcePackManager packs = VanillaDataPackProvider.createClientManager();
        packs.scanPacks();
        packs.setEnabledProfiles(List.of("vanilla"));
        LifecycledResourceManager resources = new LifecycledResourceManagerImpl(ResourceType.SERVER_DATA, packs.createResourcePacks());
        CombinedDynamicRegistries<ServerDynamicRegistryType> base = ServerDynamicRegistryType.createCombinedDynamicRegistries();
        List<Registry.PendingTagLoad<?>> tags = OwnTags.load(base.get(ServerDynamicRegistryType.STATIC), resources);
        List<RegistryWrapper.Impl<?>> known = TagGroupLoader.collectRegistries(base.getPrecedingRegistryManagers(ServerDynamicRegistryType.WORLDGEN), tags);
        DynamicRegistryManager.Immutable dynamic = RegistryLoader.loadFromResource(resources, known, RegistryLoader.DYNAMIC_REGISTRIES);
        CombinedDynamicRegistries<ServerDynamicRegistryType> registries = base.with(ServerDynamicRegistryType.WORLDGEN, dynamic, dimensions(dynamic, null));
        return DataPackContents.reload(resources, registries, tags, FEATURES, CommandManager.RegistrationEnvironment.INTEGRATED,
                LeveledPermissionPredicate.OWNERS, worker, worker).thenApply(contents -> new LivingData(packs, resources, registries, contents));
    }

    private static DynamicRegistryManager.Immutable dimensions(DynamicRegistryManager registries, LivingGenerator generator) {
        MutableRegistry<DimensionOptions> dimensions = new SimpleRegistry<>(RegistryKeys.DIMENSION, Lifecycle.stable());
        if (generator != null) {
            dimensions.add(DimensionOptions.OVERWORLD, new DimensionOptions(registries.getOrThrow(RegistryKeys.DIMENSION_TYPE)
                    .getOrThrow(DimensionTypes.OVERWORLD), generator), RegistryEntryInfo.DEFAULT);
        }
        return new DynamicRegistryManager.ImmutableImpl(Stream.of(new DynamicRegistryManager.Entry<>(RegistryKeys.DIMENSION, dimensions.freeze()))).toImmutable();
    }

    public DynamicRegistryManager.Immutable registries() { return registries.getCombinedRegistryManager(); }

    ResourcePackManager packs() { return packs; }

    LivingGenerator generator() {
        return new LivingGenerator(registries().getOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS));
    }

    /** Everything a server needs to begin with a new world. */
    SaveLoader world(LivingGenerator generator) {
        DynamicRegistryManager.Immutable dynamic = registries.get(ServerDynamicRegistryType.WORLDGEN);
        LevelInfo info = new LevelInfo("schematic", GameMode.CREATIVE, false, Difficulty.NORMAL, true, new GameRules(FEATURES), DataConfiguration.SAFE_MODE);
        LevelProperties properties = new LevelProperties(info, new GeneratorOptions(0, false, false), LevelProperties.SpecialProperty.FLAT, Lifecycle.stable());
        return new SaveLoader(resources, contents, registries.with(ServerDynamicRegistryType.WORLDGEN, dynamic, dimensions(registries(), generator)), properties);
    }
}
