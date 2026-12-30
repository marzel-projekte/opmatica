package com.icecheat.opmatica.client.worldedit;

import com.sk89q.worldedit.registry.state.Property;
import com.sk89q.worldedit.util.formatting.text.Component;
import com.sk89q.worldedit.util.formatting.text.TranslatableComponent;
import com.sk89q.worldedit.world.biome.BiomeData;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BlockCategory;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import com.sk89q.worldedit.world.entity.EntityType;
import com.sk89q.worldedit.world.item.ItemCategory;
import com.sk89q.worldedit.world.item.ItemType;
import com.sk89q.worldedit.world.registry.BiomeRegistry;
import com.sk89q.worldedit.world.registry.BlockCategoryRegistry;
import com.sk89q.worldedit.world.registry.BlockMaterial;
import com.sk89q.worldedit.world.registry.BlockRegistry;
import com.sk89q.worldedit.world.registry.EntityRegistry;
import com.sk89q.worldedit.world.registry.ItemCategoryRegistry;
import com.sk89q.worldedit.world.registry.ItemMaterial;
import com.sk89q.worldedit.world.registry.ItemRegistry;
import com.sk89q.worldedit.world.registry.Registries;
import net.minecraft.block.Block;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Identifier;

import java.util.HashSet;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Tells WorldEdit which blocks, items and so on there are, without a server. */
final class GameRegistries implements Registries {
    private static final BlockRegistry BLOCKS = new BlockRegistry() {
        @Override public Component getRichName(BlockType type) { return TranslatableComponent.of(Blocks.block(type).getTranslationKey()); }
        @Override public BlockMaterial getMaterial(BlockType type) { return new Material(Blocks.block(type).getDefaultState()); }
        @Override public Map<String, ? extends Property<?>> getProperties(BlockType type) { return Blocks.properties(type); }
        @Override public OptionalInt getInternalBlockStateId(BlockState state) { return OptionalInt.of(Block.getRawIdFromState(Blocks.toMinecraft(state))); }
    };
    private static final ItemRegistry ITEMS = new ItemRegistry() {
        @Override
        public Component getRichName(ItemType type) {
            return TranslatableComponent.of(net.minecraft.registry.Registries.ITEM.get(Identifier.of(type.id())).getTranslationKey());
        }

        @SuppressWarnings("removal") @Override public ItemMaterial getMaterial(ItemType type) { return null; }
    };
    private static final BiomeRegistry BIOMES = new BiomeRegistry() {
        @Override public Component getRichName(BiomeType type) { return TranslatableComponent.of(Identifier.of(type.id()).toTranslationKey("biome")); }
        @SuppressWarnings("deprecation") @Override public BiomeData getData(BiomeType type) { return null; }
    };
    private static final EntityRegistry ENTITIES = id -> null;
    private static final BlockCategoryRegistry BLOCK_TAGS = id -> tagged(net.minecraft.registry.Registries.BLOCK, id, BlockType.REGISTRY::get);
    private static final ItemCategoryRegistry ITEM_TAGS = id -> tagged(net.minecraft.registry.Registries.ITEM, id, ItemType.REGISTRY::get);

    private static <T, W> Set<W> tagged(Registry<T> registry, String tag, Function<String, W> find) {
        Set<W> found = new HashSet<>();
        for (var entry : registry.iterateEntries(TagKey.of(registry.getKey(), Identifier.of(tag)))) {
            W type = find.apply(registry.getId(entry.value()).toString());
            if (type != null) found.add(type);
        }
        return found;
    }

    /** Has to run before WorldEdit's own lists of blocks are used for the first time. */
    static void fill(DynamicRegistryManager server) {
        names(net.minecraft.registry.Registries.BLOCK, BlockType.REGISTRY::get, id -> BlockType.REGISTRY.register(id,
                new BlockType(id, any -> Blocks.toWorldEdit(Blocks.block(any.getBlockType()).getDefaultState()))));
        names(net.minecraft.registry.Registries.ITEM, ItemType.REGISTRY::get, id -> ItemType.REGISTRY.register(id, new ItemType(id)));
        names(net.minecraft.registry.Registries.ENTITY_TYPE, EntityType.REGISTRY::get, id -> EntityType.REGISTRY.register(id, new EntityType(id)));
        names(server.getOrThrow(RegistryKeys.BIOME), BiomeType.REGISTRY::get, id -> BiomeType.REGISTRY.register(id, new BiomeType(id)));
        tags(net.minecraft.registry.Registries.BLOCK, BlockCategory.REGISTRY::get, id -> BlockCategory.REGISTRY.register(id, new BlockCategory(id)));
        tags(net.minecraft.registry.Registries.ITEM, ItemCategory.REGISTRY::get, id -> ItemCategory.REGISTRY.register(id, new ItemCategory(id)));
    }

    private static void names(Registry<?> registry, Function<String, ?> find, Consumer<String> register) {
        for (Identifier id : registry.getIds()) {
            if (find.apply(id.toString()) == null) register.accept(id.toString());
        }
    }

    private static void tags(Registry<?> registry, Function<String, ?> find, Consumer<String> register) {
        registry.streamTags().map(tag -> tag.getTag().id().toString()).filter(id -> find.apply(id) == null).forEach(register);
    }

    @Override public BlockRegistry getBlockRegistry() { return BLOCKS; }
    @Override public ItemRegistry getItemRegistry() { return ITEMS; }
    @Override public EntityRegistry getEntityRegistry() { return ENTITIES; }
    @Override public BiomeRegistry getBiomeRegistry() { return BIOMES; }
    @Override public BlockCategoryRegistry getBlockCategoryRegistry() { return BLOCK_TAGS; }
    @Override public ItemCategoryRegistry getItemCategoryRegistry() { return ITEM_TAGS; }
}
