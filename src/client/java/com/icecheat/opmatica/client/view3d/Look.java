package com.icecheat.opmatica.client.view3d;

import com.icecheat.opmatica.client.image.PixelImage;

import java.util.List;

/** Everything that is needed to draw one block state. Positions lie between 0 and 1 inside the block. */
public final class Look {
    /** Faces in the order down, up, north, south, west, east, like Minecraft's directions. */
    public static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;
    private static final float[] LIGHT = {0.5F, 1F, 0.8F, 0.8F, 0.62F, 0.62F};

    /** A flat rectangle with a texture. {@code a} and {@code b} run along the edges from 0 to 1. */
    public static final class Quad {
        final float x, y, z;
        final float nx, ny, nz;
        final float ax, ay, az, bx, by, bz;
        final float u, v, ua, va, ub, vb;
        final Texture texture;
        final int tint;
        final float light;

        /** Corners in drawing order with their texture coordinates from 0 to 1. */
        public Quad(float[][] corners, float[][] uv, Texture texture, int tint, int face) {
            float[] o = corners[0];
            float e1x = corners[1][0] - o[0], e1y = corners[1][1] - o[1], e1z = corners[1][2] - o[2];
            float e2x = corners[3][0] - o[0], e2y = corners[3][1] - o[1], e2z = corners[3][2] - o[2];
            float cx = e1y * e2z - e1z * e2y, cy = e1z * e2x - e1x * e2z, cz = e1x * e2y - e1y * e2x;
            float area = cx * cx + cy * cy + cz * cz;
            if (area < 1e-10F) area = Float.POSITIVE_INFINITY;
            float size = (float) Math.sqrt(area);
            x = o[0];
            y = o[1];
            z = o[2];
            nx = cx / size;
            ny = cy / size;
            nz = cz / size;
            // Dual vectors, so that the position on the quad is found with two dot products.
            ax = (e2y * cz - e2z * cy) / area;
            ay = (e2z * cx - e2x * cz) / area;
            az = (e2x * cy - e2y * cx) / area;
            bx = (cy * e1z - cz * e1y) / area;
            by = (cz * e1x - cx * e1z) / area;
            bz = (cx * e1y - cy * e1x) / area;
            u = uv[0][0];
            v = uv[0][1];
            ua = uv[1][0] - u;
            va = uv[1][1] - v;
            ub = uv[3][0] - u;
            vb = uv[3][1] - v;
            this.texture = texture;
            this.tint = tint;
            light = LIGHT[face];
        }

        /** Colour at a point of the block, or 0 beside the quad. {@code size} is the wanted number of pixels along an edge. */
        int color(float px, float py, float pz, int size) {
            float dx = px - x, dy = py - y, dz = pz - z;
            float a = dx * ax + dy * ay + dz * az, b = dx * bx + dy * by + dz * bz;
            if (a < 0 || a > 1 || b < 0 || b > 1) return 0;
            int level = 0;
            while (texture.width >> level + 1 >= size) level++;
            int color = texture.sample(u + ua * a + ub * b, v + va * a + vb * b, level);
            if (tint == -1) return color;
            return color & 0xFF000000 | (color >> 16 & 0xFF) * (tint >> 16 & 0xFF) / 255 << 16
                    | (color >> 8 & 0xFF) * (tint >> 8 & 0xFF) / 255 << 8 | (color & 0xFF) * (tint & 0xFF) / 255;
        }
    }

    final Quad[][] cube;
    final Quad[] quads;
    /** Something can be seen behind this block. */
    final boolean open;
    public final PixelImage icon;

    /** A block that fills its whole space. The outer index is the face. */
    public static Look cube(Quad[][] faces, boolean open, PixelImage icon) { return new Look(faces, null, open, icon); }

    public static Look model(List<Quad> quads, PixelImage icon) {
        return new Look(null, quads.toArray(Quad[]::new), true, icon);
    }

    private Look(Quad[][] cube, Quad[] quads, boolean open, PixelImage icon) {
        this.cube = cube;
        this.quads = quads;
        this.open = open;
        this.icon = icon;
    }

    /** One side of a full block as it is seen from outside, without light. Null for blocks that do not fill their space. */
    public PixelImage face(int face) {
        if (cube == null) return null;
        int size = 16;
        int[] pixels = new int[size * size];
        for (int i = 0; i < pixels.length; i++) {
            float across = (i % size + 0.5F) / size, down = (i / size + 0.5F) / size;
            float x = switch (face) {
                case NORTH -> 1 - across;
                case WEST -> 0;
                case EAST -> 1;
                default -> across;
            };
            float y = face == DOWN ? 0 : face == UP ? 1 : 1 - down;
            float z = switch (face) {
                case DOWN -> 1 - down;
                case UP -> down;
                case NORTH -> 0;
                case SOUTH -> 1;
                case WEST -> across;
                default -> 1 - across;
            };
            // Some blocks have a second texture on top, for example the grass on the side of its block.
            for (Quad quad : cube[face]) pixels[i] = above(pixels[i], quad.color(x, y, z, size));
        }
        return new PixelImage(size, size, pixels);
    }

    private static int above(int below, int color) {
        int alpha = color >>> 24, rest = (below >>> 24) * (255 - alpha) / 255, sum = alpha + rest;
        if (sum == 0) return 0;
        int result = sum << 24;
        for (int shift = 0; shift < 24; shift += 8) result |= ((color >> shift & 0xFF) * alpha + (below >> shift & 0xFF) * rest) / sum << shift;
        return result;
    }

    /** One side of a box with the matching part of the texture. */
    public static Quad side(int face, float x0, float y0, float z0, float x1, float y1, float z1, Texture texture, int tint) {
        float[][] corners = switch (face) {
            case DOWN -> new float[][]{{x0, y0, z1}, {x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}};
            case UP -> new float[][]{{x0, y1, z0}, {x0, y1, z1}, {x1, y1, z1}, {x1, y1, z0}};
            case NORTH -> new float[][]{{x1, y1, z0}, {x1, y0, z0}, {x0, y0, z0}, {x0, y1, z0}};
            case SOUTH -> new float[][]{{x0, y1, z1}, {x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}};
            case WEST -> new float[][]{{x0, y1, z0}, {x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}};
            default -> new float[][]{{x1, y1, z1}, {x1, y0, z1}, {x1, y0, z0}, {x1, y1, z0}};
        };
        float[][] uv = new float[4][];
        for (int i = 0; i < 4; i++) {
            float[] c = corners[i];
            uv[i] = switch (face) {
                case DOWN -> new float[]{c[0], 1 - c[2]};
                case UP -> new float[]{c[0], c[2]};
                case NORTH -> new float[]{1 - c[0], 1 - c[1]};
                case SOUTH -> new float[]{c[0], 1 - c[1]};
                case WEST -> new float[]{c[2], 1 - c[1]};
                default -> new float[]{1 - c[2], 1 - c[1]};
            };
        }
        return new Quad(corners, uv, texture, tint, face);
    }

    public static Look plainCube(int color) {
        Texture texture = Texture.plain(color);
        Quad[][] faces = new Quad[6][];
        for (int face = 0; face < 6; face++) faces[face] = new Quad[]{side(face, 0, 0, 0, 1, 1, 1, texture, -1)};
        return cube(faces, false, new PixelImage(1, 1, new int[]{color}));
    }
}
