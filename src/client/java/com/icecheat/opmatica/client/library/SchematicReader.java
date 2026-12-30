package com.icecheat.opmatica.client.library;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.mojang.datafixers.DSL;
import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.datafixer.Schemas;
import net.minecraft.datafixer.TypeReferences;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads schematic files for the library and its previews. Works on any thread and never prints game messages,
 * which is why it does not go through Litematica. Loading into the world still does.
 */
final class SchematicReader {
    /** Protects the game from files that unpack to an absurd size. */
    private static final long MAX_NBT_BYTES = 512L << 20;
    /** The middle of a big painting is this far away from the block that holds it. */
    private static final int MAX_HANGING = 4;
    private static final int MAX_UNPACKED_BLOCKS = 64 << 20;

    // ---- Overview --------------------------------------------------------------------------------------------

    /** Reads size, block count and author. A file that cannot be read is returned as damaged. */
    static SchematicInfo readInfo(Path base, Path file) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        String name = file.getFileName().toString();
        SchematicFormat format = SchematicFormat.of(name);
        if (format == null) throw new IOException("Not a schematic: " + name);
        String title = name.substring(0, name.length() - format.extension.length());
        Path parent = file.getParent();
        String folder = parent != null && parent.startsWith(base)
                ? base.relativize(parent).toString().replace('\\', '/') : "";
        long modified = attributes.lastModifiedTime().toMillis();
        try {
            Overview overview = overview(readNbt(file), format);
            return new SchematicInfo(file, title, folder, format, modified, attributes.size(), overview.width,
                    overview.height, overview.length, overview.blocks, overview.author, false);
        } catch (Exception | StackOverflowError | OutOfMemoryError e) {
            return new SchematicInfo(file, title, folder, format, modified, attributes.size(), 0, 0, 0, -1, "", true);
        }
    }

    private record Overview(int width, int height, int length, long blocks, String author) {}

    private static Overview overview(NbtCompound root, SchematicFormat format) throws IOException {
        int width, height, length;
        long blocks = -1;
        String author = "";
        switch (format) {
            case LITEMATIC -> {
                NbtCompound metadata = root.getCompoundOrEmpty("Metadata");
                NbtCompound regions = root.getCompoundOrEmpty("Regions");
                if (!root.contains("Version") || regions.getKeys().isEmpty()) throw new IOException("Not a litematic");
                for (String name : regions.getKeys()) checkBlockData(regions.getCompoundOrEmpty(name));
                int[] size = xyz(metadata.getCompoundOrEmpty("EnclosingSize"));
                width = Math.abs(size[0]);
                height = Math.abs(size[1]);
                length = Math.abs(size[2]);
                blocks = metadata.getInt("TotalBlocks", -1);
                author = metadata.getString("Author", "");
            }
            case SPONGE -> {
                NbtCompound tag = spongeRoot(root);
                width = unsigned(tag, "Width");
                height = unsigned(tag, "Height");
                length = unsigned(tag, "Length");
                author = tag.getCompoundOrEmpty("Metadata").getString("Author", "");
            }
            case STRUCTURE -> {
                NbtList size = root.getListOrEmpty("size");
                if (!root.contains("blocks")) throw new IOException("Not a structure");
                width = size.getInt(0, 0);
                height = size.getInt(1, 0);
                length = size.getInt(2, 0);
                author = root.getString("author", "");
            }
            default -> {
                if (!root.contains("Blocks")) throw new IOException("Not a schematic");
                width = unsigned(root, "Width");
                height = unsigned(root, "Height");
                length = unsigned(root, "Length");
            }
        }
        if (width <= 0 || height <= 0 || length <= 0) throw new IOException("Schematic without a size");
        return new Overview(width, height, length, blocks, author.equals("?") ? "" : author);
    }

    // ---- Blocks ----------------------------------------------------------------------------------------------

    /** Picture that was stored in the file by its author, or null. */
    static PixelImage readStoredPreview(NbtCompound root) {
        int[] pixels = root.getCompoundOrEmpty("Metadata").getIntArray("PreviewImageData").orElse(new int[0]);
        int side = (int) Math.sqrt(pixels.length);
        if (side < 16 || side > 1024 || side * side != pixels.length) return null;
        return new PixelImage(side, side, pixels);
    }

    static NbtCompound readNbt(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtSizeTracker.of(MAX_NBT_BYTES));
    }

    static VoxelModel readModel(NbtCompound root, SchematicFormat format) throws IOException {
        List<VoxelModel.Region> regions = new ArrayList<>();
        switch (format) {
            case LITEMATIC -> {
                NbtCompound tag = root.getCompoundOrEmpty("Regions");
                for (String name : tag.getKeys()) {
                    regions.add(litematicRegion(tag.getCompoundOrEmpty(name), root.getInt("MinecraftDataVersion", 0)));
                }
            }
            case SPONGE -> regions.add(spongeRegion(spongeRoot(root)));
            case STRUCTURE -> regions.add(structureRegion(root));
            case LEGACY -> regions.add(LegacyBlocks.region(root));
        }
        if (regions.isEmpty()) throw new IOException("Schematic without regions");
        return new VoxelModel(regions);
    }

    /** Reads everything that is needed for editing, including chest contents and entities. */
    static SchematicDocument readDocument(NbtCompound root, SchematicFormat format) throws IOException {
        // Chests and signs of these files have another form, so editing them would lose their content.
        if (format == SchematicFormat.LEGACY) throw new IOException("Files of this format cannot be edited");
        VoxelModel model = readModel(root, format);
        if (!model.fitsGrid()) throw new TooBigException();
        Map<BlockPos, NbtCompound> blockEntities = new HashMap<>();
        List<NbtCompound> entities = new ArrayList<>();
        String author = "", description = "";
        switch (format) {
            case LITEMATIC -> {
                NbtCompound metadata = root.getCompoundOrEmpty("Metadata");
                author = metadata.getString("Author", "");
                description = metadata.getString("Description", "");
                int version = root.getInt("MinecraftDataVersion", 0);
                NbtCompound regions = root.getCompoundOrEmpty("Regions");
                for (String name : regions.getKeys()) {
                    NbtCompound region = regions.getCompoundOrEmpty(name);
                    int[] position = xyz(region.getCompoundOrEmpty("Position")), size = xyz(region.getCompoundOrEmpty("Size"));
                    int[] corner = new int[3];
                    for (int axis = 0; axis < 3; axis++) corner[axis] = position[axis] + Math.min(0, size[axis] + 1);
                    for (NbtElement element : region.getListOrEmpty("TileEntities")) {
                        if (!(element instanceof NbtCompound tag)) continue;
                        // The very first file version stored the data in a separate tag.
                        NbtCompound data = tag.getCompound("TileNBT").orElse(tag);
                        BlockPos pos = new BlockPos(tag.getInt("x", 0) + corner[0] - model.minX,
                                tag.getInt("y", 0) + corner[1] - model.minY, tag.getInt("z", 0) + corner[2] - model.minZ);
                        blockEntities.put(pos, update(TypeReferences.BLOCK_ENTITY, data, version));
                    }
                    for (NbtElement element : region.getListOrEmpty("Entities")) {
                        if (!(element instanceof NbtCompound tag)) continue;
                        NbtCompound data = tag.getCompound("EntityData").orElse(tag);
                        addEntity(entities, data, data.getListOrEmpty("Pos"), position[0] - model.minX,
                                position[1] - model.minY, position[2] - model.minZ, version);
                    }
                }
            }
            case SPONGE -> {
                NbtCompound tag = spongeRoot(root);
                author = tag.getCompoundOrEmpty("Metadata").getString("Author", "");
                int version = tag.getInt("DataVersion", 0);
                NbtCompound blocks = tag.getCompound("Blocks").orElse(tag);
                for (NbtElement element : blocks.getListOrEmpty("BlockEntities")) {
                    if (!(element instanceof NbtCompound entry)) continue;
                    int[] pos = entry.getIntArray("Pos").orElse(new int[0]);
                    if (pos.length != 3) continue;
                    blockEntities.put(new BlockPos(pos[0], pos[1], pos[2]),
                            update(TypeReferences.BLOCK_ENTITY, spongeData(entry), version));
                }
                int[] offset = tag.getInt("Version", 0) >= 3 ? new int[3] : tag.getIntArray("Offset").orElse(new int[3]);
                for (NbtElement element : tag.getListOrEmpty("Entities")) {
                    if (!(element instanceof NbtCompound entry) || offset.length != 3) continue;
                    addEntity(entities, spongeData(entry), entry.getListOrEmpty("Pos"), -offset[0], -offset[1], -offset[2], version);
                }
            }
            default -> {
                author = root.getString("author", "");
                int version = root.getInt("DataVersion", 0);
                for (NbtElement element : root.getListOrEmpty("blocks")) {
                    if (!(element instanceof NbtCompound block) || !block.contains("nbt")) continue;
                    NbtList pos = block.getListOrEmpty("pos");
                    blockEntities.put(new BlockPos(pos.getInt(0, 0), pos.getInt(1, 0), pos.getInt(2, 0)),
                            update(TypeReferences.BLOCK_ENTITY, block.getCompoundOrEmpty("nbt"), version));
                }
                for (NbtElement element : root.getListOrEmpty("entities")) {
                    if (!(element instanceof NbtCompound entry)) continue;
                    addEntity(entities, entry.getCompoundOrEmpty("nbt"), entry.getListOrEmpty("pos"), 0, 0, 0, version);
                }
            }
        }
        BlockGrid grid = model.toGrid();
        blockEntities.keySet().removeIf(pos -> grid.get(pos.getX(), pos.getY(), pos.getZ()) == null);
        Leashes.makeRelative(grid, entities);
        return new SchematicDocument(grid, new BlockPos(model.minX, model.minY, model.minZ), blockEntities, entities,
                author.equals("?") ? "" : author, description);
    }

    /** The size that the file claims to have. */
    static long claimedVolume(NbtCompound root, SchematicFormat format) throws IOException {
        Overview overview = overview(root, format);
        return (long) overview.width * overview.height * overview.length;
    }

    static final class TooBigException extends IOException {}

    /** Sponge files store the id under another name and, since version 3, the data in a tag of its own. */
    private static NbtCompound spongeData(NbtCompound entry) {
        NbtCompound data = entry.getCompound("Data").orElse(entry).copy();
        data.putString("id", entry.getString("Id", ""));
        data.remove("Id");
        data.remove("Pos");
        return data;
    }

    private static void addEntity(List<NbtCompound> entities, NbtCompound data, NbtList position, int dx, int dy, int dz,
                                  int dataVersion) {
        if (position.size() != 3 || data.isEmpty()) return;
        // Together with everything that sits in it.
        NbtCompound entity = update(TypeReferences.ENTITY_TREE, data, dataVersion).copy();
        NbtList moved = new NbtList();
        moved.add(NbtDouble.of(position.getDouble(0, 0) + dx));
        moved.add(NbtDouble.of(position.getDouble(1, 0) + dy));
        moved.add(NbtDouble.of(position.getDouble(2, 0) + dz));
        entity.put("Pos", moved);
        entity.getIntArray("block_pos").filter(block -> block.length == 3).ifPresent(block -> {
            BlockPos place = new BlockPos(block[0] + dx, block[1] + dy, block[2] + dz);
            BlockPos inside = BlockPos.ofFloored(moved.getDouble(0, 0), moved.getDouble(1, 0), moved.getDouble(2, 0));
            // Some files store where it was in the world instead.
            if (!place.isWithinDistance(inside, MAX_HANGING)) place = inside;
            entity.putIntArray("block_pos", new int[]{place.getX(), place.getY(), place.getZ()});
        });
        entities.add(entity);
    }

    static NbtCompound update(DSL.TypeReference type, NbtCompound tag, int dataVersion) {
        int current = SharedConstants.getGameVersion().dataVersion().id();
        if (dataVersion <= 0 || dataVersion >= current) return tag;
        Object updated = Schemas.getFixer().update(type, new Dynamic<>(NbtOps.INSTANCE, tag), dataVersion, current).getValue();
        return updated instanceof NbtCompound compound ? compound : tag;
    }

    private static int bitsFor(int paletteSize) {
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(paletteSize - 1));
    }

    private static void checkBlockData(NbtCompound region) throws IOException {
        int[] size = xyz(region.getCompoundOrEmpty("Size"));
        long volume = Math.abs((long) size[0]) * Math.abs((long) size[1]) * Math.abs((long) size[2]);
        int palette = region.getListOrEmpty("BlockStatePalette").size();
        long[] data = region.getLongArray("BlockStates").orElse(new long[0]);
        if (volume == 0 || palette == 0 || data.length * 64L < volume * bitsFor(palette)) {
            throw new IOException("Incomplete block data");
        }
    }

    private static VoxelModel.Region litematicRegion(NbtCompound region, int dataVersion) throws IOException {
        checkBlockData(region);
        int[] position = xyz(region.getCompoundOrEmpty("Position"));
        int[] size = xyz(region.getCompoundOrEmpty("Size"));
        // A negative size means that the region grows from its position into the negative direction.
        for (int axis = 0; axis < 3; axis++) {
            if (size[axis] < 0) {
                position[axis] += size[axis] + 1;
                size[axis] = -size[axis];
            }
        }
        BlockState[] palette = palette(region.getListOrEmpty("BlockStatePalette"), dataVersion);
        long[] data = region.getLongArray("BlockStates").orElseThrow();
        int bits = bitsFor(palette.length);
        long mask = (1L << bits) - 1;
        // Entries may continue in the next long.
        return new VoxelModel.Region(position[0], position[1], position[2], size[0], size[1], size[2], palette, index -> {
            long bit = index * bits;
            int word = (int) (bit >>> 6), shift = (int) (bit & 63);
            long value = data[word] >>> shift;
            if (shift + bits > 64) value |= data[word + 1] << (64 - shift);
            return (int) (value & mask);
        });
    }

    static NbtCompound spongeRoot(NbtCompound root) throws IOException {
        NbtCompound tag = root.getCompound("Schematic").orElse(root);
        NbtCompound blocks = tag.getCompound("Blocks").orElse(tag);
        if (!blocks.contains("Palette") || !blocks.contains("Data") && !blocks.contains("BlockData")) {
            throw new IOException("Not a Sponge schematic");
        }
        return tag;
    }

    private static VoxelModel.Region spongeRegion(NbtCompound tag) throws IOException {
        NbtCompound blocks = tag.getCompound("Blocks").orElse(tag);
        NbtCompound paletteTag = blocks.getCompoundOrEmpty("Palette");
        int largest = -1;
        for (String state : paletteTag.getKeys()) largest = Math.max(largest, paletteTag.getInt(state, -1));
        if (largest < 0 || largest > 1 << 16) throw new IOException("Bad palette");
        BlockState[] palette = new BlockState[largest + 1];
        for (String state : paletteTag.getKeys()) {
            int index = paletteTag.getInt(state, -1);
            if (index >= 0) palette[index] = state(stateTag(state), tag.getInt("DataVersion", 0));
        }
        byte[] data = blocks.getByteArray("Data").or(() -> blocks.getByteArray("BlockData")).orElseThrow();
        int width = unsigned(tag, "Width"), height = unsigned(tag, "Height"), length = unsigned(tag, "Length");
        int[] indices = new int[volume(width, height, length)];
        int position = 0;
        for (int i = 0; i < indices.length; i++) {
            int value = 0;
            for (int shift = 0; ; shift += 7) {
                if (position >= data.length || shift > 28) throw new IOException("Incomplete block data");
                byte next = data[position++];
                value |= (next & 0x7F) << shift;
                if (next >= 0) break;
            }
            indices[i] = value;
        }
        return new VoxelModel.Region(0, 0, 0, width, height, length, palette, index -> indices[(int) index]);
    }

    /** Turns {@code minecraft:oak_log[axis=y]} into the form that is used in the other formats. */
    private static NbtCompound stateTag(String state) {
        NbtCompound tag = new NbtCompound();
        int bracket = state.indexOf('[');
        tag.putString("Name", bracket < 0 ? state : state.substring(0, bracket));
        if (bracket >= 0 && state.endsWith("]")) {
            NbtCompound properties = new NbtCompound();
            for (String property : state.substring(bracket + 1, state.length() - 1).split(",")) {
                int equals = property.indexOf('=');
                if (equals > 0) properties.putString(property.substring(0, equals), property.substring(equals + 1));
            }
            tag.put("Properties", properties);
        }
        return tag;
    }

    private static VoxelModel.Region structureRegion(NbtCompound root) throws IOException {
        NbtList size = root.getListOrEmpty("size");
        int width = size.getInt(0, 0), height = size.getInt(1, 0), length = size.getInt(2, 0);
        // Structures with several variants store a list of palettes instead of a single one.
        NbtList paletteTag = root.getList("palette").orElseGet(() -> root.getListOrEmpty("palettes").getListOrEmpty(0));
        BlockState[] palette = palette(paletteTag, root.getInt("DataVersion", 0));
        int[] indices = new int[volume(width, height, length)];
        Arrays.fill(indices, -1);
        NbtList blocks = root.getListOrEmpty("blocks");
        for (int i = 0; i < blocks.size(); i++) {
            NbtCompound block = blocks.getCompoundOrEmpty(i);
            NbtList position = block.getListOrEmpty("pos");
            int x = position.getInt(0, -1), y = position.getInt(1, -1), z = position.getInt(2, -1);
            if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) {
                throw new IOException("Block outside of the structure");
            }
            indices[(y * length + z) * width + x] = block.getInt("state", -1);
        }
        return new VoxelModel.Region(0, 0, 0, width, height, length, palette, index -> indices[(int) index]);
    }

    private static BlockState[] palette(NbtList list, int dataVersion) {
        BlockState[] palette = new BlockState[list.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = state(list.getCompoundOrEmpty(i), dataVersion);
        return palette;
    }

    /** Reads a block and translates names from older Minecraft versions with Minecraft's own converter. */
    static BlockState state(NbtCompound tag, int dataVersion) {
        tag = update(TypeReferences.BLOCK_STATE, tag, dataVersion);
        BlockState state = NbtHelper.toBlockState(Registries.BLOCK, tag);
        Identifier id = Identifier.tryParse(tag.getString("Name", ""));
        // Blocks that this version does not know are still shown as something solid.
        boolean unknown = state.isAir() && (id == null || !id.getPath().endsWith("air"));
        return unknown ? Blocks.STONE.getDefaultState() : state;
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------

    static int volume(int width, int height, int length) throws IOException {
        long volume = (long) width * height * length;
        if (width <= 0 || height <= 0 || length <= 0 || volume > MAX_UNPACKED_BLOCKS) {
            throw new IOException("Unusable size " + width + "x" + height + "x" + length);
        }
        return (int) volume;
    }

    private static int[] xyz(NbtCompound tag) {
        return new int[]{tag.getInt("x", 0), tag.getInt("y", 0), tag.getInt("z", 0)};
    }

    static int unsigned(NbtCompound tag, String key) {
        return tag.getShort(key, (short) 0) & 0xFFFF;
    }

    private SchematicReader() {}
}
