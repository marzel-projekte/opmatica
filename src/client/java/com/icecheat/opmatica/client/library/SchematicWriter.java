package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.SharedConstants;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Writes Litematica's file format, version 7, with a single region. Works on any thread. */
public final class SchematicWriter {

    /** Writes to a temporary file first, so that a failure never damages an existing schematic. */
    static void write(SchematicDocument document, String name, Path target) throws IOException {
        Path temporary = Files.createTempFile(target.toAbsolutePath().getParent(), "opmatica", ".tmp");
        try {
            NbtIo.writeCompressed(toNbt(document, name), temporary);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static NbtCompound toNbt(SchematicDocument document, String name) {
        BlockGrid grid = document.grid();
        // Only blocks that are still used belong in the file. Index 0 is always air.
        int[] counts = grid.count(), mapping = new int[counts.length];
        NbtList palette = new NbtList();
        palette.add(NbtHelper.fromBlockState(Blocks.AIR.getDefaultState()));
        long blocks = 0;
        for (int i = 1; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            mapping[i] = palette.size();
            BlockState state = grid.palette().get(i);
            palette.add(NbtHelper.fromBlockState(state));
            blocks += counts[i];
        }
        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
        long volume = (long) grid.width * grid.height * grid.length;
        long[] data = new long[(int) ((volume * bits + 63) >> 6)];
        long bit = 0;
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++, bit += bits) {
                    long value = mapping[grid.index(x, y, z)];
                    int word = (int) (bit >>> 6), shift = (int) (bit & 63);
                    data[word] |= value << shift;
                    if (shift + bits > 64) data[word + 1] |= value >>> 64 - shift;
                }
            }
        }

        NbtCompound region = new NbtCompound();
        region.put("Position", xyz(document.offset().getX(), document.offset().getY(), document.offset().getZ()));
        region.put("Size", xyz(grid.width, grid.height, grid.length));
        region.put("BlockStatePalette", palette);
        region.putLongArray("BlockStates", data);
        NbtList blockEntities = new NbtList();
        document.blockEntities().forEach((position, tag) -> {
            NbtCompound copy = tag.copy();
            copy.putInt("x", position.getX());
            copy.putInt("y", position.getY());
            copy.putInt("z", position.getZ());
            blockEntities.add(copy);
        });
        region.put("TileEntities", blockEntities);
        NbtList entities = new NbtList();
        document.entities().forEach(tag -> entities.add(tag.copy()));
        region.put("Entities", entities);
        region.put("PendingBlockTicks", new NbtList());
        region.put("PendingFluidTicks", new NbtList());

        long now = System.currentTimeMillis();
        NbtCompound metadata = new NbtCompound();
        metadata.putString("Name", name);
        metadata.putString("Author", document.author());
        metadata.putString("Description", document.description());
        metadata.putInt("RegionCount", 1);
        metadata.putInt("TotalVolume", (int) volume);
        metadata.putInt("TotalBlocks", (int) blocks);
        metadata.putLong("TimeCreated", now);
        metadata.putLong("TimeModified", now);
        metadata.put("EnclosingSize", xyz(grid.width, grid.height, grid.length));

        NbtCompound regions = new NbtCompound();
        regions.put(name.isBlank() ? "OPMatica" : name, region);
        NbtCompound root = new NbtCompound();
        root.putInt("MinecraftDataVersion", SharedConstants.getGameVersion().dataVersion().id());
        root.putInt("Version", 7);
        root.putInt("SubVersion", 1);
        root.put("Metadata", metadata);
        root.put("Regions", regions);
        return root;
    }

    private static NbtCompound xyz(int x, int y, int z) {
        NbtCompound tag = new NbtCompound();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    private SchematicWriter() {}
}
