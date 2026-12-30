package com.icecheat.opmatica.client.together;

import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What a room needs from the world of the schematic in which the player is. */
public interface RoomSite {
    ClientWorld world();
    ClientPlayerEntity player();
    /** Where the origin of a placement lies in the world. It stays there when the schematic grows. */
    Vec3d anchor();
    /** Redstone, falling sand and so on work here. */
    boolean isLiving();

    /**
     * Builds and shows what somebody else has built. Positions are relative to the anchor.
     *
     * @param data the content of chests, the text of signs and so on. A block without an entry has none.
     * @return false when the schematic would get too big
     */
    boolean takeOver(Long2ObjectMap<BlockState> blocks, Map<BlockPos, NbtCompound> data);

    /**
     * Shows entities that somebody else has added, and removes those that are gone.
     *
     * @param entities relative to the anchor
     */
    void takeOver(List<NbtCompound> entities, Set<UUID> gone);

    /**
     * Somebody who may not build uses a door, a lever or a button. Everything else is left alone.
     *
     * @param pos  relative to the anchor
     * @param spot where exactly, relative to {@code pos}
     */
    void use(BlockPos pos, Direction side, Vec3d spot);

    /** Whether buttons can be pressed, because the world of the host lets them come out again. */
    void setButtonsWork(boolean work);
}
