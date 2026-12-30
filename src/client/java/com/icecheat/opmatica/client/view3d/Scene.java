package com.icecheat.opmatica.client.view3d;

import com.icecheat.opmatica.client.image.PixelImage;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.stream.IntStream;

/**
 * Draws blocks by following one ray per pixel on the processor. The effort depends on the size of the picture
 * and hardly on the size of the schematic. Does not touch the game's renderer and works on any thread.
 *
 * @param looks     how to draw every palette entry. Entries may be null or missing until they are known.
 * @param minLayer  lowest visible layer
 * @param maxLayer  highest visible layer
 * @param selection marked blocks or null
 * @param frame     draws the outline of the whole schematic
 * @param sky       draws a sky and a ground instead of a transparent background
 */
public record Scene(BlockGrid grid, Look[] looks, Camera camera, int minLayer, int maxLayer, Area selection,
                    int accent, boolean frame, boolean sky) {
    private static final int MAX_LAYERS = 8;
    /** Leaves room for the game, which would stutter if pictures took every core of a small processor. */
    static final ForkJoinPool PAINTERS = new ForkJoinPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2), pool -> {
        ForkJoinWorkerThread thread = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
        thread.setName("OPMatica-Picture-" + thread.getPoolIndex());
        thread.setPriority(Thread.NORM_PRIORITY - 2);
        return thread;
    }, null, false);

    /** Blocks including both corners. */
    public record Area(int x0, int y0, int z0, int x1, int y1, int z1) {
        public static Area of(int ax, int ay, int az, int bx, int by, int bz) {
            return new Area(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz),
                    Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
        }

        public boolean contains(int x, int y, int z) {
            return x >= x0 && y >= y0 && z >= z0 && x <= x1 && y <= y1 && z <= z1;
        }

        public int width() { return x1 - x0 + 1; }
        public int height() { return y1 - y0 + 1; }
        public int length() { return z1 - z0 + 1; }
        public long volume() { return (long) width() * height() * length(); }
    }

    /** A block that was hit by a ray, and the face through which the ray entered it. */
    public record Hit(int x, int y, int z, int face, double distance) {}

    public PixelImage render(int width, int height) {
        // A parallel stream runs where it was started.
        if (ForkJoinTask.getPool() != PAINTERS) return PAINTERS.submit(() -> render(width, height)).join();
        int[] pixels = new int[width * height];
        double aspect = width / (double) height;
        // Texture pixels per picture pixel at a distance of one block.
        double detail = 2 * Math.tan(Math.toRadians(camera.fieldOfView()) / 2) / height * 16;
        Camera.Rays rays = new Camera.Rays(camera, aspect);
        IntStream.range(0, height).parallel().forEach(row -> {
            Tracer tracer = new Tracer(detail);
            double[] ray = new double[3];
            double up = 1 - 2 * (row + 0.5) / height;
            for (int column = 0; column < width; column++) {
                rays.ray(2 * (column + 0.5) / width - 1, up, ray);
                pixels[row * width + column] = tracer.color(ray[0], ray[1], ray[2]);
            }
        });
        return new PixelImage(width, height, pixels);
    }

    /** The first visible block at a point of the picture, or null. Coordinates run from 0 to 1. */
    public Hit pick(double x, double y, double aspect) {
        double[] ray = camera.ray(2 * x - 1, 1 - 2 * y, aspect);
        Tracer tracer = new Tracer(0);
        tracer.picking = true;
        tracer.color(ray[0], ray[1], ray[2]);
        return tracer.hit;
    }

    private final class Tracer {
        private final double detail;
        private boolean picking;
        private Hit hit;
        private float r, g, b, remaining;

        // Result of the last block test.
        private int sampled;
        private float sampledLight;
        private double sampledDistance;

        Tracer(double detail) { this.detail = detail; }

        private void blend(int color, float light, float alpha) {
            float amount = remaining * alpha * light;
            r += (color >> 16 & 0xFF) * amount;
            g += (color >> 8 & 0xFF) * amount;
            b += (color & 0xFF) * amount;
            remaining *= 1 - alpha;
        }

        int color(double dx, double dy, double dz) {
            // Rays that are exactly parallel to an axis would divide by zero.
            if (Math.abs(dx) < 1e-9) dx = 1e-9;
            if (Math.abs(dy) < 1e-9) dy = 1e-9;
            if (Math.abs(dz) < 1e-9) dz = 1e-9;
            r = g = b = 0;
            remaining = 1;
            hit = null;
            double end = trace(dx, dy, dz);
            if (picking) return 0;
            if (frame) drawEdges(0, 0, 0, grid.width, grid.height, grid.length, dx, dy, dz, end, 0xFFFFFF, 0.3F);
            if (selection != null) {
                drawEdges(selection.x0, selection.y0, selection.z0, selection.x1 + 1, selection.y1 + 1, selection.z1 + 1,
                        dx, dy, dz, Double.POSITIVE_INFINITY, accent, 0.9F);
            }
            if (sky && remaining > 0.004F) {
                float t = (float) Math.clamp(dy * 1.6 + 0.35, 0, 1);
                int back = dy < -0.02 ? 0x5B5F63 : (int) (190 - 90 * t) << 16 | (int) (212 - 62 * t) << 8 | (int) (240 - 20 * t);
                blend(back, 1, 1);
            }
            float covered = 1 - remaining;
            if (covered < 0.004F) return 0;
            return Math.round(covered * 255) << 24 | channel(r / covered) << 16 | channel(g / covered) << 8 | channel(b / covered);
        }

        private static int channel(float value) { return Math.clamp(Math.round(value), 0, 255); }

        /** Collects the colours of all blocks on the ray. Returns the distance of the last one. */
        private double trace(double dx, double dy, double dz) {
            double ox = camera.x(), oy = camera.y(), oz = camera.z();
            double ix = 1 / dx, iy = 1 / dy, iz = 1 / dz;
            int bottom = Math.max(0, minLayer), top = Math.min(grid.height, maxLayer + 1);
            if (bottom >= top) return Double.POSITIVE_INFINITY;

            double tx0 = ((dx > 0 ? 0 : grid.width) - ox) * ix, tx1 = ((dx > 0 ? grid.width : 0) - ox) * ix;
            double ty0 = ((dy > 0 ? bottom : top) - oy) * iy, ty1 = ((dy > 0 ? top : bottom) - oy) * iy;
            double tz0 = ((dz > 0 ? 0 : grid.length) - oz) * iz, tz1 = ((dz > 0 ? grid.length : 0) - oz) * iz;
            double enter = Math.max(tx0, Math.max(ty0, tz0)), leave = Math.min(tx1, Math.min(ty1, tz1));
            if (Double.isNaN(enter) || Double.isNaN(leave) || enter >= leave || leave <= 0) return Double.POSITIVE_INFINITY;

            int faceX = dx > 0 ? Look.WEST : Look.EAST, faceY = dy > 0 ? Look.DOWN : Look.UP, faceZ = dz > 0 ? Look.NORTH : Look.SOUTH;
            int stepX = dx > 0 ? 1 : -1, stepY = dy > 0 ? 1 : -1, stepZ = dz > 0 ? 1 : -1;
            int face = enter == ty0 ? faceY : enter == tx0 ? faceX : faceZ;
            double t = Math.max(enter, 0);
            int x = cell(ox + dx * t, stepX, face == faceX && enter > 0, grid.width - 1);
            int y = Math.clamp(cell(oy + dy * t, stepY, face == faceY && enter > 0, grid.height - 1), bottom, top - 1);
            int z = cell(oz + dz * t, stepZ, face == faceZ && enter > 0, grid.length - 1);
            int previous = 0, layers = 0;

            while (true) {
                boolean empty = grid.bricks[grid.brick(x, y, z)] == 0;
                if (!empty) {
                    int index = grid.cells[grid.cell(x, y, z)];
                    if (index != 0) {
                        Look look = index < looks.length ? looks[index] : null;
                        boolean behindSame = index == previous && look != null && look.cube != null;
                        if (!behindSame && sample(look, x, y, z, face, ox, oy, oz, dx, dy, dz, t)) {
                            if (picking) {
                                hit = new Hit(x, y, z, face, sampledDistance);
                                return sampledDistance;
                            }
                            int color = sampled;
                            if (selection != null && selection.contains(x, y, z)) color = mix(color, accent);
                            float alpha = look == null || !look.open ? 1 : (color >>> 24) / 255F;
                            if (alpha > 0.93F || ++layers >= MAX_LAYERS) alpha = 1;
                            blend(color, sampledLight, alpha);
                            if (remaining < 0.02F) return sampledDistance;
                        }
                    }
                    previous = index;
                } else {
                    previous = 0;
                }

                int size = empty ? 8 : 1;
                double nextX = (boundary(x, stepX, size) - ox) * ix;
                double nextY = (boundary(y, stepY, size) - oy) * iy;
                double nextZ = (boundary(z, stepZ, size) - oz) * iz;
                if (nextX <= nextY && nextX <= nextZ) {
                    t = nextX;
                    face = faceX;
                } else if (nextY <= nextZ) {
                    t = nextY;
                    face = faceY;
                } else {
                    t = nextZ;
                    face = faceZ;
                }
                if (empty) {
                    // Leave the whole brick and find out in which block of the next one the ray continues.
                    int bx = x >> 3, by = y >> 3, bz = z >> 3;
                    x = face == faceX ? (stepX > 0 ? bx + 1 << 3 : (bx << 3) - 1) : inBrick(ox + dx * t, bx);
                    y = face == faceY ? (stepY > 0 ? by + 1 << 3 : (by << 3) - 1) : inBrick(oy + dy * t, by);
                    z = face == faceZ ? (stepZ > 0 ? bz + 1 << 3 : (bz << 3) - 1) : inBrick(oz + dz * t, bz);
                } else if (face == faceX) {
                    x += stepX;
                } else if (face == faceY) {
                    y += stepY;
                } else {
                    z += stepZ;
                }
                if (x < 0 || y < bottom || z < 0 || x >= grid.width || y >= top || z >= grid.length) {
                    return remaining < 1 ? sampledDistance : Double.POSITIVE_INFINITY;
                }
            }
        }

        private static int cell(double position, int step, boolean onFace, int last) {
            int cell = onFace ? (int) Math.round(position) - (step > 0 ? 0 : 1) : (int) Math.floor(position);
            return Math.clamp(cell, 0, last);
        }

        private static int boundary(int cell, int step, int size) {
            if (size == 1) return step > 0 ? cell + 1 : cell;
            return step > 0 ? (cell >> 3) + 1 << 3 : cell >> 3 << 3;
        }

        private static int inBrick(double position, int brick) {
            return Math.clamp((int) Math.floor(position), brick << 3, (brick << 3) + 7);
        }

        /** Finds the closest visible point of a block. */
        private boolean sample(Look look, int x, int y, int z, int face, double ox, double oy, double oz,
                               double dx, double dy, double dz, double entered) {
            if (look == null) {
                sampled = 0xFF8E8E93;
                sampledLight = 1;
                sampledDistance = entered;
                return true;
            }
            Look.Quad[] quads = look.cube != null ? look.cube[face] : look.quads;
            double px = ox - x, py = oy - y, pz = oz - z;
            double best = Double.POSITIVE_INFINITY;
            for (Look.Quad quad : quads) {
                double slope = quad.nx * dx + quad.ny * dy + quad.nz * dz;
                if (slope >= -1e-7) continue;
                double t = (quad.nx * (quad.x - px) + quad.ny * (quad.y - py) + quad.nz * (quad.z - pz)) / slope;
                // Later quads lie on top of earlier ones in the same place.
                if (t <= 1e-4 || t > best + 1e-6) continue;
                double qx = px + dx * t - quad.x, qy = py + dy * t - quad.y, qz = pz + dz * t - quad.z;
                double a = quad.ax * qx + quad.ay * qy + quad.az * qz, c = quad.bx * qx + quad.by * qy + quad.bz * qz;
                if (a < -1e-5 || c < -1e-5 || a > 1.00001 || c > 1.00001) continue;
                double size = detail * t / Math.sqrt(-slope);
                int level = size <= 1.4 ? 0 : Math.getExponent(size / 1.4) + 1;
                int color = quad.texture.sample((float) (quad.u + quad.ua * a + quad.ub * c),
                        (float) (quad.v + quad.va * a + quad.vb * c), level);
                if (color >>> 24 < 26) continue;
                sampled = quad.tint == -1 ? color : multiply(color, quad.tint);
                sampledLight = quad.light;
                best = t;
            }
            sampledDistance = best;
            return best < Double.POSITIVE_INFINITY;
        }

        private static int multiply(int color, int tint) {
            return (color >>> 24) * (tint >>> 24) / 255 << 24
                    | (color >> 16 & 0xFF) * (tint >> 16 & 0xFF) / 255 << 16
                    | (color >> 8 & 0xFF) * (tint >> 8 & 0xFF) / 255 << 8
                    | (color & 0xFF) * (tint & 0xFF) / 255;
        }

        private static int mix(int color, int other) {
            int result = color & 0xFF000000;
            for (int shift = 0; shift < 24; shift += 8) {
                result |= ((color >> shift & 0xFF) * 6 + (other >> shift & 0xFF) * 4) / 10 << shift;
            }
            return result;
        }

        /** Draws the edges of a box where they are not hidden behind the given distance. */
        private void drawEdges(double x0, double y0, double z0, double x1, double y1, double z1, double dx, double dy,
                               double dz, double limit, int color, float strength) {
            double ox = camera.x(), oy = camera.y(), oz = camera.z();
            double ax = (x0 - ox) / dx, bx = (x1 - ox) / dx, ay = (y0 - oy) / dy, by = (y1 - oy) / dy;
            double az = (z0 - oz) / dz, bz = (z1 - oz) / dz;
            double enter = Math.max(Math.min(ax, bx), Math.max(Math.min(ay, by), Math.min(az, bz)));
            double leave = Math.min(Math.max(ax, bx), Math.min(Math.max(ay, by), Math.max(az, bz)));
            if (!(enter < leave)) return;
            for (int i = 0; i < 2; i++) {
                double t = i == 0 ? enter : leave;
                if (t <= 0 || t > limit + 1e-3) continue;
                double px = ox + dx * t, py = oy + dy * t, pz = oz + dz * t;
                double gapX = Math.min(Math.abs(px - x0), Math.abs(px - x1)), gapY = Math.min(Math.abs(py - y0), Math.abs(py - y1));
                double gapZ = Math.min(Math.abs(pz - z0), Math.abs(pz - z1));
                double middle = Math.max(Math.min(gapX, gapY), Math.min(Math.max(gapX, gapY), gapZ));
                double line = detail / 16 * t * 1.1;
                if (middle < line) {
                    // The line replaces what was collected behind it.
                    r = r * (1 - strength) + (color >> 16 & 0xFF) * strength;
                    g = g * (1 - strength) + (color >> 8 & 0xFF) * strength;
                    b = b * (1 - strength) + (color & 0xFF) * strength;
                    remaining *= 1 - strength;
                    return;
                }
            }
        }
    }
}
