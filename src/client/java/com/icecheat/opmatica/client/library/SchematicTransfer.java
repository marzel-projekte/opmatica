package com.icecheat.opmatica.client.library;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Turns a schematic into bytes for another player and back. The bytes are the same as in a litematic. Works on any thread. */
public final class SchematicTransfer {
    private static final long MAX_NBT_BYTES = 512L << 20;
    private static final List<String> PLACE = List.of("x", "y", "z");

    public record Received(SchematicDocument document, String title) {}

    /** @param document must not change any more, so it is usually a copy */
    public static byte[] pack(SchematicDocument document, String title) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(SchematicWriter.toNbt(document, title), bytes);
        return bytes.toByteArray();
    }

    /** The content of a litematic, before it is compressed. {@code document} must not change any more. */
    public static NbtCompound toNbt(SchematicDocument document, String title) { return SchematicWriter.toNbt(document, title); }

    public static Received unpack(byte[] bytes) throws IOException {
        return read(NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtSizeTracker.of(MAX_NBT_BYTES)));
    }

    public static Received read(Path litematic) throws IOException {
        return read(NbtIo.readCompressed(litematic, NbtSizeTracker.of(MAX_NBT_BYTES)));
    }

    private static Received read(NbtCompound root) throws IOException {
        SchematicDocument document = SchematicReader.readDocument(root, SchematicFormat.LITEMATIC);
        document.blockEntities().replaceAll((pos, nbt) -> withoutPlace(nbt));
        return new Received(document,
                root.getCompoundOrEmpty("Metadata").getString("Name", ""));
    }

    /** The content of a block. Files also tell its place in there, which differs when the schematic has grown. */
    public static NbtCompound withoutPlace(NbtCompound data) {
        if (!data.contains("x")) return data;
        NbtCompound content = data.copy();
        PLACE.forEach(content::remove);
        return content;
    }

    private SchematicTransfer() {}
}
