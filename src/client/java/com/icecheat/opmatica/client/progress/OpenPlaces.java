package com.icecheat.opmatica.client.progress;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.progress.BuildProgress.Layout;
import com.icecheat.opmatica.client.progress.BuildProgress.Part;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.util.LayerRange;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.GizmoDrawer;
import net.minecraft.world.debug.gizmo.GizmoDrawing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Lights up where the block in the hand belongs, and every wrong block. Only the surroundings of the player are looked
 * at, section by section and with a time limit in every tick, so that the game never waits for a schematic. Main thread only.
 */
public final class OpenPlaces {
    /** In blocks. A section is shown as a whole as soon as a part of it is that near. */
    private static final int RANGE = 24;
    private static final long TICK_NANOS = 500_000;
    private static final int TICKS_BETWEEN_LOOKS = 5;
    /** How many boxes a frame draws, the nearest sections first. Edges cost much more than sides, so only the nearest boxes have them. */
    private static final int MAX_BOXES = 600, MAX_EDGES = 150;
    /** Nobody sees more than this many degrees away from the middle of the screen, not even in the corners and with the widest view. */
    private static final double VIEW_ANGLE = Math.toRadians(75), VIEW_SIN = Math.sin(VIEW_ANGLE), VIEW_COS = Math.cos(VIEW_ANGLE);

    /** The part of the schematic that Litematica shows. */
    private record Layers(Object mode, Object axis, int min, int max) {
        static Layers of(LayerRange range) { return new Layers(range.getLayerMode(), range.getAxis(), range.getLayerMin(), range.getLayerMax()); }
    }

    private static final Long2ObjectMap<OpenSection> sections = new Long2ObjectOpenHashMap<>();
    /** The nearest one first. */
    private static List<OpenSection> near = List.of();
    private static ClientWorld world;
    private static Layout layout;
    private static List<Part> parts = List.of();
    private static BlockPos nearFor;
    private static Item held = Items.AIR;
    private static Layers layers;
    private static int ticks, next;

    public static void tick(MinecraftClient client) {
        // Inside a schematic the game shows another world.
        SchematicPlacement placement = !HudSettings.places() || CreativeMode.isActive() || client.world == null || client.player == null ? null : BuildTracker.followed();
        if (placement == null) {
            if (layout != null) forget();
            return;
        }
        if (client.world != world) forget();
        world = client.world;
        if (layout == null || ticks++ % TICKS_BETWEEN_LOOKS == 0) follow(placement);
        look(client);
        work();
        show(client);
    }

    private static void forget() {
        sections.clear();
        near = List.of();
        world = null;
        layout = null;
        parts = List.of();
        nearFor = null;
    }

    private static void follow(SchematicPlacement placement) {
        Layout current = Layout.of(placement);
        if (current.equals(layout)) return;
        sections.clear();
        nearFor = null;
        layout = current;
        parts = current.regions().stream().map(region -> new Part(placement, region)).toList();
    }

    /** Takes over where the player is and what they hold. */
    private static void look(MinecraftClient client) {
        ItemStack stack = client.player.getMainHandStack().isEmpty() ? client.player.getOffHandStack() : client.player.getMainHandStack();
        LayerRange range = DataManager.getRenderLayerRange();
        Layers shown = Layers.of(range);
        if (stack.getItem() != held) {
            held = stack.getItem();
            for (OpenSection section : sections.values()) section.forgetPlaces();
        }
        if (!shown.equals(layers)) {
            layers = shown;
            for (OpenSection section : sections.values()) section.redraw();
        }
        BlockPos player = client.player.getBlockPos();
        if (player.equals(nearFor)) return;
        nearFor = player;
        List<OpenSection> found = new ArrayList<>();
        for (int y = player.getY() - RANGE >> 4; y <= player.getY() + RANGE >> 4; y++) {
            for (int z = player.getZ() - RANGE >> 4; z <= player.getZ() + RANGE >> 4; z++) {
                for (int x = player.getX() - RANGE >> 4; x <= player.getX() + RANGE >> 4; x++) {
                    if (OpenSection.distance(x, y, z, player) > RANGE * RANGE) continue;
                    OpenSection section = sections.get(ChunkSectionPos.asLong(x, y, z));
                    found.add(section == null ? new OpenSection(x, y, z) : section);
                }
            }
        }
        found.sort(Comparator.comparingInt(section -> section.distance(player)));
        near = found;
        sections.clear();
        for (OpenSection section : found) sections.put(ChunkSectionPos.asLong(section.x, section.y, section.z), section);
    }

    /** Brings the sections up to date until the time is over. */
    private static void work() {
        long start = System.nanoTime();
        for (long changed : WorldChanges.sections) {
            OpenSection section = sections.get(changed);
            if (section != null) section.changed = true;
        }
        if (!WorldChanges.chunks.isEmpty()) for (OpenSection section : near) section.changed |= WorldChanges.chunks.contains(ChunkPos.toLong(section.x, section.z));
        // Another mod may change blocks without telling anybody, and chunks go away, so one after the other is checked anyway.
        if (ticks % TICKS_BETWEEN_LOOKS == 0 && !near.isEmpty()) near.get(Math.floorMod(next++, near.size())).changed = true;
        for (OpenSection section : near) {
            if (!section.changed && !section.isOutdated()) continue;
            if (System.nanoTime() - start > TICK_NANOS) return;
            if (!section.isRead()) section.read(parts);
            if (section.changed) section.check(world);
            section.changed = false;
            if (section.isOutdated()) section.draw(world, held, DataManager.getRenderLayerRange());
        }
    }

    /** Until the next tick. */
    private static void show(MinecraftClient client) {
        if (client.options.hudHidden || near.stream().allMatch(section -> section.glows().isEmpty())) return;
        GizmoDrawing.collect((drawer, opacity) -> draw(drawer, client.gameRenderer.getCamera())).ignoreOcclusion();
    }

    private static void draw(GizmoDrawer drawer, Camera camera) {
        Vec3d eye = camera.getCameraPos(), forward = new Vec3d(camera.getHorizontalPlane());
        int count = 0;
        for (OpenSection section : near) {
            if (section.glows().isEmpty() || !isVisible(section.center, OpenSection.RADIUS, eye, forward)) continue;
            for (OpenSection.Glow glow : section.glows()) {
                if (!isVisible(glow.center, glow.radius, eye, forward)) continue;
                glow.draw(drawer, eye, count < MAX_EDGES);
                if (++count == MAX_BOXES) return;
            }
        }
    }

    /** Whether a ball reaches into the cone in front of the camera. */
    private static boolean isVisible(Vec3d center, double radius, Vec3d eye, Vec3d forward) {
        double x = center.x - eye.x, y = center.y - eye.y, z = center.z - eye.z;
        double ahead = x * forward.x + y * forward.y + z * forward.z;
        double aside = Math.sqrt(Math.max(0, x * x + y * y + z * z - ahead * ahead));
        return aside * VIEW_COS - ahead * VIEW_SIN <= radius;
    }

    private OpenPlaces() {}
}
