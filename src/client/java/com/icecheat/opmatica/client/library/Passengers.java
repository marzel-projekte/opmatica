package com.icecheat.opmatica.client.library;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;

import java.util.function.Consumer;

/**
 * Entities that sit in another one, for example a boat in a minecart. They are saved inside of it, and other mods leave
 * their position as it was in the world where the schematic was made. Only the one of the outermost entity counts.
 */
public final class Passengers {
    public static final String KEY = "Passengers";

    /** Does something with an entity and with everything that sits in it. */
    public static void forAll(NbtCompound entity, Consumer<NbtCompound> action) {
        action.accept(entity);
        for (NbtElement passenger : entity.getListOrEmpty(KEY)) if (passenger instanceof NbtCompound inner) forAll(inner, action);
    }

    private Passengers() {}
}
