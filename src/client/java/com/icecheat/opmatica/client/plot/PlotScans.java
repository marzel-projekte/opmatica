package com.icecheat.opmatica.client.plot;

import com.icecheat.opmatica.client.library.ScanFile;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.AbstractSkullBlock;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Copies the plots around the player and remembers what their edge looks like. Main thread only. */
public final class PlotScans {
    /** The name is part of the translation key. */
    public enum Outcome { DONE, NO_WORLD, NOT_FOUND, NOT_SAVED }

    /** Blocks in every direction, enough for several plots. */
    private static final int RADIUS = 80;
    private static final int BELOW = 16, ABOVE = 24;

    private final Path folder;
    private final Executor background, mainThread;
    private final Map<Citybuild, PlotEdge> edges = new EnumMap<>(Citybuild.class);
    private boolean scanning;

    public PlotScans(Path folder, Executor background, Executor mainThread) {
        this.folder = folder;
        this.background = background;
        this.mainThread = mainThread;
        background.execute(this::load);
    }

    /** What has been scanned on this server, or null. */
    public PlotEdge get(Citybuild citybuild) { return edges.get(citybuild); }

    public boolean isScanning() { return scanning; }

    private Path file(String name) { return folder.resolve(name + ".litematic"); }

    private void load() {
        for (Citybuild citybuild : Citybuild.values()) {
            if (!Files.isRegularFile(file(citybuild.name()))) continue;
            try {
                PlotEdge edge = PlotEdge.find(ScanFile.read(file(citybuild.name())), citybuild.roadWidth);
                if (edge != null) mainThread.execute(() -> edges.putIfAbsent(citybuild, edge));
            } catch (IOException e) {
                // The player can scan again.
            }
        }
    }

    public void scan(MinecraftClient client, Citybuild citybuild, Consumer<Outcome> done) {
        if (scanning) return;
        if (client.world == null || client.player == null) {
            done.accept(Outcome.NO_WORLD);
            return;
        }
        scanning = true;
        BlockGrid copy = copy(client.world, client.player.getBlockPos());
        background.execute(() -> {
            PlotEdge edge = null;
            Outcome outcome = Outcome.NOT_FOUND;
            try {
                edge = PlotEdge.find(copy, citybuild.roadWidth);
                // A copy that was not understood is kept as well, so that the reason can be found.
                String name = citybuild.name() + (edge == null ? "-unknown" : "");
                ScanFile.write(copy, name, file(name));
                if (edge != null) outcome = Outcome.DONE;
            } catch (IOException | RuntimeException e) {
                if (edge != null) outcome = Outcome.NOT_SAVED;
            }
            PlotEdge found = edge;
            Outcome result = outcome;
            mainThread.execute(() -> {
                scanning = false;
                if (found != null) edges.put(citybuild, found);
                done.accept(result);
            });
        });
    }

    /** Signs and heads name the owner of a plot, so they stay out. */
    private static BlockGrid copy(ClientWorld world, BlockPos middle) {
        int bottom = Math.max(world.getBottomY(), middle.getY() - BELOW), top = Math.min(world.getTopYInclusive(), middle.getY() + ABOVE);
        BlockGrid grid = new BlockGrid(2 * RADIUS + 1, Math.max(1, top - bottom + 1), 2 * RADIUS + 1);
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int z = 0; z < grid.length; z++) {
            for (int x = 0; x < grid.width; x++) {
                int worldX = middle.getX() - RADIUS + x, worldZ = middle.getZ() - RADIUS + z;
                if (!world.getChunkManager().isChunkLoaded(worldX >> 4, worldZ >> 4)) continue;
                for (int y = 0; y < grid.height; y++) {
                    BlockState state = world.getBlockState(pos.set(worldX, bottom + y, worldZ));
                    if (state.isAir() || state.getBlock() instanceof AbstractSignBlock || state.getBlock() instanceof AbstractSkullBlock) continue;
                    grid.set(x, y, z, state);
                }
            }
        }
        return grid;
    }
}
