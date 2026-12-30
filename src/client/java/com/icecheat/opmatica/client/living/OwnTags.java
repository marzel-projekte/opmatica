package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.mixin.client.NamedEntryListAccessor;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.registry.tag.TagGroupLoader;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.resource.ResourceManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Minecraft's tags of one registry, kept beside it. The whole game shares the tags of blocks and items, and there they
 * belong to the server that the player is connected to. Recipes, enchantments and so on of a {@link LivingData} use these.
 */
final class OwnTags<T> implements Registry.PendingTagLoad<T> {
    private final Registry<T> registry;
    private final Map<TagKey<T>, RegistryEntryList.Named<T>> tags = new HashMap<>();

    private OwnTags(Registry<T> registry, ResourceManager resources) {
        this.registry = registry;
        TagGroupLoader<RegistryEntry<T>> loader = new TagGroupLoader<>((id, required) -> registry.getEntry(id), RegistryKeys.getTagPath(registry.getKey()));
        loader.buildGroup(loader.loadTags(resources)).forEach((id, entries) -> {
            TagKey<T> key = TagKey.of(registry.getKey(), id);
            RegistryEntryList.Named<T> list = NamedEntryListAccessor.opmatica$create(registry, key);
            ((NamedEntryListAccessor) list).opmatica$setEntries(entries);
            tags.put(key, list);
        });
    }

    static List<Registry.PendingTagLoad<?>> load(DynamicRegistryManager registries, ResourceManager resources) {
        List<Registry.PendingTagLoad<?>> loads = new ArrayList<>();
        registries.streamAllRegistries().forEach(entry -> {
            OwnTags<?> own = new OwnTags<>(entry.value(), resources);
            if (own.size() > 0) loads.add(own);
        });
        return loads;
    }

    @Override public RegistryKey<? extends Registry<? extends T>> getKey() { return registry.getKey(); }

    @Override
    public RegistryWrapper.Impl<T> getLookup() {
        return new RegistryWrapper.Impl.Delegating<>() {
            @Override public RegistryWrapper.Impl<T> getBase() { return registry; }
            @Override public Optional<RegistryEntryList.Named<T>> getOptional(TagKey<T> tag) { return Optional.ofNullable(tags.get(tag)); }
            @Override public Stream<RegistryEntryList.Named<T>> getTags() { return tags.values().stream(); }
        };
    }

    /** They never replace the tags of the game. */
    @Override public void apply() {}

    @Override public int size() { return tags.size(); }
}
