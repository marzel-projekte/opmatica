package com.icecheat.opmatica.client.net;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * What the player allows OPMatica to do on the internet. Until the player has accepted a choice nothing is allowed, except
 * for the beta key: without it the mod does not run, and entering one is the permission to check it.
 * {@link Http} checks this before every request, so a switch that is off cannot be bypassed.
 */
public final class Online {
    /** Every kind of request with a switch of its own. The names are stored in the settings. */
    public enum Service {
        /** New versions of OPMatica from Modrinth. First, because it is the only one that begins switched on. */
        UPDATES,
        /** Offers and shops on the server of OPMatica, with sign-in for own ones. */
        MARKET,
        /** Build orders on the same server. */
        ORDERS,
        /** The list of traded items from OPSUCHT. */
        ITEMS,
        /** The download of WorldEdit and the changelog. */
        MODRINTH,
        /** Skins from Mojang for the faces in the interface. */
        SKINS,
        /** Building with others in the same schematic, over a server of OPMatica. */
        TOGETHER,
        /** Reports of problems that the player sends by hand. */
        REPORTS;

        /** Used in translation keys. */
        public String id() { return name().toLowerCase(Locale.ROOT); }
    }

    /** The player has switched this kind of request off. */
    public static final class NotAllowedException extends IOException {
        NotAllowedException(Service[] services) { super("Switched off by the player: " + Arrays.toString(services)); }
    }

    /** Set on the thread that checks the beta key, so that no other request slips through with it. */
    private static final ThreadLocal<Boolean> BETA_KEY = ThreadLocal.withInitial(() -> false);
    private static volatile boolean accepted;
    private static volatile Set<Service> chosen = Set.of();

    /** False until the player has confirmed a choice for the first time. */
    public static boolean isAccepted() { return accepted; }
    /** The position of the switch. It has no effect before the choice is accepted. */
    public static boolean isChosen(Service service) { return chosen.contains(service); }
    public static boolean isAllowed(Service service) { return accepted && chosen.contains(service); }

    public static synchronized void choose(Service service, boolean on) {
        EnumSet<Service> changed = EnumSet.noneOf(Service.class);
        changed.addAll(chosen);
        if (on) changed.add(service);
        else changed.remove(service);
        chosen = Collections.unmodifiableSet(changed);
    }

    public static void accept() { accepted = true; }

    /** @param names stored names. Unknown ones are left out. */
    public static synchronized void restore(boolean wasAccepted, List<String> names) {
        EnumSet<Service> stored = EnumSet.noneOf(Service.class);
        for (Service service : Service.values()) if (names.contains(service.name())) stored.add(service);
        chosen = Collections.unmodifiableSet(stored);
        accepted = wasAccepted;
    }

    public static List<String> chosenNames() { return chosen.stream().map(Service::name).toList(); }

    /** Runs the requests for the beta key. They have to be sent on this thread. */
    public static <T> T forBetaKey(Callable<T> requests) throws Exception {
        BETA_KEY.set(true);
        try {
            return requests.call();
        } finally {
            BETA_KEY.remove();
        }
    }

    /** Throws an exception unless at least one of the services is allowed. */
    public static void require(Service... services) throws NotAllowedException {
        if (BETA_KEY.get()) return;
        for (Service service : services) if (isAllowed(service)) return;
        throw new NotAllowedException(services);
    }

    private Online() {}
}
