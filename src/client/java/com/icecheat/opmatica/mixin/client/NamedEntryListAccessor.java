package com.icecheat.opmatica.mixin.client;

import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.registry.entry.RegistryEntryOwner;
import net.minecraft.registry.tag.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** A list of the entries of one tag that does not belong to the registry itself. */
@Mixin(RegistryEntryList.Named.class)
public interface NamedEntryListAccessor {
    @Invoker("<init>")
    static <T> RegistryEntryList.Named<T> opmatica$create(RegistryEntryOwner<T> owner, TagKey<T> tag) { throw new AssertionError(); }

    @Invoker("setEntries") <T> void opmatica$setEntries(List<RegistryEntry<T>> entries);
}
