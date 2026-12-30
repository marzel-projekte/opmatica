package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.together.Room;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.world.GameMode;

import java.util.Locale;
import java.util.Set;

/** The command /gamemode inside a schematic. It also understands the old numbers. */
final class GameModes {
    static final Set<String> COMMANDS = Set.of("gamemode", "gm");

    /** @param command without the slash. Returns null when it names no game mode that makes sense in a schematic. */
    static GameMode read(String command) {
        String[] words = command.trim().split(" +");
        if (words.length < 2) return null;
        return switch (words[1].toLowerCase(Locale.ROOT)) {
            case "creative", "c", "1" -> GameMode.CREATIVE;
            case "adventure", "a", "2" -> GameMode.ADVENTURE;
            case "spectator", "sp", "3" -> GameMode.SPECTATOR;
            default -> null;
        };
    }

    /** What the player is unless they want to fly through everything. */
    static GameMode normal() { return Room.mayBuild() ? GameMode.CREATIVE : GameMode.ADVENTURE; }

    static Suggestions suggest(SuggestionsBuilder builder) {
        for (GameMode mode : new GameMode[]{normal(), GameMode.SPECTATOR}) {
            if (mode.getId().startsWith(builder.getRemainingLowerCase())) builder.suggest(mode.getId());
        }
        return builder.build();
    }

    private GameModes() {}
}
