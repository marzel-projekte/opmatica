package com.icecheat.opmatica.client.progress;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;

/**
 * Where blocks have changed since the last tick, so that nobody has to compare the whole world with a schematic again and
 * again. Main thread only.
 */
public final class WorldChanges {
    /** Sections in which single blocks have changed, and chunks that were loaded. */
    static final LongSet sections = new LongOpenHashSet(), chunks = new LongOpenHashSet();

    private static boolean watching;

    public static void register() {
        watching = true;
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> { if (MinecraftClient.getInstance().isOnThread()) chunks.add(chunk.getPos().toLong()); });
    }

    public static void add(BlockPos pos) { if (watching && MinecraftClient.getInstance().isOnThread()) sections.add(ChunkSectionPos.toLong(pos)); }

    /** At the end of every tick, after everybody has seen them. */
    public static void clear(MinecraftClient client) {
        sections.clear();
        chunks.clear();
    }

    private WorldChanges() {}
}
