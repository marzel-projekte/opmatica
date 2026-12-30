package com.icecheat.opmatica.client.net;

import net.fabricmc.fabric.impl.networking.NetworkHandlerExtensions;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.minecraft.network.listener.PacketListener;
import org.slf4j.LoggerFactory;

/** Fabric remembers every packet handler until its connection ends. Handlers that never had a real connection would stay forever. */
public final class FabricSession {
    /**
     * Lets Fabric forget the handler and with it the whole world behind it. Not by a disconnect, because other mods would
     * then believe that the player has left the server.
     */
    public static void end(PacketListener handler) {
        try {
            if (!(handler instanceof NetworkHandlerExtensions known)) return;
            known.getAddon().endSession();
            // The newest handler is remembered once more.
            if (ClientNetworkingImpl.getClientPlayAddon() == known.getAddon()) ClientNetworkingImpl.setClientPlayAddon(null);
        } catch (LinkageError e) {
            // shortcut: this is not a part of Fabric's official interface. With another version only the memory is not freed.
            LoggerFactory.getLogger("OPMatica").warn("The world of a schematic stays in the memory", e);
        }
    }

    private FabricSession() {}
}
