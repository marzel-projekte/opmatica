package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.history.History;
import com.icecheat.opmatica.client.plot.Citybuild;
import com.icecheat.opmatica.client.plot.CitybuildFinder;
import com.icecheat.opmatica.client.plot.PlotSpot;
import com.icecheat.opmatica.client.update.ModUpdate;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.util.WorldUtils;
import fi.dy.masa.malilib.util.position.PositionUtils.CoordinateType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The library's connection to Litematica. Main thread only. */
public final class SchematicLoader {
    private static SchematicLibrary library;
    /** Files that are being read to place them. */
    private static final Set<Path> reading = new HashSet<>();

    /** The library of Litematica's schematics folder. */
    public static SchematicLibrary library() {
        if (library == null) {
            library = new SchematicLibrary(DataManager::getSchematicsBaseDirectory,
                    FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("removed-schematics"),
                    ModUpdate.installedVersion(),
                    OPMaticaClient.getExecutor(), MinecraftClient.getInstance());
            library.setMoveListener(History::moved);
            library.setRecentKeys(ConfigManager.getConfig().library.recent);
        }
        return library;
    }

    /** Recently used schematics for the config. Null while the library has not been used in this session. */
    public static List<String> recentKeys() { return library == null ? null : library.recentKeys(); }

    /** A copied plot belongs to where it was copied, but only while the player is near to it on the same server. */
    private static final int NEAR = 512;

    private static BlockPos plotOrigin(String description) {
        PlotSpot spot = PlotSpot.of(description);
        MinecraftClient client = MinecraftClient.getInstance();
        if (spot == null || client.player == null) return null;
        Citybuild here = CitybuildFinder.find(client);
        boolean same = here == null || here.name().equals(spot.server());
        BlockPos distance = spot.origin().subtract(client.player.getBlockPos());
        return same && Math.abs(distance.getX()) <= NEAR && Math.abs(distance.getZ()) <= NEAR ? spot.origin() : null;
    }

    /** Shows a schematic that was just saved. A copied plot is placed where it belongs, others only where they are already. */
    public static void showSaved(SchematicInfo info, String description) {
        reload(info);
        if (!isPlaced(info) && plotOrigin(description) != null) placeAtPlayer(info, position -> {});
    }

    /**
     * Loads the schematic and places it at the player's position as a hologram, or a copied plot where it belongs.
     * Changes no blocks.
     *
     * @param done gets the position later, or null when it could not be loaded
     */
    public static void placeAtPlayer(SchematicInfo info, Consumer<BlockPos> done) {
        LitematicaSchematic known = loaded(info);
        if (known != null || info.format() != SchematicFormat.LITEMATIC) {
            // The converters of Litematica need the world, so they stay on this thread.
            done.accept(place(info, known != null ? known : read(info)));
            return;
        }
        // Somebody has clicked twice.
        if (!reading.add(info.path())) return;
        ClientPlayNetworkHandler server = MinecraftClient.getInstance().getNetworkHandler();
        // Reading a big file takes up to several seconds.
        OPMaticaClient.getExecutor().execute(() -> {
            LitematicaSchematic schematic = read(info);
            CreativeMode.sendToServerWorld(() -> {
                reading.remove(info.path());
                // The player has gone to another server in the meantime.
                if (MinecraftClient.getInstance().getNetworkHandler() != server) return;
                LitematicaSchematic other = loaded(info);
                done.accept(place(info, other != null ? other : schematic));
            });
        });
    }

    private static BlockPos place(SchematicInfo info, LitematicaSchematic schematic) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || schematic == null) return null;
        if (loaded(info) == null) SchematicHolder.getInstance().addSchematic(schematic, true);

        BlockPos plot = plotOrigin(schematic.getMetadata().getDescription());
        BlockPos position = plot == null ? client.player.getBlockPos() : plot;
        SchematicPlacement placement = SchematicPlacement.createFor(schematic, position, info.title(), true, true);
        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        manager.addSchematicPlacement(placement, true);
        manager.setSelectedSchematicPlacement(placement);
        return position;
    }

    private static LitematicaSchematic loaded(SchematicInfo info) {
        for (LitematicaSchematic loaded : SchematicHolder.getInstance().getAllSchematics()) {
            if (info.path().equals(loaded.getFile())) return loaded;
        }
        return null;
    }

    /**
     * Litematica's own format may be read on any thread, the others only on the main one. Null when the file is damaged.
     * shortcut: Litematica adds its message about a damaged file without a lock, load on the main thread again if that ever breaks.
     */
    private static LitematicaSchematic read(SchematicInfo info) {
        Path folder = info.path().getParent();
        String name = info.path().getFileName().toString();
        try {
            return switch (info.format()) {
                case LITEMATIC -> LitematicaSchematic.createFromFile(folder, name);
                case SPONGE -> WorldUtils.convertSpongeSchematicToLitematicaSchematic(folder, name);
                case STRUCTURE -> WorldUtils.convertStructureToLitematicaSchematic(folder, name);
                case LEGACY -> WorldUtils.convertSchematicaSchematicToLitematicaSchematic(folder, name, false, message -> {});
            };
        } catch (RuntimeException | OutOfMemoryError e) {
            // Litematica does not check everything a damaged file can contain.
            return null;
        }
    }

    /** True while the current world contains a placement of this file. */
    public static boolean isPlaced(SchematicInfo info) {
        for (SchematicPlacement placement : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            if (info.path().equals(placement.getSchematicFile())) return true;
        }
        return false;
    }

    /** The placement of this file, or null. The selected one wins when there are several. */
    public static SchematicPlacement placementOf(SchematicInfo info) {
        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        SchematicPlacement selected = manager.getSelectedSchematicPlacement();
        if (selected != null && info.path().equals(selected.getSchematicFile())) return selected;
        for (SchematicPlacement placement : manager.getAllSchematicsPlacements()) {
            if (info.path().equals(placement.getSchematicFile())) return placement;
        }
        return null;
    }

    public static void move(SchematicPlacement placement, BlockPos origin, BlockRotation rotation, BlockMirror mirror) {
        if (placement.isLocked()) return;
        // Litematica only needs somewhere to report that a placement is locked.
        placement.setOrigin(origin, message -> {});
        placement.setRotation(rotation, null);
        placement.setMirror(mirror, null);
    }

    /** Reads a changed file again and shows its new content wherever it is placed. */
    public static void reload(SchematicInfo info) {
        for (LitematicaSchematic schematic : List.copyOf(SchematicHolder.getInstance().getAllSchematics())) {
            if (info.path().equals(schematic.getFile())) reload(schematic);
        }
    }

    static void reload(LitematicaSchematic schematic) {
        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        List<SchematicPlacement> placements = List.copyOf(manager.getAllPlacementsOfSchematic(schematic));
        Map<String, BlockPos> positions = Map.copyOf(schematic.getAreaPositions()), sizes = Map.copyOf(schematic.getAreaSizes());
        placements.forEach(manager::markChunksForRebuild);
        schematic.readFromFile();
        if (positions.equals(schematic.getAreaPositions()) && sizes.equals(schematic.getAreaSizes())) {
            placements.forEach(manager::markChunksForRebuild);
            return;
        }
        // The regions have changed, so the placements are built again instead of only being redrawn.
        SchematicPlacement selected = manager.getSelectedSchematicPlacement();
        placements.forEach(manager::removeSchematicPlacement);
        for (SchematicPlacement old : placements) {
            SchematicPlacement renewed = SchematicPlacement.createFor(schematic, old.getOrigin(), old.getName(),
                    old.isEnabled(), old.isRenderingEnabled(), old.getHashId());
            manager.addSchematicPlacement(renewed, false);
            renewed.setRotation(old.getRotation(), null);
            renewed.setMirror(old.getMirror(), null);
            if (old.ignoreEntities()) renewed.toggleIgnoreEntities(null);
            if (old.shouldRenderEnclosingBox() != renewed.shouldRenderEnclosingBox()) renewed.toggleRenderEnclosingBox();
            for (CoordinateType axis : CoordinateType.values()) renewed.setCoordinateLocked(axis, old.isCoordinateLocked(axis));
            if (old.isLocked()) renewed.toggleLocked();
            if (old == selected) manager.setSelectedSchematicPlacement(renewed);
        }
    }

    private SchematicLoader() {}
}
