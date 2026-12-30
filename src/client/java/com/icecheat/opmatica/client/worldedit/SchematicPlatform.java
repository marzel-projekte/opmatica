package com.icecheat.opmatica.client.worldedit;

import com.sk89q.worldedit.LocalConfiguration;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.extension.platform.AbstractPlatform;
import com.sk89q.worldedit.extension.platform.Capability;
import com.sk89q.worldedit.extension.platform.Platform;
import com.sk89q.worldedit.extension.platform.Preference;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.translation.TranslationManager;
import com.sk89q.worldedit.world.DataFixer;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.registry.Registries;
import net.minecraft.util.Identifier;
import org.enginehub.piston.CommandManager;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What WorldEdit normally gets from a server. Settings and languages are the ones of the installed WorldEdit. */
final class SchematicPlatform extends AbstractPlatform {
    private final Platform installed;
    private final World world;
    private final Registries registries = new GameRegistries();

    SchematicPlatform(Platform installed, World world) {
        this.installed = installed;
        this.world = world;
    }

    @Override public Registries getRegistries() { return registries; }
    @Override public int getDataVersion() { return installed.getDataVersion(); }
    @Override public DataFixer getDataFixer() { return installed.getDataFixer(); }
    @Override public TranslationManager getTranslationManager() { return installed.getTranslationManager(); }
    @Override public LocalConfiguration getConfiguration() { return installed.getConfiguration(); }
    @Override public String getVersion() { return installed.getVersion(); }
    @Override public String getPlatformName() { return "OPMatica"; }
    @Override public String getPlatformVersion() { return installed.getPlatformVersion(); }
    @Override public String id() { return "opmatica:schematic"; }
    @Override public List<? extends World> getWorlds() { return List.of(world); }
    @Override public Player matchPlayer(Player player) { return player; }
    @Override public World matchWorld(World world) { return world; }
    @Override public void registerCommands(CommandManager manager) {}
    @Override public void setGameHooksEnabled(boolean enabled) {}
    @Override public Set<SideEffect> getSupportedSideEffects() { return Set.of(SideEffect.NEIGHBORS, SideEffect.VALIDATION); }

    @Override
    public boolean isValidMobType(String type) {
        Identifier id = Identifier.tryParse(type);
        return id != null && net.minecraft.registry.Registries.ENTITY_TYPE.containsId(id);
    }

    @Override
    public void reload() {
        getConfiguration().load();
        super.reload();
    }

    @Override
    public Map<Capability, Preference> getCapabilities() {
        Map<Capability, Preference> capabilities = new EnumMap<>(Capability.class);
        for (Capability capability : Capability.values()) capabilities.put(capability, Preference.PREFERRED);
        return capabilities;
    }
}
