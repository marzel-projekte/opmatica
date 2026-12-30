package com.icecheat.opmatica.client.worldedit;

import com.icecheat.opmatica.client.creative.BuildTools;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Starts WorldEdit inside a schematic when it is installed. Everything else in this package needs WorldEdit. */
public final class WorldEditSupport {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static volatile boolean unusable;

    public static boolean isInstalled() { return FabricLoader.getInstance().isModLoaded("worldedit"); }
    /** True when WorldEdit is installed, but does not work together with this version of OPMatica. */
    public static boolean isUnusable() { return unusable; }

    /** @return null without a WorldEdit that can be used */
    public static BuildTools start(BuildTools.Site site) {
        if (!isInstalled() || unusable) return null;
        try {
            return new WorldEditTools(site);
        } catch (RuntimeException | LinkageError e) {
            // Another version of WorldEdit may look different inside. Creative mode works without it.
            LOGGER.error("WorldEdit cannot be used inside of schematics", e);
            unusable = true;
            return null;
        }
    }

    private WorldEditSupport() {}
}
