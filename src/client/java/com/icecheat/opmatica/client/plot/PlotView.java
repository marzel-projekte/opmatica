package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.creative.CreativeMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.decoration.painting.PaintingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.math.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Remembers which entities the player has come across on a citybuild server, also before they copy a plot. Servers send
 * entities only from nearby, so otherwise the player would have to fly everywhere once more. Main thread only.
 */
final class PlotView {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static final int INTERVAL = 20;
    /** Servers often send frames and animals not further than this, in blocks. */
    private static final int NEAR = 48;
    /** From this near every server sends them, so what is not there any more is gone. */
    private static final int SURE = 24;
    /** What is further away than this is forgotten. */
    private static final int FAR = 256;
    /** From this many pictures on, those whose frames are forgotten go too. One takes 16 KB. */
    private static final int MANY_MAPS = 512;
    /** Of more than this many, those that were seen the longest time ago are forgotten. Farms and effects make new ones all the time. */
    private static final int MANY_ENTITIES = 4096;

    private static ClientWorld world;
    private static final Set<Long> near = new HashSet<>();
    /** As the player has seen them last, the newest at the end. The game does not change them any more after it has removed them. */
    private static final LinkedHashMap<UUID, Entity> entities = new LinkedHashMap<>();
    private static final Map<String, byte[]> maps = new HashMap<>();
    private static int ticks;

    /** Call it once per tick. */
    static void tick(MinecraftClient client) {
        if (CreativeMode.isActive() || ++ticks % INTERVAL != 0) return;
        if (client.world == null || CitybuildFinder.find(client) == null) forget();
        else look(client);
    }

    private static void forget() {
        world = null;
        near.clear();
        entities.clear();
        maps.clear();
    }

    static void look(MinecraftClient client) {
        if (client.world != world) forget();
        world = client.world;
        ChunkPos player = client.player.getChunkPos();
        for (int x = player.x - NEAR / 16; x <= player.x + NEAR / 16; x++) {
            for (int z = player.z - NEAR / 16; z <= player.z + NEAR / 16; z++) {
                double dx = x * 16 + 8 - client.player.getX(), dz = z * 16 + 8 - client.player.getZ();
                if (dx * dx + dz * dz <= NEAR * NEAR) near.add(ChunkPos.toLong(x, z));
            }
        }
        // A big plot is longer than that, and somebody who copies it needs all of it.
        boolean forgets = !PlotCapture.isRunning();
        if (forgets) near.removeIf(chunk -> distance(client, ChunkPos.getPackedX(chunk) * 16 + 8, ChunkPos.getPackedZ(chunk) * 16 + 8) > FAR);
        entities.values().removeIf(entity -> {
            if (entity instanceof LivingEntity living && living.isDead()) return true;
            double distance = distance(client, entity.getX(), entity.getZ());
            // It has moved away or was sent again with another number.
            return forgets && distance > FAR || entity.isRemoved() && distance < SURE && Math.abs(entity.getY() - client.player.getY()) < SURE;
        });
        for (Entity entity : world.getEntities()) if (isWanted(entity)) entities.putLast(entity.getUuid(), entity);
        if (forgets) while (entities.size() > MANY_ENTITIES && entities.firstEntry().getValue().isRemoved()) entities.pollFirstEntry();
        PlotMaps.see(world, maps);
        if (maps.size() > MANY_MAPS) PlotMaps.forget(entities.values(), maps);
    }

    private static double distance(MinecraftClient client, double x, double z) { return Math.hypot(x - client.player.getX(), z - client.player.getZ()); }

    /** Whether the player has been near enough to this chunk to see everything in it. */
    static boolean isSeen(long chunk) { return near.contains(chunk); }

    static Map<String, byte[]> maps() { return maps; }

    /** What players put up, and mobs. Some animals only exist as displays, which carry the parts of a model. */
    private static boolean isWanted(Entity entity) {
        return entity instanceof MobEntity && !entity.hasPlayerRider() || entity instanceof ItemFrameEntity || entity instanceof PaintingEntity
                || entity instanceof DisplayEntity.ItemDisplayEntity || entity instanceof DisplayEntity.BlockDisplayEntity
                || entity instanceof ArmorStandEntity stand && (!stand.isMarker() || !stand.getEquippedStack(EquipmentSlot.HEAD).isEmpty());
    }

    /** Everything on the plot that belongs into a schematic. */
    static List<Entity> on(PlotShape shape) {
        List<Entity> found = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (Entity entity : entities.values()) {
            if (!shape.touches(entity.getBlockX(), entity.getBlockZ())) continue;
            // It is saved together with the one that carries it.
            if (entity.getVehicle() != null && isWanted(entity.getVehicle())) continue;
            found.add(entity);
            counts.merge(entity.getType().toString(), 1, Integer::sum);
        }
        Set<String> others = new HashSet<>();
        for (Entity entity : world.getEntities()) {
            if (!isWanted(entity) && shape.touches(entity.getBlockX(), entity.getBlockZ())) others.add(entity.getType().toString());
        }
        LOGGER.info("The plot is copied with {}, but without {}", counts, others);
        return found;
    }

    /** As it is saved in a schematic. */
    static Optional<NbtCompound> save(Entity entity) {
        NbtWriteView view = NbtWriteView.create(ErrorReporter.EMPTY, entity.getEntityWorld().getRegistryManager());
        try {
            // Not saveSelfData, which refuses everything that has been removed.
            entity.writeData(view);
        } catch (RuntimeException e) {
            // For example a leash whose other end the server has not sent.
            LOGGER.warn("{} is not copied", entity.getType(), e);
            return Optional.empty();
        }
        NbtCompound data = view.getNbt();
        data.putString("id", EntityType.getId(entity.getType()).toString());
        // The server only says that it is young, not for how long.
        if (entity instanceof PassiveEntity animal && animal.isBaby()) data.putInt("Age", PassiveEntity.BABY_AGE);
        PlotMaps.renumber(data);
        return Optional.of(data);
    }

    private PlotView() {}
}
