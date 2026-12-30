package com.icecheat.opmatica.client.report;

import java.util.Collection;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Removes everything from a text that is nobody's business. It rather removes too much than too little. */
final class Redactor {
    private static final int CASE = Pattern.CASE_INSENSITIVE;
    private static final String SECRET = "<entfernt>";

    private record Rule(Pattern pattern, String replacement) {
        Rule(String regex, String replacement) { this(Pattern.compile(regex, CASE), replacement); }
    }

    /** In this order, because an address can contain a secret. */
    private static final Rule[] RULES = {
            new Rule("\\beyJ[\\w-]+\\.[\\w-]*(\\.[\\w-]*)?", SECRET),
            new Rule("\\b(Bearer|Basic)\\s+\\S+", "$1 " + SECRET),
            new Rule("(--?[\\w.-]*(?:token|password|secret|key|uuid|xuid|clientid)[\\w.-]*\\s+)\\S+", "$1" + SECRET),
            new Rule("([\\w.-]*(?:token|passw(?:or)?d|passwort|pwd|secret|api[_-]?key|authorization|cookie|session[_-]?id)[\\w.-]*[\"']?\\s*[:=]\\s*)"
                    + "(\"[^\"]*\"|'[^']*'|[^\\s,;)}\\]]+)", "$1" + SECRET),
            new Rule("://[^/\\s@]+@", "://" + SECRET + "@"),
            new Rule("(\\bhttps?://[^\\s?\"']+)\\?[^\\s\"']+", "$1?" + SECRET),
            new Rule("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", "<e-mail>"),
            new Rule("\\bOPM(-[A-Z0-9]{4}){3}\\b", SECRET),
            new Rule("\\b[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b", "<uuid>"),
            new Rule("\\b[0-9a-f]{32,}\\b", SECRET),
            // Random characters, but not the long names of classes and methods.
            new Rule("(?<![\\w-])(?=[\\w-]*[0-9])(?-i:(?=[\\w-]*[a-z])(?=[\\w-]*[A-Z]))[\\w-]{40,}", SECRET),
            new Rule("(?<![\\w.])(\\d{1,3}\\.){3}\\d{1,3}(?![\\w.])(:\\d{1,5})?", "<ip>"),
            new Rule("(?<![\\w:.])(([0-9a-f]{1,4}:){4,7}[0-9a-f]{1,4}|([0-9a-f]{1,4}:)+(:[0-9a-f]{1,4})+|::([0-9a-f]{1,4}:)*[0-9a-f]{1,4}|([0-9a-f]{1,4}:)+:)(?![\\w:])", "<ip>"),
            new Rule("([A-Z]:[\\\\/]+Users[\\\\/]+|/home/|/Users/)[^\\\\/\\r\\n\"':]+", "$1<name>"),
            // Entities in a crash report: Class['Name'/id, ...]
            new Rule("\\['[^']*'/", "['<name>'/"),
    };

    private final Pattern names;

    /** @param names players and the like. They are removed wherever they stand as a word of their own. */
    Redactor(Collection<String> names) {
        String all = names.stream().filter(name -> name.length() > 2).map(Pattern::quote).collect(Collectors.joining("|"));
        this.names = all.isEmpty() ? null : Pattern.compile("(?<!\\w)(" + all + ")(?!\\w)", CASE | Pattern.UNICODE_CASE);
    }

    String clean(String text) {
        for (Rule rule : RULES) text = rule.pattern.matcher(text).replaceAll(rule.replacement);
        return names == null ? text : names.matcher(text).replaceAll("<name>");
    }
}
