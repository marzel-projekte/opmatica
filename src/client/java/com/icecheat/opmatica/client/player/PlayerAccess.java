package com.icecheat.opmatica.client.player;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** What Player Mode needs from the running game. */
public interface PlayerAccess {
    /** Whether a place in the world can be stood on. The name is part of the translation key. */
    enum Landing { SAFE, NOT_LOADED, OUTSIDE, BLOCKED, NO_GROUND, DANGEROUS }

    /** Position of the feet, or null outside of a world. */
    Vec3d position();
    /** Identifies the dimension the player is in. */
    String world();

    /** True when the server offers the teleport command to this player. */
    boolean canTeleport();
    Landing check(BlockPos feet);
    /** Asks the server to teleport the player. The server decides and may refuse. */
    void requestTeleport(Vec3d target);
}
