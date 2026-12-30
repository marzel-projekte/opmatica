package com.icecheat.opmatica.client.library;

import net.minecraft.SharedConstants;
import net.minecraft.datafixer.TypeReferences;
import net.minecraft.nbt.AbstractNbtNumber;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a schematic contains that this game does not have, because it was made with another version of Minecraft or with
 * other mods.
 *
 * @param newer    the file was made with a newer version of Minecraft
 * @param blocks   names of unknown blocks
 * @param entities names of unknown entities with their number
 * @param items    names of unknown items, for example in chests, with their number
 */
public record VersionGap(boolean newer, Map<String, Integer> blocks, Map<String, Integer> entities, Map<String, Integer> items) {
    public static final VersionGap NONE = new VersionGap(false, Map.of(), Map.of(), Map.of());

    /** Whether something of the schematic cannot be shown. */
    public boolean isMissing() { return !blocks.isEmpty() || !entities.isEmpty() || !items.isEmpty(); }

    static VersionGap of(NbtCompound root, SchematicFormat format, SchematicDocument document) throws IOException {
        int version = version(root, format);
        VersionGap gap = new VersionGap(version > SharedConstants.getGameVersion().dataVersion().id(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>());
        gap.readBlocks(root, format, version);
        for (NbtCompound entity : document.entities()) {
            Passengers.forAll(entity, part -> count(Registries.ENTITY_TYPE, part.getString("id", ""), gap.entities));
            gap.readItems(entity);
        }
        document.blockEntities().values().forEach(gap::readItems);
        return gap;
    }

    private static int version(NbtCompound root, SchematicFormat format) throws IOException {
        return switch (format) {
            case LITEMATIC -> root.getInt("MinecraftDataVersion", 0);
            case SPONGE -> SchematicReader.spongeRoot(root).getInt("DataVersion", 0);
            case STRUCTURE -> root.getInt("DataVersion", 0);
            case LEGACY -> 0;
        };
    }

    private void readBlocks(NbtCompound root, SchematicFormat format, int version) throws IOException {
        switch (format) {
            case LITEMATIC -> {
                NbtCompound regions = root.getCompoundOrEmpty("Regions");
                for (String name : regions.getKeys()) readBlocks(regions.getCompoundOrEmpty(name).getListOrEmpty("BlockStatePalette"), version);
            }
            case SPONGE -> {
                NbtCompound tag = SchematicReader.spongeRoot(root);
                NbtCompound palette = tag.getCompound("Blocks").orElse(tag).getCompoundOrEmpty("Palette");
                for (String key : palette.getKeys()) {
                    NbtCompound block = new NbtCompound();
                    int properties = key.indexOf('[');
                    block.putString("Name", properties < 0 ? key : key.substring(0, properties));
                    readBlock(block, version);
                }
            }
            case STRUCTURE -> readBlocks(root.getListOrEmpty("palette"), version);
            case LEGACY -> {}
        }
    }

    private void readBlocks(NbtList palette, int version) {
        for (NbtElement element : palette) if (element instanceof NbtCompound block) readBlock(block, version);
    }

    private void readBlock(NbtCompound block, int version) {
        count(Registries.BLOCK, SchematicReader.update(TypeReferences.BLOCK_STATE, block, version).getString("Name", ""), blocks);
    }

    /** Items can be anywhere: in chests, in boxes inside of them, in frames, on armor stands and so on. */
    private void readItems(NbtElement data) {
        if (data instanceof NbtList list) {
            list.forEach(this::readItems);
        } else if (data instanceof NbtCompound tag) {
            if (tag.get("id") instanceof NbtString id && tag.get("count") instanceof AbstractNbtNumber) count(Registries.ITEM, id.value(), items);
            for (String key : tag.getKeys()) readItems(tag.get(key));
        }
    }

    private static void count(Registry<?> known, String name, Map<String, Integer> missing) {
        Identifier id = Identifier.tryParse(name);
        if (id != null && known.containsId(id) || name.isEmpty()) return;
        missing.merge(id != null && id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : name, 1, Integer::sum);
    }
}
