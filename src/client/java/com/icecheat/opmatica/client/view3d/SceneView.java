package com.icecheat.opmatica.client.view3d;

import com.icecheat.opmatica.client.image.PixelImage;

import java.util.concurrent.CompletableFuture;

/**
 * Keeps a picture of a scene up to date without holding up the game. While something moves, the picture is drawn
 * with as many pixels as the computer manages in a short time, and once more in full when everything is still.
 */
public final class SceneView {
    private static final double TARGET_SECONDS = 0.022;
    private static final int MIN_PIXELS = 120 * 80;
    private static final int MAX_PIXELS = 1_800_000;
    private static final long STILL_NANOS = 90_000_000L;

    private record Drawn(PixelImage image, double secondsPerPixel) {}

    private PixelImage shown;
    private CompletableFuture<Drawn> running;
    private Scene requested;
    private int requestedVersion;
    private int requestedPixels;
    private long changedAt;
    private double secondsPerPixel = 6e-8;

    /** The newest finished picture, or null in the beginning. Call it once per frame from the main thread. */
    public PixelImage update(Scene scene, int width, int height) {
        if (running != null && running.isDone()) {
            // A failed picture is left out. The next change draws a new one.
            Drawn drawn = running.isCompletedExceptionally() ? null : running.join();
            running = null;
            if (drawn != null) {
                shown = drawn.image();
                secondsPerPixel = secondsPerPixel * 0.7 + drawn.secondsPerPixel() * 0.3;
            }
        }
        if (running != null || width < 2 || height < 2) return shown;

        double full = Math.min((double) width * height, MAX_PIXELS);
        double quick = Math.clamp(TARGET_SECONDS / secondsPerPixel, Math.min(MIN_PIXELS, full), full);
        int version = scene.grid().version();
        long now = System.nanoTime();
        if (!scene.equals(requested) || version != requestedVersion) {
            requested = scene;
            requestedVersion = version;
            changedAt = now;
            start(scene, width, height, quick);
        } else if (requestedPixels < (int) full && now - changedAt > STILL_NANOS) {
            start(scene, width, height, full);
        }
        return shown;
    }

    private void start(Scene scene, int width, int height, double pixels) {
        requestedPixels = (int) pixels;
        double factor = Math.sqrt(pixels / ((double) width * height));
        int w = Math.max(2, (int) Math.round(width * factor)), h = Math.max(2, (int) Math.round(height * factor));
        // The picture itself is split over the same threads.
        running = CompletableFuture.supplyAsync(() -> {
            long start = System.nanoTime();
            PixelImage image = scene.render(w, h);
            return new Drawn(image, (System.nanoTime() - start) / 1e9 / ((double) w * h));
        }, Scene.PAINTERS);
    }

    /** Forgets the picture, for example when another schematic is opened. */
    public void clear() {
        shown = null;
        requested = null;
    }
}
