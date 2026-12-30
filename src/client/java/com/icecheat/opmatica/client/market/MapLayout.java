package com.icecheat.opmatica.client.market;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;

/**
 * Where the maps of a bundle lie, in sixteenths of a map. The market server only knows their order, so the places travel
 * inside the data of the last map. Older versions of the mod skip them and show the maps in a square as before.
 */
public final class MapLayout {
    /** Size of one map. */
    public static final int UNIT = 16;
    /** Widest and highest arrangement, which is all maps in one row. */
    public static final int MAX_SIZE = MarketOffer.MAX_MAPS * UNIT;
    private static final String KEY = "opmatica_layout";

    private final int[] x, y;
    public final int width, height;

    /** The places are moved so that they begin at zero. */
    public MapLayout(int[] x, int[] y) {
        int left = Arrays.stream(x).min().orElse(0), top = Arrays.stream(y).min().orElse(0);
        this.x = Arrays.stream(x).map(value -> value - left).toArray();
        this.y = Arrays.stream(y).map(value -> value - top).toArray();
        width = Arrays.stream(this.x).max().orElse(0) + UNIT;
        height = Arrays.stream(this.y).max().orElse(0) + UNIT;
    }

    /** Rows of up to three maps, the way offers without own places look. */
    public static MapLayout square(int maps) {
        int columns = maps <= 1 ? 1 : maps <= 4 ? 2 : 3;
        return rows(maps, columns);
    }

    public static MapLayout rows(int maps, int columns) {
        int[] x = new int[maps], y = new int[maps];
        for (int i = 0; i < maps; i++) {
            x[i] = i % columns * UNIT;
            y[i] = i / columns * UNIT;
        }
        return new MapLayout(x, y);
    }

    public int size() { return x.length; }
    public int x(int map) { return x[map]; }
    public int y(int map) { return y[map]; }

    /** Adds the places to the data of a map. */
    String writeTo(String data) throws IOException {
        NbtCompound item = open(data);
        int[] places = new int[2 * size()];
        for (int i = 0; i < size(); i++) {
            places[2 * i] = x[i];
            places[2 * i + 1] = y[i];
        }
        item.putIntArray(KEY, places);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        NbtIo.writeCompressed(item, output);
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }

    /** Reads the places from the data of the last map. Without usable ones, the maps form a square. */
    static MapLayout read(String data, int maps) {
        try {
            int[] places = maps < 2 ? new int[0] : open(data).getIntArray(KEY).orElse(new int[0]);
            if (places.length == 2 * maps && Arrays.stream(places).allMatch(value -> value >= 0 && value <= MAX_SIZE - UNIT)) {
                int[] x = new int[maps], y = new int[maps];
                for (int i = 0; i < maps; i++) {
                    x[i] = places[2 * i];
                    y[i] = places[2 * i + 1];
                }
                return new MapLayout(x, y);
            }
        } catch (IOException | RuntimeException unreadable) {
            // Everyone can upload data, and an offer is still useful without its places.
        }
        return square(maps);
    }

    private static NbtCompound open(String data) throws IOException {
        return NbtIo.readCompressed(new ByteArrayInputStream(Base64.getDecoder().decode(data)), NbtSizeTracker.of(1_000_000L));
    }
}
