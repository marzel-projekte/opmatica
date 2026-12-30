package com.icecheat.opmatica.client.market;

import com.icecheat.opmatica.client.ui.core.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Locale;
import java.util.Set;

/** Local guard against accidental uploads from singleplayer or another server. */
public final class OpsuchtServerGuard {
    private static final Set<String> OPSUCHT_HOSTS = Set.of(
            "opsucht.net",
            "java.opsucht.net",
            "durchrasten.de",
            "24sucht.net",
            "24sucht.com",
            "24sucht.de",
            "opsucht.de",
            "opsucht.com",
            "duragames.net"
    );
    // Current A records for the official Java SRV target java.opsucht.net.
    private static final Set<String> OPSUCHT_IPS = Set.of(
            "57.129.49.101",
            "57.129.73.198",
            "57.129.85.238",
            "57.129.86.68"
    );
    private static final int JAVA_PORT = 25565;

    static String error(MinecraftClient client) {
        if (client == null || client.isInSingleplayer() || client.world == null) {
            return Ui.t("market.server.not_playing");
        }

        ServerInfo server = client.getCurrentServerEntry();
        if (server == null || client.getNetworkHandler() == null) {
            return Ui.t("market.server.no_connection");
        }

        String configuredHost = extractHost(server.address);
        boolean knownHost = OPSUCHT_HOSTS.contains(configuredHost) || OPSUCHT_IPS.contains(configuredHost);
        SocketAddress address = client.getNetworkHandler().getConnection().getAddress();
        if (!(address instanceof InetSocketAddress socket) || socket.getAddress() == null
                || socket.getPort() != JAVA_PORT) {
            return Ui.t("market.server.unknown_connection");
        }

        String connectedIp = socket.getAddress().getHostAddress();
        if (!knownHost || !OPSUCHT_IPS.contains(connectedIp)) {
            return Ui.t("market.server.other_server");
        }
        return null;
    }

    /** Whether the server list entry points at OPSUCHT, so /markt commands make sense there. */
    public static boolean isOpsucht(MinecraftClient client) {
        if (client == null || client.isInSingleplayer()) return false;
        ServerInfo server = client.getCurrentServerEntry();
        if (server == null) return false;
        String host = extractHost(server.address);
        return OPSUCHT_IPS.contains(host)
                || OPSUCHT_HOSTS.stream().anyMatch(known -> host.equals(known) || host.endsWith("." + known));
    }

    private static String extractHost(String address) {
        if (address == null) return "";
        String host = address.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            if (end >= 0) host = host.substring(1, end);
        } else {
            int colon = host.lastIndexOf(':');
            if (colon >= 0 && host.indexOf(':') == colon) host = host.substring(0, colon);
        }
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host;
    }

    private OpsuchtServerGuard() {}
}
