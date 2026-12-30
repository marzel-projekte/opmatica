package com.icecheat.opmatica.client.plot;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the server answers to "/p i".
 *
 * @param plotX    number of the plot, for merged plots of the one that stands for all of them
 * @param builders the owners and everybody they trust
 */
record PlotInfo(int plotX, int plotZ, List<String> builders) {
    private static final Pattern ID = Pattern.compile("(?m)^\\s*ID:\\s*(-?\\d{1,7});(-?\\d{1,7})\\s*$");
    private static final Pattern BUILDERS = Pattern.compile("(?m)^\\s*(?:Besitzer|Vertraut|Owner|Trusted):(.*)$");
    private static final Pattern SIZE = Pattern.compile("(?i)Plot-Größe:\\s*(\\d{1,4})(?!\\d)");
    /** The answer to "/p limit" begins with this in a message of its own. */
    static final String LIMIT_TITLE = "Plot-Limit Information";
    /** Stands for everybody. */
    private static final String ALL = "*";

    /** Reads the whole answer without colours, or returns null when it is something else. */
    static PlotInfo read(String text) {
        Matcher id = ID.matcher(text);
        if (!id.find()) return null;
        List<String> builders = BUILDERS.matcher(text).results()
                .flatMap(line -> Arrays.stream(line.group(1).split(","))).map(String::strip).filter(name -> !name.isEmpty()).toList();
        return new PlotInfo(Integer.parseInt(id.group(1)), Integer.parseInt(id.group(2)), builders);
    }

    /** Whether the player may build there at any time. Members may only while the owner is online, so they do not count. */
    boolean mayBuild(String player) { return builders.stream().anyMatch(name -> name.equals(ALL) || name.equalsIgnoreCase(player)); }

    /** The number of merged plots in the answer to "/p limit", or 0 when it is something else. */
    static int readSize(String text) {
        Matcher size = SIZE.matcher(text);
        return size.find() ? Integer.parseInt(size.group(1)) : 0;
    }
}
