package com.icecheat.opmatica.client.net;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The connection that all requests share. Setting it up takes a while, so it is made for the first request on a worker
 * thread and never while the game starts. The client itself stays private, so that no request can skip {@link Online}.
 */
public final class Http {
    private static final class Holder {
        static final HttpClient CLIENT = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** @param services what the request belongs to. One of them has to be allowed. */
    public static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler, Online.Service... services)
            throws IOException, InterruptedException {
        Online.require(services);
        return Holder.CLIENT.send(request, handler);
    }

    /** Like {@link #send}, but the answer arrives later. */
    public static <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
                                                                   Online.Service... services) throws IOException {
        Online.require(services);
        return Holder.CLIENT.sendAsync(request, handler);
    }

    /** Opens a lasting connection in both directions. It is a single request, whatever is sent through it afterwards. */
    public static CompletableFuture<WebSocket> openSocket(URI address, Map<String, String> headers, WebSocket.Listener listener,
                                                          Online.Service... services) throws IOException {
        Online.require(services);
        WebSocket.Builder builder = Holder.CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10));
        headers.forEach(builder::header);
        return builder.buildAsync(address, listener);
    }

    private Http() {}
}
