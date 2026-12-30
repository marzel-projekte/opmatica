package com.icecheat.opmatica.client.ui.screen;

import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;

import java.util.HashMap;
import java.util.Map;

/**
 * White, anti-aliased nine-patch masks for rounded shapes. They are generated at the exact pixel radius,
 * so corners stay smooth at every GUI scale. Only a handful of different radii exist at a time.
 */
final class PatchTextures implements AutoCloseable {

    /** A square texture with {@code margin} pixels per corner around a single stretchable centre pixel. */
    record Patch(NativeImageBackedTexture texture, int margin) {
        int size() { return margin * 2 + 1; }
    }

    private enum Kind { FILL, OUTLINE, SHADOW }

    private record Key(Kind kind, int radius, int extra) {}

    private interface Coverage {
        /** Coverage from the signed distance to the edge of the shape, negative inside. */
        double at(double distance);
    }

    private final Map<Key, Patch> patches = new HashMap<>();

    Patch fill(int radius) {
        return patches.computeIfAbsent(new Key(Kind.FILL, radius, 0),
                key -> create(radius, radius, 0, distance -> 0.5 - distance));
    }

    Patch outline(int radius, int thickness) {
        int margin = Math.max(radius, thickness) + 1;
        return patches.computeIfAbsent(new Key(Kind.OUTLINE, radius, thickness),
                key -> create(margin, radius, 0, distance -> Math.min(0.5 - distance, distance + thickness + 0.5)));
    }

    /** The shadow reaches {@code blur} pixels beyond the shape and just as far into it. */
    Patch shadow(int radius, int blur) {
        return patches.computeIfAbsent(new Key(Kind.SHADOW, radius, blur),
                key -> create(radius + 2 * blur, radius, blur, distance -> {
                    double t = Math.clamp(0.5 - distance / (2.0 * blur), 0, 1);
                    return t * t * (3 - 2 * t);
                }));
    }

    private static Patch create(int margin, int radius, int outset, Coverage coverage) {
        int size = margin * 2 + 1;
        NativeImage image = new NativeImage(size, size, false);
        double half = size / 2.0 - outset;
        // All four corners are the same.
        for (int y = 0; y <= margin; y++) {
            for (int x = 0; x <= margin; x++) {
                double dx = Math.abs(x + 0.5 - size / 2.0) - (half - radius);
                double dy = Math.abs(y + 0.5 - size / 2.0) - (half - radius);
                double distance = Math.hypot(Math.max(dx, 0), Math.max(dy, 0)) + Math.min(Math.max(dx, dy), 0) - radius;
                int alpha = (int) Math.round(255 * Math.clamp(coverage.at(distance), 0, 1));
                int color = alpha << 24 | 0xFFFFFF, right = size - 1 - x, bottom = size - 1 - y;
                image.setColorArgb(x, y, color);
                image.setColorArgb(right, y, color);
                image.setColorArgb(x, bottom, color);
                image.setColorArgb(right, bottom, color);
            }
        }
        return new Patch(new NativeImageBackedTexture(() -> "OPMatica rounded shape", image), margin);
    }

    @Override
    public void close() {
        patches.values().forEach(patch -> patch.texture().close());
        patches.clear();
    }
}
