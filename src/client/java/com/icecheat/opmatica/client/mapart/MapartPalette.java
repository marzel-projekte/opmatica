package com.icecheat.opmatica.client.mapart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.registry.Registries;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * All colours a map can show and the blocks that produce them. The data and the presets come from MapartCraft
 * (https://github.com/rebane2001/mapartcraft, GPL-3.0) and are extended with newer blocks.
 */
public final class MapartPalette {
    public static final int NONE = -1;
    private static final String FILE = "/assets/opmatica/mapart/palette.json";

    public enum Preset { RECOMMENDED, EVERYTHING, CARPETS, GREYSCALE, EMPTY }

    /** @param needsSupport the block falls, flows or breaks without another block below it */
    public record Choice(BlockState state, String since, boolean needsSupport, boolean burns) {}

    /** One base colour. {@code tones} holds RGB values by {@link Tone}. */
    public record Entry(int mapColor, int[] tones, List<Choice> choices, int[] presets) {}

    private final List<Entry> entries;
    private final List<String> versions;
    /** Position in {@link #versions}. The pages ask for it hundreds of times in every frame. */
    private final Map<String, Integer> ages = new HashMap<>();

    private MapartPalette(List<Entry> entries) {
        this.entries = entries;
        TreeSet<String> found = new TreeSet<>(Comparator.comparing(MapartPalette::parts, Arrays::compare));
        entries.forEach(entry -> entry.choices().forEach(choice -> found.add(choice.since())));
        versions = List.copyOf(found);
        for (int i = 0; i < versions.size(); i++) ages.put(versions.get(i), i);
    }

    public List<Entry> entries() { return entries; }

    /** Versions that added blocks of the palette, the oldest first. */
    public List<String> versions() { return versions; }

    public boolean available(Choice choice, int version) {
        return ages.get(choice.since()) <= version;
    }

    /** Chosen block per colour, or {@link #NONE}. */
    public int[] preset(Preset preset) {
        int[] selection = new int[entries.size()];
        for (int i = 0; i < selection.length; i++) {
            selection[i] = preset == Preset.EMPTY ? NONE : entries.get(i).presets()[preset.ordinal()];
        }
        return selection;
    }

    /** Replaces blocks that are too new by the first available one of the same colour. */
    public int[] adapt(int[] selection, int version) {
        int[] result = selection.clone();
        for (int i = 0; i < result.length; i++) {
            List<Choice> choices = entries.get(i).choices();
            if (result[i] == NONE || available(choices.get(result[i]), version)) continue;
            result[i] = NONE;
            for (int k = 0; k < choices.size() && result[i] == NONE; k++) {
                if (available(choices.get(k), version)) result[i] = k;
            }
        }
        return result;
    }

    private static int[] parts(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }

    private static MapartPalette loaded;

    /** Reads the file only once, because nothing ever changes the palette. Works on any thread. */
    public static synchronized MapartPalette load() throws IOException {
        if (loaded == null) loaded = read();
        return loaded;
    }

    private static MapartPalette read() throws IOException {
        try (InputStream in = MapartPalette.class.getResourceAsStream(FILE)) {
            if (in == null) throw new IOException("Missing " + FILE);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            List<Entry> entries = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("colors")) entries.add(readEntry(element.getAsJsonObject()));
            return new MapartPalette(List.copyOf(entries));
        }
    }

    private static Entry readEntry(JsonObject json) {
        int[] tones = new int[Tone.values().length];
        for (Tone tone : Tone.values()) tones[tone.ordinal()] = Integer.parseInt(json.get(tone.key).getAsString(), 16);
        List<Choice> choices = new ArrayList<>();
        JsonArray blocks = json.getAsJsonArray("blocks");
        // A block that does not exist in this game must not shift the numbers of the presets.
        int[] positions = new int[blocks.size()];
        for (int i = 0; i < positions.length; i++) {
            JsonArray block = blocks.get(i).getAsJsonArray();
            BlockState state = parse(block.get(0).getAsString());
            positions[i] = state == null ? NONE : choices.size();
            if (state != null) {
                choices.add(new Choice(state, block.get(1).getAsString(), block.get(2).getAsInt() == 1, block.get(3).getAsInt() == 1));
            }
        }
        int[] presets = new int[Preset.values().length - 1];
        for (int i = 0; i < presets.length; i++) {
            int position = json.get(Preset.values()[i].name().toLowerCase(Locale.ROOT)).getAsInt();
            presets[i] = position == NONE ? NONE : positions[position];
        }
        return new Entry(json.get("map").getAsInt(), tones, List.copyOf(choices), presets);
    }

    private static BlockState parse(String text) {
        try {
            return BlockArgumentParser.block(Registries.BLOCK, text, false).blockState();
        } catch (CommandSyntaxException e) {
            return null;
        }
    }

    /** Blocks that can stand below others. */
    public static List<Block> supportBlocks() {
        return List.of(Blocks.NETHERRACK, Blocks.COBBLESTONE, Blocks.DIRT,
                Blocks.STONE, Blocks.COBBLED_DEEPSLATE, Blocks.GLASS);
    }
}
