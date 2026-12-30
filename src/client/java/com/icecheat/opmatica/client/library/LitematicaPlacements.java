package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.progress.BuildTracker;
import com.icecheat.opmatica.client.ui.Placements;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier.BlockMismatch;
import fi.dy.masa.litematica.schematic.verifier.SchematicVerifier.MismatchType;
import fi.dy.masa.litematica.util.BlockInfoListType;
import fi.dy.masa.litematica.util.PositionUtils;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import fi.dy.masa.malilib.gui.Message.MessageType;
import fi.dy.masa.malilib.gui.interfaces.IMessageConsumer;
import fi.dy.masa.malilib.util.InfoUtils;
import fi.dy.masa.malilib.util.position.PositionUtils.CoordinateType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Litematica's loaded schematics and placements. Main thread only. */
public final class LitematicaPlacements implements Placements {
    /** Where Litematica reports why something can't be changed. */
    private static final IMessageConsumer MESSAGES = new IMessageConsumer() {
        @Override public void addMessage(MessageType type, String key, Object... args) { InfoUtils.showGuiOrInGameMessage(type, key, args); }
        @Override public void addMessage(MessageType type, int lifeTime, String key, Object... args) {
            InfoUtils.showGuiOrInGameMessage(type, lifeTime, key, args);
        }
    };

    /** Schematics that have got a file, which Litematica itself does not remember. */
    private static final Set<LitematicaSchematic> SAVED = Collections.newSetFromMap(new WeakHashMap<>());

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final PlacementChecks checks = new PlacementChecks();

    private static SchematicPlacementManager manager() { return DataManager.getSchematicPlacementManager(); }

    @Override
    public List<Loaded> loaded() {
        List<Loaded> result = new ArrayList<>();
        for (LitematicaSchematic schematic : SchematicHolder.getInstance().getAllSchematics()) {
            result.add(new Loaded(schematic, schematic.getMetadata().getName(), schematic.getFile(),
                    schematic.getFile() != null || SAVED.contains(schematic), manager().getAllPlacementsOfSchematic(schematic).size()));
        }
        return result;
    }

    @Override
    public List<Placed> placed() {
        SchematicPlacement selected = manager().getSelectedSchematicPlacement();
        List<Placed> result = new ArrayList<>();
        for (SchematicPlacement placement : manager().getAllSchematicsPlacements()) {
            Spot spot = new Spot(placement.getOrigin(), placement.getRotation(), placement.getMirror(), placement.isLocked(),
                    lockedAxes(placement::isCoordinateLocked));
            result.add(new Placed(placement.getHashId(), placement.getName(), placement.getSchematicFile(), spot,
                    placement == selected, placement.isEnabled(), placement.isRenderingEnabled(), placement.ignoreEntities(),
                    placement.shouldRenderEnclosingBox(), placement.getSubRegionCount(), placement.isRegionPlacementModified()));
        }
        return result;
    }

    @Override
    public List<Region> regions(UUID id) {
        SchematicPlacement placement = find(id);
        List<Region> result = new ArrayList<>();
        if (placement == null) return result;
        for (SubRegionPlacement region : placement.getAllSubRegionsPlacements()) {
            BlockPos origin = PositionUtils.getTransformedBlockPos(region.getPos(), placement.getMirror(), placement.getRotation())
                    .add(placement.getOrigin());
            Spot spot = new Spot(origin, region.getRotation(), region.getMirror(), placement.isLocked(), lockedAxes(region::isCoordinateLocked));
            result.add(new Region(region.getName(), spot, region.isEnabled(), region.isRenderingEnabled(), region.ignoreEntities(),
                    region.isRegionPlacementModifiedFromDefault()));
        }
        return result;
    }

    @Override public Progress progress(UUID id) { return BuildTracker.progress(id); }

    private static Set<Direction.Axis> lockedAxes(Predicate<CoordinateType> locked) {
        Set<Direction.Axis> axes = EnumSet.noneOf(Direction.Axis.class);
        for (Direction.Axis axis : Direction.Axis.values()) if (locked.test(coordinate(axis))) axes.add(axis);
        return axes;
    }

    private static CoordinateType coordinate(Direction.Axis axis) {
        return switch (axis) {
            case X -> CoordinateType.X;
            case Y -> CoordinateType.Y;
            case Z -> CoordinateType.Z;
        };
    }

    private static SchematicPlacement find(UUID id) {
        for (SchematicPlacement placement : manager().getAllSchematicsPlacements()) if (placement.getHashId().equals(id)) return placement;
        return null;
    }

    private static SubRegionPlacement find(SchematicPlacement placement, String region) {
        for (SubRegionPlacement candidate : placement.getAllSubRegionsPlacements()) if (candidate.getName().equals(region)) return candidate;
        return null;
    }

    private void change(UUID id, Consumer<SchematicPlacement> action) {
        CreativeMode.sendToServerWorld(() -> {
            SchematicPlacement placement = find(id);
            if (placement != null) action.accept(placement);
        });
    }

    // ---- Loaded schematics -----------------------------------------------------------------------------------

    @Override
    public void place(Loaded schematic) {
        CreativeMode.sendToServerWorld(() -> {
            if (client.player == null) return;
            SchematicPlacement placement = SchematicPlacement.createFor((LitematicaSchematic) schematic.handle(),
                    client.player.getBlockPos(), schematic.name(), true, true);
            manager().addSchematicPlacement(placement, true);
            manager().setSelectedSchematicPlacement(placement);
        });
    }

    @Override public void reload(Loaded schematic) { CreativeMode.sendToServerWorld(() -> SchematicLoader.reload((LitematicaSchematic) schematic.handle())); }
    @Override public void unload(Loaded schematic) { CreativeMode.sendToServerWorld(() -> SchematicHolder.getInstance().removeSchematic((LitematicaSchematic) schematic.handle())); }

    @Override
    public void save(Loaded loaded, Path folder, String name, Consumer<Boolean> done) {
        CreativeMode.sendToServerWorld(() -> {
            LitematicaSchematic schematic = (LitematicaSchematic) loaded.handle();
            boolean saved = schematic.writeToFile(folder, name, false);
            if (saved) {
                schematic.getMetadata().clearModifiedSinceSaved();
                SAVED.add(schematic);
            }
            done.accept(saved);
        });
    }

    // ---- Placements ------------------------------------------------------------------------------------------

    @Override public void select(UUID id) { change(id, manager()::setSelectedSchematicPlacement); }
    @Override public void rename(UUID id, String name) { change(id, placement -> placement.setName(name)); }
    @Override public void remove(UUID id) { change(id, manager()::removeSchematicPlacement); }

    @Override
    public void toggle(UUID id, String region, Option option) {
        change(id, placement -> {
            if (region == null) {
                switch (option) {
                    case ENABLED -> placement.toggleEnabled();
                    case VISIBLE -> placement.setRenderSchematic(!placement.isRenderingEnabled());
                    case IGNORES_ENTITIES -> placement.toggleIgnoreEntities(MESSAGES);
                    case LOCKED -> placement.toggleLocked();
                    case FRAMED -> placement.toggleRenderEnclosingBox();
                }
            } else {
                switch (option) {
                    case ENABLED -> placement.toggleSubRegionEnabled(region, MESSAGES);
                    case VISIBLE -> placement.toggleSubRegionRenderingEnabled(region);
                    case IGNORES_ENTITIES -> placement.toggleSubRegionIgnoreEntities(region, MESSAGES);
                    default -> { }
                }
            }
        });
    }

    @Override
    public void move(UUID id, String region, BlockPos origin) {
        change(id, placement -> {
            if (region == null) placement.setOrigin(origin, InfoUtils.INFO_MESSAGE_CONSUMER);
            else placement.moveSubRegionTo(region, origin, InfoUtils.INFO_MESSAGE_CONSUMER);
        });
    }

    @Override
    public void turn(UUID id, String region, BlockRotation rotation, BlockMirror mirror) {
        change(id, placement -> {
            if (region == null) {
                placement.setRotation(rotation, MESSAGES);
                placement.setMirror(mirror, MESSAGES);
            } else {
                placement.setSubRegionRotation(region, rotation, MESSAGES);
                placement.setSubRegionMirror(region, mirror, MESSAGES);
            }
        });
    }

    @Override
    public void lockAxis(UUID id, String region, Direction.Axis axis, boolean locked) {
        change(id, placement -> {
            if (region == null) {
                placement.setCoordinateLocked(coordinate(axis), locked);
                return;
            }
            SubRegionPlacement part = find(placement, region);
            if (part != null) part.setCoordinateLocked(coordinate(axis), locked);
        });
    }

    @Override
    public void reset(UUID id, String region) {
        change(id, placement -> {
            if (region == null) placement.resetAllSubRegionsToSchematicValues(InfoUtils.INFO_MESSAGE_CONSUMER);
            else placement.resetSubRegionToSchematicValues(region, MESSAGES);
        });
    }

    @Override
    public void enableRegions(UUID id, boolean enabled) {
        change(id, placement -> placement.setSubRegionsEnabledState(enabled, List.copyOf(placement.getAllSubRegionsPlacements()),
                MESSAGES));
    }

    // ---- Material list and comparison ------------------------------------------------------------------------

    @Override public void ignore(UUID id, Material material) { CreativeMode.sendToServerWorld(() -> BuildTracker.ignore(id, material.stack().getItem(), !material.ignored())); }
    @Override public Check check(UUID id) { return checks.get(find(id)); }

    private void changeCheck(UUID id, Consumer<SchematicPlacement> action) {
        change(id, placement -> {
            action.accept(placement);
            checks.outdated();
        });
    }

    @Override public void startCheck(UUID id) { changeCheck(id, this::startCheck); }

    private void startCheck(SchematicPlacement placement) {
        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (client.world == null || schematicWorld == null) return;
        SchematicVerifier verifier = placement.getSchematicVerifier();
        if (verifier.isPaused()) verifier.resume();
        else verifier.startVerification(client.world, schematicWorld, placement, checks::outdated);
        // Litematica only shows the mistakes of the selected placement in the world.
        manager().setSelectedSchematicPlacement(placement);
    }

    @Override public void pauseCheck(UUID id) { changeCheck(id, placement -> placement.getSchematicVerifier().stopVerification()); }
    @Override public void endCheck(UUID id) { changeCheck(id, placement -> placement.getSchematicVerifier().reset()); }

    @Override
    public void checkLayers(UUID id, boolean onlyVisible) {
        changeCheck(id, placement -> {
            boolean again = PlacementChecks.isStarted(placement);
            placement.getSchematicVerifier().reset();
            placement.setSchematicVerifierType(onlyVisible ? BlockInfoListType.RENDER_LAYERS : BlockInfoListType.ALL);
            if (again) startCheck(placement);
        });
    }

    @Override
    public void mark(UUID id, Difference difference) {
        changeCheck(id, placement -> {
            placement.getSchematicVerifier().toggleMismatchEntrySelected((BlockMismatch) difference.handle());
            showMarks(placement);
        });
    }

    @Override
    public void mark(UUID id, Set<Mistake> mistakes, boolean marked) {
        changeCheck(id, placement -> {
            SchematicVerifier verifier = placement.getSchematicVerifier();
            for (Mistake mistake : mistakes) {
                MismatchType type = PlacementChecks.type(mistake);
                if (verifier.isMismatchCategorySelected(type) != marked) verifier.toggleMismatchCategorySelected(type);
            }
            showMarks(placement);
        });
    }

    private static void showMarks(SchematicPlacement placement) {
        manager().setSelectedSchematicPlacement(placement);
        Configs.InfoOverlays.VERIFIER_OVERLAY_ENABLED.setBooleanValue(true);
    }

    @Override
    public void ignore(UUID id, Difference difference) {
        changeCheck(id, placement -> placement.getSchematicVerifier().ignoreStateMismatch((BlockMismatch) difference.handle()));
    }

    @Override
    public void forgetIgnored(UUID id) {
        changeCheck(id, placement -> {
            placement.getSchematicVerifier().resetIgnoredStateMismatches();
            // What was ignored is not in the result any more.
            placement.getSchematicVerifier().reset();
            startCheck(placement);
        });
    }
}
