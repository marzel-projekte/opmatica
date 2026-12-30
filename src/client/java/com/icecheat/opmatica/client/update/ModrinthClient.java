package com.icecheat.opmatica.client.update;

import com.icecheat.opmatica.client.net.Http;
import com.icecheat.opmatica.client.net.Online;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Talks to Modrinth and accepts only files that are exactly what was announced. */
final class ModrinthClient {
    static final String PAGE = "https://modrinth.com/mod/opmatica";
    private static final URI DOWNLOADS = URI.create("https://cdn.modrinth.com");
    private static final URI VERSIONS = URI.create("https://api.modrinth.com/v2/project/opmatica/version");
    private static final long MAX_SIZE = 50L * 1024 * 1024;

    private final URI versions;
    private final URI downloads;
    private final Online.Service service;
    private final String userAgent;

    /** @param service the switch that has to be on for these requests */
    ModrinthClient(Online.Service service) { this(VERSIONS, DOWNLOADS, service, ModUpdate.installedVersion()); }

    /**
     * @param downloads every file has to come from this server
     * @param version   the running version of OPMatica, Modrinth wants to know who is asking
     */
    ModrinthClient(URI versions, URI downloads, Online.Service service, String version) {
        this.versions = versions;
        this.downloads = downloads;
        this.service = service;
        this.userAgent = "OPMatica/" + version + " (" + PAGE + ")";
    }

    /** Downloads the file of a release. Its address, name, size and checksum have to be right. */
    byte[] download(ModrinthRelease release) throws IOException, InterruptedException {
        // A replaced file keeps its address. The checksum in it keeps the old one from being taken out of a cache.
        URI source = URI.create(release.url() + "?sha512=" + release.sha512());
        if (!downloads.getScheme().equals(source.getScheme()) || !downloads.getAuthority().equals(source.getAuthority())) {
            throw new IOException("Unexpected download address " + source);
        }
        if (!release.fileName().matches("[A-Za-z0-9][A-Za-z0-9 ._+-]*\\.jar")) {
            throw new IOException("Unexpected file name " + release.fileName());
        }
        if (release.size() <= 0 || release.size() > MAX_SIZE) throw new IOException("Unexpected size " + release.size());
        byte[] content = get(source, 180);
        if (content.length != release.size() || !sha512(content).equalsIgnoreCase(release.sha512())) {
            throw new IOException("The downloaded file is damaged");
        }
        return content;
    }

    /** All published versions of OPMatica with their changelogs, as JSON. */
    byte[] versions() throws IOException, InterruptedException { return get(versions, 15); }

    private byte[] get(URI address, int seconds) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(address).header("User-Agent", userAgent).GET().build();
        CompletableFuture<HttpResponse<byte[]>> answer = Http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray(), service);
        try {
            HttpResponse<byte[]> response = answer.get(seconds, TimeUnit.SECONDS);
            if (response.statusCode() != 200) throw new IOException(address.getHost() + " returned HTTP " + response.statusCode());
            return response.body();
        } catch (ExecutionException e) {
            throw new IOException(address.getHost() + " could not be reached", e.getCause());
        } catch (TimeoutException e) {
            answer.cancel(true);
            throw new IOException(address.getHost() + " did not answer in time", e);
        }
    }

    /** Never replaces an existing file. */
    static void move(Path from, Path to) throws IOException {
        if (Files.exists(to)) throw new IOException(to.getFileName() + " exists already");
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    static String sha512(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
