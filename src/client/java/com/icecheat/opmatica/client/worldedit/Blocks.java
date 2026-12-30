package com.icecheat.opmatica.client.worldedit;

import com.google.common.collect.ImmutableList;
import com.sk89q.worldedit.registry.state.BooleanProperty;
import com.sk89q.worldedit.registry.state.DirectionalProperty;
import com.sk89q.worldedit.registry.state.EnumProperty;
import com.sk89q.worldedit.registry.state.IntegerProperty;
import com.sk89q.worldedit.registry.state.Property;
import com.sk89q.worldedit.util.Direction;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Translates between the blocks of Minecraft and the ones of WorldEdit. */
final class Blocks {
    private static final Map<net.minecraft.block.BlockState, BlockState> TO_WORLD_EDIT = new IdentityHashMap<>();
    private static final Map<BlockState, net.minecraft.block.BlockState> TO_MINECRAFT = new IdentityHashMap<>();

    static Block block(BlockType type) { return Registries.BLOCK.get(Identifier.of(type.id())); }

    static BlockType type(Block block) { return BlockType.REGISTRY.get(Registries.BLOCK.getId(block).toString()); }

    static Map<String, Property<?>> properties(BlockType type) {
        Map<String, Property<?>> properties = new TreeMap<>();
        for (net.minecraft.state.property.Property<?> property : block(type).getDefaultState().getProperties()) {
            properties.put(property.getName(), property(property));
        }
        return properties;
    }

    private static <T extends Comparable<T>> Property<?> property(net.minecraft.state.property.Property<T> property) {
        String name = property.getName();
        Class<T> type = property.getType();
        ImmutableList.Builder<Object> builder = ImmutableList.builder();
        for (T value : property.getValues()) builder.add(value(property, value));
        ImmutableList<?> values = builder.build();
        if (type == Boolean.class) return new BooleanProperty(name, cast(values));
        if (type == Integer.class) return new IntegerProperty(name, cast(values));
        if (type == net.minecraft.util.math.Direction.class) return new DirectionalProperty(name, cast(values));
        return new EnumProperty(name, cast(values));
    }

    @SuppressWarnings("unchecked")
    private static <T> ImmutableList<T> cast(ImmutableList<?> values) { return (ImmutableList<T>) values; }

    private static <T extends Comparable<T>> Object value(net.minecraft.state.property.Property<T> property, Comparable<?> value) {
        if (value instanceof Boolean || value instanceof Integer) return value;
        if (value instanceof net.minecraft.util.math.Direction direction) return direction(direction);
        return property.name(property.getType().cast(value));
    }

    static Direction direction(net.minecraft.util.math.Direction direction) {
        return Direction.valueOf(direction.asString().toUpperCase(Locale.ROOT));
    }

    static synchronized BlockState toWorldEdit(net.minecraft.block.BlockState state) {
        BlockState known = TO_WORLD_EDIT.get(state);
        if (known != null) return known;
        BlockType type = type(state.getBlock());
        Map<Property<?>, Object> values = new HashMap<>();
        state.getEntries().forEach((property, value) -> values.put(type.getProperty(property.getName()), value(property, value)));
        BlockState result = type.getState(values);
        TO_WORLD_EDIT.put(state, result);
        TO_MINECRAFT.put(result, state);
        return result;
    }

    static synchronized net.minecraft.block.BlockState toMinecraft(BlockState state) {
        net.minecraft.block.BlockState known = TO_MINECRAFT.get(state);
        if (known != null) return known;
        Block block = block(state.getBlockType());
        net.minecraft.block.BlockState result = block.getDefaultState();
        for (Map.Entry<Property<?>, Object> entry : state.getStates().entrySet()) {
            net.minecraft.state.property.Property<?> property = block.getStateManager().getProperty(entry.getKey().name());
            if (property != null) result = with(result, property, entry.getValue().toString().toLowerCase(Locale.ROOT));
        }
        TO_MINECRAFT.put(state, result);
        return result;
    }

    private static <T extends Comparable<T>> net.minecraft.block.BlockState with(net.minecraft.block.BlockState state,
                                                                                 net.minecraft.state.property.Property<T> property, String value) {
        return property.parse(value).map(parsed -> state.with(property, parsed)).orElse(state);
    }

    private Blocks() {}
}
