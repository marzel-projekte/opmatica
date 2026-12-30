package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.player.Creative;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

import java.util.Set;

/**
 * Another mod that builds inside the opened schematic. It changes blocks only with {@link Creative#put} and never talks
 * to a server. Positions are positions in the world of the schematic.
 */
public interface BuildTools {
    /** What the tools work with. */
    interface Site {
        ClientWorld world();
        ClientPlayerEntity player();
        Creative rules();
        /** Where the first block of the grid lies in the world. Changes when the schematic grows. */
        BlockPos origin();
        /** Does something to the player. Tools may ask for it on another thread. */
        void onPlayer(Runnable change);
    }

    /**
     * What is selected.
     *
     * @param first  the first corner, or null
     * @param region the space that is selected so far, or null
     */
    record Selection(BlockPos first, Box region) {}

    /** The first words of all commands, without the slash that begins every command. */
    Set<String> commands();
    /**
     * Works on any thread, but until it is done nobody may use the tools or {@link Site#rules}.
     *
     * @param command without the slash that begins every command
     */
    void run(String command);
    Suggestions suggest(SuggestionsBuilder builder);

    /** These return true when the click belongs to a tool and does nothing else. */
    boolean attackBlock(BlockPos pos, Direction side);
    boolean useBlock(BlockPos pos, Direction side);
    boolean attack();
    boolean use();

    Selection selection();

    /** The player leaves the schematic. */
    void close();
}
