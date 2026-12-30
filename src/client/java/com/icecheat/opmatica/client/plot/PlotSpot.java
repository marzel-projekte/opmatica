package com.icecheat.opmatica.client.plot;

import net.minecraft.util.math.BlockPos;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a plot that was copied from the server really stands. It is kept as the description of the schematic, so it
 * stays when the file is renamed, copied or edited.
 *
 * @param server the citybuild server
 * @param origin where the origin of a placement has to be
 */
public record PlotSpot(String server, BlockPos origin) {
    private static final Pattern TEXT = Pattern.compile("OPMatica Plot (\\w{1,16}) @ (-?\\d{1,8}) (-?\\d{1,4}) (-?\\d{1,8})");
    /** The world border of Minecraft. */
    private static final int LIMIT = 29_999_000;

    /** Reads the description of a schematic. Returns null for everything that is not a copied plot. */
    public static PlotSpot of(String description) {
        Matcher text = TEXT.matcher(description == null ? "" : description);
        if (!text.matches()) return null;
        BlockPos origin = new BlockPos(Integer.parseInt(text.group(2)), Integer.parseInt(text.group(3)), Integer.parseInt(text.group(4)));
        return Math.abs(origin.getX()) > LIMIT || Math.abs(origin.getZ()) > LIMIT ? null : new PlotSpot(text.group(1), origin);
    }

    public String description() { return "OPMatica Plot " + server + " @ " + origin.getX() + " " + origin.getY() + " " + origin.getZ(); }
}
