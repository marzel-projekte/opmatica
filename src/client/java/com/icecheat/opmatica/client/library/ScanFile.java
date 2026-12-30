package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Blocks copied from the world, kept outside of the library as an ordinary schematic. Works on any thread. */
public final class ScanFile {
    public static void write(BlockGrid grid, String title, Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        SchematicWriter.write(new SchematicDocument(grid, BlockPos.ORIGIN, Map.of(), List.of(), "OPMatica", ""), title, file);
    }

    public static BlockGrid read(Path file) throws IOException {
        try {
            return SchematicReader.readModel(SchematicReader.readNbt(file), SchematicFormat.LITEMATIC).toGrid();
        } catch (RuntimeException e) {
            throw new IOException("Damaged scan", e);
        }
    }

    private ScanFile() {}
}
