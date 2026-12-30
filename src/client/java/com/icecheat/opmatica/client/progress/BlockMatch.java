package com.icecheat.opmatica.client.progress;

import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.MultifaceBlock;
import net.minecraft.block.MushroomBlock;
import net.minecraft.block.VineBlock;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;

import java.util.Set;

/** Decides whether a block counts as built. */
final class BlockMatch {
    /** Change by themselves or by using the block, so they say nothing about how it was placed. */
    private static final Set<Property<?>> UNSTABLE = Set.of(Properties.POWER, Properties.POWERED, Properties.LIT, Properties.TRIGGERED,
            Properties.ENABLED, Properties.EXTENDED, Properties.DISTANCE_1_7, Properties.DISTANCE_0_7, Properties.PERSISTENT, Properties.SNOWY,
            Properties.STAIR_SHAPE, Properties.MOISTURE, Properties.OCCUPIED, Properties.IN_WALL, Properties.BOTTOM, Properties.STAGE);
    /** Connections to the blocks beside it. They are only right once those are built as well. */
    private static final Set<String> CONNECTIONS = Set.of("north", "east", "south", "west", "up", "down");

    static boolean matches(BlockState wanted, BlockState actual) {
        if (wanted == actual) return true;
        if (wanted.getBlock() != actual.getBlock()) return false;
        // The player chooses the sides of these blocks.
        boolean sides = wanted.getBlock() instanceof MultifaceBlock || wanted.getBlock() instanceof VineBlock || wanted.getBlock() instanceof MushroomBlock;
        for (Property<?> property : wanted.getProperties()) {
            if (wanted.get(property).equals(actual.get(property)) || UNSTABLE.contains(property)) continue;
            if (!sides && CONNECTIONS.contains(property.getName())) continue;
            if (property == Properties.OPEN && wanted.getBlock() instanceof BarrelBlock) continue;
            // Plants grow.
            if (property.getName().equals("age")) continue;
            return false;
        }
        return true;
    }

    private BlockMatch() {}
}
