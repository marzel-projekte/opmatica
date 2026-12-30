package com.icecheat.opmatica.client.progress;

import com.icecheat.opmatica.client.cache.ClassLoading;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.ui.Placements.Material;
import com.icecheat.opmatica.client.ui.Placements.Progress;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.BundleContentsComponent;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Keeps the progress of the placements that are shown right now: that of the HUD and the one opened in the interface. */
public final class BuildTracker {
    private static final int TICKS_BETWEEN_LOOKS = 5;
    /** How long a placement is still followed after the interface has asked for it. */
    private static final int VIEWED_TICKS = 40;

    private static final class Entry {
        BuildProgress progress;
        String build;
        Progress shown;
        int changes = -1;
        Object2IntMap<Item> carried;
        int lastTick;
    }

    private static final Map<UUID, Entry> entries = new HashMap<>();
    /** What the player has left out of the lists, until the game is closed. */
    private static final Map<UUID, Set<Item>> ignored = new HashMap<>();
    private static ClientWorld world;
    private static Object2IntMap<Item> carried = new Object2IntOpenHashMap<>();
    private static UUID viewed;
    private static int viewedUntil;
    private static int ticks;

    /** Loads what the first schematic needs. Not for the main thread. */
    public static void loadClasses() {
        ClassLoading.load(BuildTracker.class, BuildProgress.class, MapFloor.class, BlockMatch.class, OpenPlaces.class, OpenSection.class);
        BuildStats.load();
    }

    public static void tick(MinecraftClient client) {
        ticks++;
        // Inside a schematic the game shows another world, and the HUD is hidden. Only the interface may still ask.
        if (!CreativeMode.isActive() || ticks <= viewedUntil) CreativeMode.inServerWorld(() -> follow(client));
    }

    private static void follow(MinecraftClient client) {
        if (client.world != world) {
            world = client.world;
            entries.clear();
            viewed = null;
            BuildStats.save(true);
        }
        BuildStats.save(false);
        if (world == null || client.player == null) return;

        SchematicPlacement followed = HudSettings.materials() || HudSettings.bar() ? followed() : null;
        if (ticks > viewedUntil) viewed = null;
        entries.keySet().removeIf(id -> !id.equals(viewed) && (followed == null || !id.equals(followed.getHashId())));
        boolean look = ticks % TICKS_BETWEEN_LOOKS == 0;
        if (entries.isEmpty() && followed == null && viewed == null) return;
        if (look || entries.isEmpty()) carried = count(client);
        if (followed != null) tick(client, followed, look);
        if (viewed != null && (followed == null || !viewed.equals(followed.getHashId()))) {
            for (SchematicPlacement placement : manager().getAllSchematicsPlacements()) {
                if (placement.getHashId().equals(viewed)) tick(client, placement, look);
            }
        }
    }

    private static void tick(MinecraftClient client, SchematicPlacement placement, boolean look) {
        Entry entry = entries.computeIfAbsent(placement.getHashId(), id -> new Entry());
        if (entry.progress == null || look) {
            BuildProgress.Layout layout = BuildProgress.Layout.of(placement);
            if (entry.progress == null || !entry.progress.fits(layout)) {
                entry.progress = new BuildProgress(placement, layout);
                entry.build = placement.getSchematicFile() + "@" + placement.getOrigin().toShortString();
                entry.shown = null;
                entry.changes = -1;
                entry.lastTick = ticks - 1;
            }
        }
        // For example while the player was inside a schematic.
        if (entry.lastTick != ticks - 1) entry.progress.recheck();
        entry.lastTick = ticks;
        entry.progress.tick(world);
        BuildStats.add(entry.build, entry.progress.takePlaced());
        if (!entry.progress.isCounted() || entry.changes == entry.progress.changes() && entry.carried == carried) return;
        entry.changes = entry.progress.changes();
        entry.carried = carried;
        entry.shown = summary(entry.progress, entry.build, ignored.getOrDefault(placement.getHashId(), Set.of()));
    }

    private static Progress summary(BuildProgress progress, String build, Set<Item> ignored) {
        List<Material> materials = new ArrayList<>();
        for (Object2IntMap.Entry<Item> entry : progress.needed().object2IntEntrySet()) {
            Item item = entry.getKey();
            materials.add(new Material(item.getDefaultStack(), item.getName().getString(), entry.getIntValue(), progress.missing().getInt(item),
                    carried.getInt(item), ignored.contains(item)));
        }
        materials.sort(Comparator.comparingInt(Material::missing).thenComparingInt(Material::total).reversed().thenComparing(Material::name));
        return new Progress(progress.total(), progress.built(), progress.wrong(), progress.hasUnseen(), List.copyOf(materials),
                BuildStats.pace(build, progress.total() - progress.built()));
    }

    private static SchematicPlacementManager manager() { return DataManager.getSchematicPlacementManager(); }

    /** The placement of the HUD: the selected one, or the only active one. */
    static SchematicPlacement followed() {
        SchematicPlacement selected = manager().getSelectedSchematicPlacement();
        if (selected != null) return selected.isEnabled() ? selected : null;
        List<SchematicPlacement> active = manager().getAllSchematicsPlacements().stream().filter(SchematicPlacement::isEnabled).toList();
        return active.size() == 1 ? active.getFirst() : null;
    }

    /** Name of the placement in the HUD, or null when there is none. */
    public static String followedName() {
        SchematicPlacement followed = followed();
        return followed == null ? null : followed.getName();
    }

    /** Progress of the placement in the HUD, or null while it is being counted. */
    public static Progress followedProgress() {
        SchematicPlacement followed = followed();
        Entry entry = followed == null ? null : entries.get(followed.getHashId());
        return entry == null ? null : entry.shown;
    }

    /** Progress of any placement, or null while it is being counted. Keep asking to keep it up to date. */
    public static Progress progress(UUID placement) {
        viewed = placement;
        viewedUntil = ticks + VIEWED_TICKS;
        Entry entry = entries.get(placement);
        return entry == null ? null : entry.shown;
    }

    /** Leaves an item out of what is missing, or takes it back in. */
    public static void ignore(UUID placement, Item item, boolean ignore) {
        Set<Item> items = ignored.computeIfAbsent(placement, id -> new HashSet<>());
        if (ignore) items.add(item);
        else items.remove(item);
        Entry entry = entries.get(placement);
        if (entry != null) entry.changes = -1;
    }

    // ---- Inventory -------------------------------------------------------------------------------------------

    /** Keeps the old map when nothing has changed. */
    private static Object2IntMap<Item> count(MinecraftClient client) {
        Object2IntOpenHashMap<Item> counts = new Object2IntOpenHashMap<>();
        for (int slot = 0; slot < client.player.getInventory().size(); slot++) add(counts, client.player.getInventory().getStack(slot));
        return counts.equals(carried) ? carried : counts;
    }

    /** Also looks into shulker boxes and bundles. */
    private static void add(Object2IntOpenHashMap<Item> counts, ItemStack stack) {
        if (stack.isEmpty()) return;
        counts.addTo(stack.getItem(), stack.getCount());
        ContainerComponent box = stack.get(DataComponentTypes.CONTAINER);
        if (box != null) box.iterateNonEmpty().forEach(inside -> add(counts, inside));
        BundleContentsComponent bundle = stack.get(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null) bundle.iterate().forEach(inside -> add(counts, inside));
    }

    private BuildTracker() {}
}
