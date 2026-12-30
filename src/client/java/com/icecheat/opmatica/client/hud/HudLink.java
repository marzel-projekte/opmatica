package com.icecheat.opmatica.client.hud;

import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.progress.HudSettings;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Lets OPMatica, OPPlus and Lyricly look like one mod. Each of them puts a supplier of a map into the object share of
 * the Fabric loader, so none of them needs the others. The format is HUD-Link 1.1.0 and is described in HUD-LINK.md
 * of OPPlus.
 */
final class HudLink {
    private static final Logger LOGGER = LoggerFactory.getLogger("opmatica");
    private static final String OWN = "opmatica", KEY = ":hud", VERSION = "1.1.0";
    /**
     * The other mods. The first one that shares a theme decides about the colours, all of them come before OPMatica.
     * Lyricly was called Lyrify before, so its old name only counts when the new one is missing.
     */
    private static final List<String> OTHERS = List.of("lyricly", "lyrify", "opplus");
    private static final long INTERVAL_MILLIS = 250;

    private static final Map<String, Map<?, ?>> read = new HashMap<>();
    private static HudLook look;
    private static long nextRead;
    private static boolean warned;

    static void register() {
        Supplier<Map<String, Object>> own = HudLink::own;
        FabricLoader.getInstance().getObjectShare().put(OWN + KEY, own);
    }

    private static Map<String, Object> own() {
        if (!HudSettings.match()) return Map.of("version", VERSION);
        return Map.of("version", VERSION, "theme", HudLook.shared(), "panels", HudCards.panels(),
                "scale", HudSettings.linkedScale(), "scaleChanged", HudSettings.scaleChanged(),
                "opacity", HudSettings.linkedOpacity(), "opacityChanged", HudSettings.opacityChanged());
    }

    /** Looks at the other mods from time to time, or {@code now} while a card is moved. */
    static void update(boolean now) {
        long time = System.currentTimeMillis();
        if (!now && time < nextRead && nextRead - time <= INTERVAL_MILLIS) return;
        nextRead = time + INTERVAL_MILLIS;
        read.clear();
        look = null;
        boolean renamed = FabricLoader.getInstance().getObjectShare().get("lyricly" + KEY) != null;
        for (String id : HudSettings.match() ? OTHERS : List.<String>of()) {
            if (renamed && id.equals("lyrify")) continue;
            Map<?, ?> map = read(id);
            // Only the version means that the other mod does not want to be linked.
            if (map == null || map.size() < 2) continue;
            read.put(id, map);
            if (look == null) look = look(map);
        }
        HudSettings.setLinked(!read.isEmpty());
        Choice size = newest("scale", HudSettings.scaleChanged()), opacity = newest("opacity", HudSettings.opacityChanged());
        if (size != null) HudSettings.takeScale(size.value, size.changed);
        if (opacity != null) HudSettings.takeOpacity(opacity.value, opacity.changed);
        if (size != null || opacity != null) ConfigManager.save();
    }

    private static Map<?, ?> read(String id) {
        if (!(FabricLoader.getInstance().getObjectShare().get(id + KEY) instanceof Supplier<?> supplier)) return null;
        try {
            // Following semantic versioning, only another major version is a different format.
            return supplier.get() instanceof Map<?, ?> map && map.get("version") instanceof String version && version.startsWith("1.") ? map : null;
        } catch (RuntimeException | LinkageError e) {
            if (!warned) LOGGER.warn("The HUD of {} cannot be read", id, e);
            warned = true;
            return null;
        }
    }

    private static HudLook look(Map<?, ?> map) {
        if (!(map.get("theme") instanceof Map<?, ?> theme) || !(theme.get("panel") instanceof int[] panel) || panel.length != 2
                || !(theme.get("text") instanceof Integer text) || !(theme.get("accent") instanceof Integer accent)) return null;
        int[] flow = theme.get("flow") instanceof int[] colors ? Arrays.stream(colors).map(color -> HudLook.readable(color, text)).toArray() : new int[0];
        int[] background = theme.get("background") instanceof int[] colors && colors.length == 9 ? colors : HudLook.background(accent);
        return new HudLook(panel[0], panel[1], text, accent, flow, background);
    }

    private record Choice(float value, long changed) {}

    /** The newest choice of the player in another mod, or null when there is none after {@code known}. */
    private static Choice newest(String field, long known) {
        Choice newest = null;
        for (Map<?, ?> map : read.values()) {
            if (map.get(field) instanceof Float value && Float.isFinite(value) && value >= 0 && map.get(field + "Changed") instanceof Long changed
                    && changed > (newest == null ? known : newest.changed)) newest = new Choice(value, changed);
        }
        return newest;
    }

    /** The colours of the mod that leads, or null when there is none. */
    static HudLook look() { return look; }

    /** Where the cards of the other mods are, in GUI pixels. */
    static List<HudBox> panels() {
        List<HudBox> boxes = new ArrayList<>();
        for (String id : OTHERS) {
            Map<?, ?> map = read.get(id);
            if (map == null || !(map.get("panels") instanceof float[][] panels)) continue;
            for (float[] panel : panels) {
                if (panel != null && panel.length == 4 && panel[2] > 0 && panel[3] > 0) boxes.add(new HudBox(panel[0], panel[1], panel[2], panel[3]));
            }
        }
        return boxes;
    }

    private HudLink() {}
}
