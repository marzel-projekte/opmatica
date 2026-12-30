package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.config.ConfigData;
import com.icecheat.opmatica.client.config.ConfigManager;

import java.util.Locale;

/** What may happen by itself inside a schematic. The player chooses it in the menu, and it stays for the next visit. */
public final class WorldRules {
    /** Everything that can be switched on and off. */
    public enum Switch {
        REDSTONE, GRAVITY, MOBS, SPAWNING, SUPPORT, NATURE, FIRE, DAMAGE;

        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    public enum Water {
        STILL, FLOWS, WASHES;

        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    private static ConfigData.PlayerModeConfig config() { return ConfigManager.getConfig().playerMode; }

    public static boolean has(Switch rule) { return rule == Switch.DAMAGE ? config().damage : config().rules.contains(rule.name()); }

    public static void set(Switch rule, boolean on) {
        if (rule == Switch.DAMAGE) {
            config().damage = on;
        } else {
            config().rules.remove(rule.name());
            if (on) config().rules.add(rule.name());
        }
        ConfigManager.save();
    }

    public static Water water() {
        for (Water water : Water.values()) if (water.name().equals(config().water)) return water;
        return Water.FLOWS;
    }

    public static void setWater(Water water) {
        config().water = water.name();
        ConfigManager.save();
    }

    public static void setAll(boolean on) {
        for (Switch rule : Switch.values()) set(rule, on);
        setWater(on ? Water.WASHES : Water.FLOWS);
    }

    /** Water that only flows and nothing else also works without a world of its own, which is quicker to enter. Damage needs something that causes it. */
    public static boolean needWorld() {
        if (water() == Water.WASHES) return true;
        for (Switch rule : Switch.values()) if (rule != Switch.DAMAGE && has(rule)) return true;
        return false;
    }

    private WorldRules() {}
}
