package com.icecheat.opmatica.client.living;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.state.NetworkState;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;

import java.util.function.Consumer;

/** Looks like the connection to a player, but the packets stay inside the game. */
final class LivingConnection extends ClientConnection {
    private final Consumer<Packet<?>> receiver;

    LivingConnection(Consumer<Packet<?>> receiver) {
        super(NetworkSide.SERVERBOUND);
        this.receiver = receiver;
    }

    @Override public void send(Packet<?> packet) { receiver.accept(packet); }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener) { receiver.accept(packet); }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) { receiver.accept(packet); }
    @Override public <T extends PacketListener> void transitionInbound(NetworkState<T> state, T listener) {}
    @Override public void transitionOutbound(NetworkState<?> state) {}
    @Override public void submit(Consumer<ClientConnection> task) {}
    @Override public void flush() {}
    @Override public void tick() {}
    @Override public boolean isOpen() { return true; }
    @Override public boolean isLocal() { return true; }
    @Override public boolean isChannelAbsent() { return false; }
    @Override public void tryDisableAutoRead() {}
    @Override public void handleDisconnection() {}
    @Override public void disconnect(DisconnectionInfo info) {}
    @Override public String getAddressAsString(boolean logIps) { return "schematic"; }
}
