package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.view3d.BlockGrid;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Reads the blocks of a schematic from another player, only to look at them. Commands, chests and creatures in the
 * file are never read, and the limits are the same as those of the server.
 */
public final class SchematicPreview {
    /** Packed size of a file in bytes. */
    public static final int MAX_FILE_SIZE = 1 << 20;
    public static final long MAX_VOLUME = 8L << 20;
    /** Memory for the unpacked file. The server allows 8 MB, which need more as Java objects. */
    private static final long MAX_NBT_BYTES = 128L << 20;

    /** The file is fine, but larger than what is shown or stored. */
    public static final class TooBigException extends IOException {}

    /** Works on any thread. Everything that is wrong with the file ends in an IOException. */
    public static BlockGrid read(byte[] data, SchematicFormat format) throws IOException {
        if (data.length > MAX_FILE_SIZE) throw new TooBigException();
        try {
            NbtCompound root = NbtIo.readCompressed(new ByteArrayInputStream(data), NbtSizeTracker.of(MAX_NBT_BYTES));
            // The size is checked before anything of that size is created.
            if (SchematicReader.claimedVolume(root, format) > MAX_VOLUME) throw new TooBigException();
            VoxelModel model = SchematicReader.readModel(root, format);
            if ((long) model.width() * model.height() * model.length() > MAX_VOLUME) throw new TooBigException();
            return model.toGrid();
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            throw new IOException("Damaged schematic", e);
        }
    }

    private SchematicPreview() {}
}
