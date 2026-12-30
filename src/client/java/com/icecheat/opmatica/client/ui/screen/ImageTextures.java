package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.image.PixelImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.math.ColorHelper;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Uploads pictures when they are drawn for the first time and drops them once they are out of view. */
final class ImageTextures implements AutoCloseable {
    /** Frames after which an unused picture is released. */
    private static final int KEEP_FRAMES = 600;
    /** Many new pictures at once appear one after the other within a few frames instead of holding up a single one. */
    private static final long NANOS_PER_FRAME = 2_000_000;

    private static final class Entry {
        final PatchTextures.Patch patch;
        int lastUsed;

        Entry(PatchTextures.Patch patch) { this.patch = patch; }
    }

    /** Smoothly scaled, in contrast to the pixel exact masks. */
    private static final class SmoothTexture extends NativeImageBackedTexture {
        SmoothTexture(NativeImage image) {
            super(() -> "OPMatica picture", image);
            sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        }
    }

    private final Map<PixelImage, Entry> entries = new HashMap<>();
    private final Map<String, LiveEntry> live = new HashMap<>();
    private final List<PatchTextures.Patch> retired = new ArrayList<>();
    private List<PatchTextures.Patch> retiredBefore;
    private int frame;
    private long uploading;

    /** Null when the picture has to wait for one of the next frames. */
    PatchTextures.Patch get(PixelImage image) {
        Entry entry = entries.get(image);
        if (entry == null) {
            if (uploading > NANOS_PER_FRAME) return null;
            long start = System.nanoTime();
            entries.put(image, entry = new Entry(upload(image)));
            uploading += System.nanoTime() - start;
        }
        entry.lastUsed = frame;
        return entry.patch;
    }

    private static final class LiveEntry {
        PatchTextures.Patch patch;
        PixelImage image;
        int width, height;
    }

    PatchTextures.Patch live(String slot, PixelImage image) {
        LiveEntry entry = live.computeIfAbsent(slot, key -> new LiveEntry());
        if (entry.image == image) return entry.patch;
        if (entry.patch != null && entry.width == image.width() && entry.height == image.height()) {
            copy(image, entry.patch.texture().getImage());
            entry.patch.texture().upload();
        } else {
            // The old texture may already be part of this frame, so it is released after the frame.
            if (entry.patch != null) retired.add(entry.patch);
            entry.patch = upload(image);
            entry.width = image.width();
            entry.height = image.height();
        }
        entry.image = image;
        return entry.patch;
    }

    void endFrame() {
        if (retiredBefore != null) retiredBefore.forEach(patch -> patch.texture().close());
        retiredBefore = List.copyOf(retired);
        retired.clear();
        frame++;
        uploading = 0;
        entries.values().removeIf(entry -> {
            if (frame - entry.lastUsed < KEEP_FRAMES) return false;
            entry.patch.texture().close();
            return true;
        });
    }

    private static PatchTextures.Patch upload(PixelImage image) {
        NativeImage pixels = new NativeImage(image.width(), image.height(), false);
        copy(image, pixels);
        return new PatchTextures.Patch(new SmoothTexture(pixels), 0);
    }

    private static void copy(PixelImage image, NativeImage target) {
        // Pictures of the whole window come many times a second, and setting every pixel on its own takes much longer.
        long address = target.imageId();
        for (int y = 0; y < image.height(); y++) {
            for (int x = 0; x < image.width(); x++, address += 4) MemoryUtil.memPutInt(address, ColorHelper.toAbgr(image.pixel(x, y)));
        }
    }

    @Override
    public void close() {
        live.values().forEach(entry -> entry.patch.texture().close());
        live.clear();
        endFrame();
        endFrame();
        entries.values().forEach(entry -> entry.patch.texture().close());
        entries.clear();
    }
}
