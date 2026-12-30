package com.icecheat.opmatica.client.plot;

import net.minecraft.client.MinecraftClient;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.util.Formatting;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads from the scoreboard at the edge of the screen on which citybuild server the player is. */
public final class CitybuildFinder {
    /** The whole line, so that a plot or a player with "CB" in the name is not mistaken for the server. */
    private static final Pattern LINE = Pattern.compile("(?i)[^\\p{L}\\p{N}]*(?:server\\W*)?(?:cb|citybuild)[\\s_-]*(\\d{1,2})[^\\p{L}\\p{N}]*");

    /** The server of the player, or null when the scoreboard does not say. */
    public static Citybuild find(MinecraftClient client) {
        if (client.world == null || client.player == null) return null;
        Scoreboard scoreboard = client.world.getScoreboard();
        ScoreboardObjective shown = null;
        // Like in the game, the scoreboard of the player's team comes first.
        Team own = scoreboard.getScoreHolderTeam(client.player.getNameForScoreboard());
        ScoreboardDisplaySlot slot = own == null ? null : ScoreboardDisplaySlot.fromFormatting(own.getColor());
        if (slot != null) shown = scoreboard.getObjectiveForSlot(slot);
        if (shown == null) shown = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (shown == null) return null;
        for (ScoreboardEntry entry : scoreboard.getScoreboardEntries(shown)) {
            if (entry.hidden()) continue;
            Citybuild found = read(Team.decorateName(scoreboard.getScoreHolderTeam(entry.owner()), entry.name()).getString());
            if (found != null) return found;
        }
        return null;
    }

    static Citybuild read(String line) {
        Matcher matcher = LINE.matcher(Formatting.strip(line));
        return matcher.matches() ? Citybuild.of(Integer.parseInt(matcher.group(1))) : null;
    }

    private CitybuildFinder() {}
}
