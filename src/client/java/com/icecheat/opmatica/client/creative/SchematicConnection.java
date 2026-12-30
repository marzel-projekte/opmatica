package com.icecheat.opmatica.client.creative;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.packet.Packet;

import java.util.function.Consumer;

/** Looks like the connection to a server, but every packet ends in the schematic. */
final class SchematicConnection extends ClientConnection {
    private final Consumer<Packet<?>> receiver;

    SchematicConnection(Consumer<Packet<?>> receiver) {
        super(NetworkSide.CLIENTBOUND);
        this.receiver = receiver;
    }

    @Override public void send(Packet<?> packet) { receiver.accept(packet); }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener) { receiver.accept(packet); }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) { receiver.accept(packet); }
    @Override public void submit(Consumer<ClientConnection> task) {}
    @Override public void flush() {}
    @Override public void tick() {}
    @Override public boolean isOpen() { return true; }
    @Override public boolean isChannelAbsent() { return false; }
    @Override public void handleDisconnection() {}
    @Override public String getAddressAsString(boolean logIps) { return "schematic"; }

    /** Minecraft asks for this before it leaves a server, for example with the button in its menu. */
    @Override public void disconnect(DisconnectionInfo info) { CreativeMode.disconnect(info); }
}
