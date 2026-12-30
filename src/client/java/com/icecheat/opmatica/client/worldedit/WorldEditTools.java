package com.icecheat.opmatica.client.worldedit;

import com.icecheat.opmatica.client.creative.BuildTools;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.IncompleteRegionException;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.event.platform.CommandSuggestionEvent;
import com.sk89q.worldedit.event.platform.ConfigurationLoadEvent;
import com.sk89q.worldedit.event.platform.PlatformReadyEvent;
import com.sk89q.worldedit.event.platform.PlatformUnreadyEvent;
import com.sk89q.worldedit.event.platform.PlatformsRegisteredEvent;
import com.sk89q.worldedit.extension.platform.Platform;
import com.sk89q.worldedit.extension.platform.PlatformManager;
import com.sk89q.worldedit.internal.util.Substring;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.NullRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.regions.RegionSelector;
import com.sk89q.worldedit.util.Location;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Runs the installed WorldEdit on the opened schematic. WorldEdit normally works on a server. While the player is in the
 * schematic, {@link SchematicPlatform} takes the place of that server, and afterwards everything is as before.
 */
final class WorldEditTools implements BuildTools {
    private final WorldEdit worldEdit = WorldEdit.getInstance();
    private final PlatformManager platforms = worldEdit.getPlatformManager();
    private final List<Platform> installed = platforms.getPlatforms();
    private final SchematicWorld world;
    private final SchematicActor actor;
    private final SchematicPlatform platform;
    private final Set<String> commands = new HashSet<>();

    WorldEditTools(Site site) {
        if (installed.isEmpty()) throw new IllegalStateException("WorldEdit has not started");
        world = new SchematicWorld(site);
        actor = new SchematicActor(site, world);
        platform = new SchematicPlatform(installed.getFirst(), world);
        try {
            platforms.register(platform);
            installed.forEach(platforms::unregister);
            worldEdit.getEventBus().post(new PlatformsRegisteredEvent());
            GameRegistries.fill(site.world().getRegistryManager());
            platform.getConfiguration().load();
            worldEdit.getEventBus().post(new ConfigurationLoadEvent(platform.getConfiguration()));
            worldEdit.getEventBus().post(new PlatformReadyEvent(platform));
            worldEdit.getSessionManager().get(actor).setReorderMode(EditSession.ReorderMode.NONE);
            platforms.getPlatformCommandManager().getCommandManager().getAllCommands().forEach(command -> {
                commands.add(command.getName());
                commands.addAll(command.getAliases());
            });
        } catch (RuntimeException | LinkageError e) {
            close();
            throw e;
        }
    }

    @Override
    public void close() {
        forgetWorld();
        worldEdit.getEventBus().post(new PlatformUnreadyEvent(platform));
        platforms.unregister(platform);
        List<Platform> now = platforms.getPlatforms();
        installed.stream().filter(before -> !now.contains(before)).forEach(platforms::register);
        // In a world on this computer WorldEdit was already running.
        if (!MinecraftClient.getInstance().isIntegratedServerRunning()) return;
        worldEdit.getEventBus().post(new PlatformsRegisteredEvent());
        installed.forEach(before -> worldEdit.getEventBus().post(new PlatformReadyEvent(before)));
    }

    /** WorldEdit keeps its session until the game ends. Only the clipboard is of use in the next schematic, and it still knows this world. */
    private void forgetWorld() {
        LocalSession session = worldEdit.getSessionManager().getIfPresent(actor);
        if (session != null) session.clearHistory();
        world.close();
    }

    // ---- Commands --------------------------------------------------------------------------------------------

    @Override public Set<String> commands() { return commands; }

    @Override
    public void run(String command) {
        build(() -> {
            worldEdit.getEventBus().post(new CommandEvent(actor, "/" + command));
            return true;
        });
    }

    /** Runs something that may change blocks. */
    private boolean build(BooleanSupplier action) {
        // The player can still choose another order with //reorder.
        world.settleLater(worldEdit.getSessionManager().get(actor).getReorderMode() == EditSession.ReorderMode.NONE);
        try {
            return action.getAsBoolean();
        } finally {
            world.settle();
        }
    }

    @Override
    public Suggestions suggest(SuggestionsBuilder builder) {
        String input = builder.getInput();
        CommandSuggestionEvent event = new CommandSuggestionEvent(actor, input);
        worldEdit.getEventBus().post(event);
        List<Suggestion> suggestions = new ArrayList<>();
        for (Substring found : event.getSuggestions()) {
            // At the end of a finished word this is already the next one.
            boolean next = found.getStart() == found.getEnd() && found.getEnd() == input.length() && !input.endsWith(" ") && !input.endsWith("\"");
            suggestions.add(new Suggestion(StringRange.between(found.getStart(), found.getEnd()), next ? " " + found.getSubstring() : found.getSubstring()));
        }
        return Suggestions.create(input, suggestions);
    }

    // ---- Wand, brushes and other tools -----------------------------------------------------------------------

    private Location location(BlockPos pos) { return new Location(world, pos.getX(), pos.getY(), pos.getZ()); }

    @Override
    public boolean attackBlock(BlockPos pos, Direction side) {
        return build(() -> worldEdit.handleBlockLeftClick(actor, location(pos), Blocks.direction(side))) || attack();
    }

    @Override
    public boolean useBlock(BlockPos pos, Direction side) {
        return build(() -> worldEdit.handleBlockRightClick(actor, location(pos), Blocks.direction(side))) || use();
    }

    @Override public boolean attack() { return build(() -> worldEdit.handleArmSwing(actor)); }
    @Override public boolean use() { return build(() -> worldEdit.handleRightClick(actor)); }

    @Override
    public Selection selection() {
        RegionSelector selector = worldEdit.getSessionManager().get(actor).getRegionSelector(world);
        BlockPos first = null;
        try {
            BlockVector3 primary = selector.getPrimaryPosition();
            first = new BlockPos(primary.x(), primary.y(), primary.z());
        } catch (IncompleteRegionException e) {
            // Nothing has been selected yet.
        }
        if (!selector.isDefined()) return new Selection(first, null);
        Region region = selector.getIncompleteRegion();
        if (region instanceof NullRegion) return new Selection(first, null);
        BlockVector3 from = region.getMinimumPoint(), to = region.getMaximumPoint();
        return new Selection(first, new Box(from.x(), from.y(), from.z(), to.x() + 1, to.y() + 1, to.z() + 1));
    }
}
