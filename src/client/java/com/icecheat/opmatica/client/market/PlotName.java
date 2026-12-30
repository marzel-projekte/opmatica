package com.icecheat.opmatica.client.market;

import java.util.regex.Pattern;

/** The part of {@code /p h name 21} behind the command. Players often type the command into the field as well. */
public final class PlotName {
    /**
     * Everything up to the name. With "/p" in front the name may follow the h without a space. Without it, "ph" and "h" only
     * count when a name comes after them, so that names such as "Phil" or "hans" stay whole.
     */
    private static final Pattern COMMAND = Pattern.compile(
            "(?i)^(?:/+\\s*(?:p|plot)\\s*(?:home(?:\\s+|$)|h\\s*)|(?:p|plot)\\s+(?:home(?:\\s+|$)|h\\s*)|/*\\s*(?:ph|h)\\s+(?=\\D))");

    /** Removes the command, also when it is there more than once. Empty when there is no name. */
    public static String clean(String input) {
        String name = input.strip();
        while (true) {
            String rest = COMMAND.matcher(name).replaceFirst("").strip();
            if (rest.equals(name)) return name.replaceAll("\\s+", " ");
            name = rest;
        }
    }

    private PlotName() {}
}
