package com.icecheat.opmatica.client.editor;

import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;

import java.util.Comparator;
import java.util.List;

/**
 * Finds what belongs together when one material takes the place of another: with stone that becomes quartz, stone
 * stairs become quartz stairs. The game has no such list for all blocks, but their names follow the same pattern.
 */
public final class BlockFamily {
    private static final List<String> VARIANTS = List.of("_planks", "_stairs", "_slab", "_wall", "_fence", "_fence_gate", "_door",
            "_trapdoor", "_button", "_pressure_plate", "_sign", "_wall_sign", "_hanging_sign", "_wall_hanging_sign", "_shelf",
            "_leaves", "_sapling", "_log", "_wood", "_stem", "_hyphae");
    private static final String STRIPPED = "stripped_";

    private final Block from, to;
    private final String fromName, toName;
    private final boolean colors;

    public BlockFamily(Block from, Block to) {
        this.from = from;
        this.to = to;
        String first = path(from), second = path(to), firstColor = color(first), secondColor = color(second);
        colors = firstColor != null && secondColor != null
                && first.substring(firstColor.length()).equals(second.substring(secondColor.length()));
        fromName = colors ? firstColor : material(first);
        toName = colors ? secondColor : material(second);
    }

    /** What the block becomes, or null when it is not a variant or the new material does not have it. */
    public Block counterpart(Block block) {
        if (block == from) return to;
        String path = path(block);
        if (colors) return path.startsWith(fromName + "_") ? find(toName + path.substring(fromName.length())) : null;
        String prefix = path.startsWith(STRIPPED) ? STRIPPED : "";
        String name = path.substring(prefix.length());
        if (!name.startsWith(fromName)) return null;
        String variant = name.substring(fromName.length());
        if (!VARIANTS.contains(variant)) return null;
        Block found = find(prefix + toName + variant);
        if (found != null) return found;
        // The trunks of nether trees have other names.
        return switch (variant) {
            case "_log" -> find(prefix + toName + "_stem");
            case "_wood" -> find(prefix + toName + "_hyphae");
            case "_stem" -> find(prefix + toName + "_log");
            case "_hyphae" -> find(prefix + toName + "_wood");
            default -> null;
        };
    }

    private static String path(Block block) { return Registries.BLOCK.getId(block).getPath(); }

    private static Block find(String path) { return Registries.BLOCK.getOptionalValue(Identifier.ofVanilla(path)).orElse(null); }

    private static String color(String path) {
        String found = null;
        for (DyeColor color : DyeColor.values()) {
            if (path.startsWith(color.asString() + "_")) found = color.asString();
        }
        return found;
    }

    private static String material(String path) {
        String name = path.startsWith(STRIPPED) ? path.substring(STRIPPED.length()) : path;
        String variant = VARIANTS.stream().filter(name::endsWith).max(Comparator.comparingInt(String::length)).orElse(null);
        if (variant != null) return name.substring(0, name.length() - variant.length());
        if (name.endsWith("_block")) return name.substring(0, name.length() - 6);
        // stone_bricks and stone_brick_stairs
        return name.endsWith("bricks") || name.endsWith("tiles") ? name.substring(0, name.length() - 1) : name;
    }
}
