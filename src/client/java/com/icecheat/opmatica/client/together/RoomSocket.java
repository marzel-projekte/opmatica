package com.icecheat.opmatica.client.together;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * One lasting connection to a room. That is a single request, however long it stays open. Messages are read on a network
 * thread and handed over in their order.
 */
final class RoomSocket implements WebSocket.Listener {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** Signs of life are free at Cloudflare. Without them a router would close the connection of players who do nothing. */
    private static final int PING_SECONDS = 25;
    private static final long DEAD_NANOS = 70_000_000_000L;
    private static final int MAX_MESSAGE = 1 << 20;
    static final int LOST = 1006, BAD_MESSAGE = 4400;

    /** Called on a network thread. */
    interface Receiver {
        void received(Wire.Message message);
        /** Called once. The code is that of the server, or {@link #LOST}. */
        void closed(int code);
    }

    private final Receiver receiver;
    private final StringBuilder text = new StringBuilder();
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private volatile WebSocket socket;
    private volatile long heard = System.nanoTime();
    private CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
    private ScheduledFuture<?> pings;
    private boolean closed;

    private RoomSocket(Receiver receiver) { this.receiver = receiver; }

    /** The future fails with a {@link java.net.http.WebSocketHandshakeException} when the room refuses the player. */
    static CompletableFuture<RoomSocket> open(URI address, String token, Receiver receiver) throws IOException {
        RoomSocket result = new RoomSocket(receiver);
        return Http.openSocket(address, Map.of("Authorization", "Bearer " + token), result, Online.Service.TOGETHER).thenApply(socket -> {
            result.start(socket);
            return result;
        });
    }

    private synchronized void start(WebSocket opened) {
        socket = opened;
        if (!closed) pings = OPMaticaClient.getNetworkExecutor().scheduleWithFixedDelay(this::ping, PING_SECONDS, PING_SECONDS, TimeUnit.SECONDS);
    }

    private void ping() {
        if (System.nanoTime() - heard > DEAD_NANOS) {
            socket.abort();
            end(LOST);
        } else {
            enqueue(() -> socket.sendPing(ByteBuffer.allocate(0)));
        }
    }

    void send(byte[] message) { enqueue(() -> socket.sendBinary(ByteBuffer.wrap(message), true)); }

    void send(String message) { enqueue(() -> socket.sendText(message, true)); }

    /** Java allows only one message on its way at a time. */
    private synchronized void enqueue(java.util.function.Supplier<CompletableFuture<?>> action) {
        if (closed) return;
        sending = sending.thenCompose(ignored -> action.get());
        sending.exceptionally(problem -> {
            end(LOST);
            return null;
        });
    }

    /** Says goodbye. The receiver hears nothing any more. */
    void close() {
        synchronized (this) {
            enqueue(() -> socket.sendClose(WebSocket.NORMAL_CLOSURE, ""));
            closed = true;
            if (pings != null) pings.cancel(false);
        }
        WebSocket ending = socket;
        // The server answers at once. A connection that is dead anyway does not have to.
        CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS, OPMaticaClient.getNetworkExecutor()).execute(ending::abort);
    }

    private void end(int code) {
        synchronized (this) {
            if (closed) return;
            closed = true;
            if (pings != null) pings.cancel(false);
        }
        receiver.closed(code);
    }

    private synchronized boolean isClosed() { return closed; }

    // ---- WebSocket.Listener ----------------------------------------------------------------------------------

    @Override
    public CompletionStage<?> onText(WebSocket from, CharSequence part, boolean last) {
        heard = System.nanoTime();
        text.append(part);
        if (last) {
            String message = text.toString();
            text.setLength(0);
            handle(from, () -> Wire.read(message));
        }
        from.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket from, ByteBuffer part, boolean last) {
        heard = System.nanoTime();
        byte[] copy = new byte[part.remaining()];
        part.get(copy);
        if (bytes.size() + copy.length > MAX_MESSAGE) {
            from.abort();
            end(BAD_MESSAGE);
            return null;
        }
        bytes.writeBytes(copy);
        if (last) {
            byte[] message = bytes.toByteArray();
            bytes.reset();
            handle(from, () -> Wire.read(message));
        }
        from.request(1);
        return null;
    }

    private interface Reader {
        Wire.Message read() throws IOException;
    }

    private void handle(WebSocket from, Reader reader) {
        if (isClosed()) return;
        try {
            Wire.Message message = reader.read();
            if (message != null) receiver.received(message);
        } catch (IOException | RuntimeException e) {
            // Leaving out blocks would make the schematics of the players differ.
            LOGGER.warn("A message of the room could not be read", e);
            from.abort();
            end(BAD_MESSAGE);
        }
    }

    @Override
    public CompletionStage<?> onPong(WebSocket from, ByteBuffer message) {
        heard = System.nanoTime();
        from.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket from, int code, String reason) {
        end(code);
        return null;
    }

    @Override public void onError(WebSocket from, Throwable problem) { end(LOST); }
}
