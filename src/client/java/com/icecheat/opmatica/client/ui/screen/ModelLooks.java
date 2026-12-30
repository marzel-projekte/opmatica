package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.view3d.Look;
import com.icecheat.opmatica.client.view3d.Texture;
import net.minecraft.block.BlockState;
import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.model.BakedQuad;
import net.minecraft.client.render.model.BlockModelPart;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.util.math.Vector2f;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.resource.Resource;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.EmptyBlockView;
import org.joml.Vector3fc;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Translates the block models of the active resource packs for the 3D view. Main thread only. */
final class ModelLooks {
    private static final Direction[] DIRECTIONS =
            {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private static final int WATER = 0xFF3F76E4;
    private static final Identifier WATER_TEXTURE = Identifier.ofVanilla("block/water_still");
    private static final Identifier LAVA_TEXTURE = Identifier.ofVanilla("block/lava_still");

    private static ModelLooks current;
    private static Object models;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Map<BlockState, Look> looks = new HashMap<>();
    private final Map<Identifier, Texture> textures = new HashMap<>();

    /** Stays the same until the resource packs are loaded again, so that opening the interface does not start from nothing. */
    static ModelLooks current() {
        Object now = MinecraftClient.getInstance().getBakedModelManager().getMissingModel();
        if (current == null || models != now) {
            current = new ModelLooks();
            models = now;
        }
        return current;
    }

    Look get(BlockState state) {
        return looks.computeIfAbsent(state, key -> {
            try {
                return create(key);
            } catch (RuntimeException e) {
                // Models of other mods may behave in unexpected ways.
                return Look.plainCube(mapColor(key));
            }
        });
    }

    private Look create(BlockState state) {
        List<BlockModelPart> parts = client.getBlockRenderManager().getModel(state).getParts(Random.create(42));
        List<List<Look.Quad>> faces = new ArrayList<>();
        for (int i = 0; i < 6; i++) faces.add(new ArrayList<>());
        List<Look.Quad> all = new ArrayList<>();
        Sprite iconSprite = null;
        int iconTint = -1;
        boolean onlyFaces = true;
        for (BlockModelPart part : parts) {
            for (int i = 0; i < 6; i++) {
                for (BakedQuad quad : part.getQuads(DIRECTIONS[i])) {
                    Look.Quad converted = convert(state, quad);
                    faces.get(i).add(converted);
                    all.add(converted);
                    if (iconSprite == null || i == Look.NORTH && faces.get(i).size() == 1) {
                        iconSprite = quad.sprite();
                        iconTint = tint(state, quad);
                    }
                }
            }
            for (BakedQuad quad : part.getQuads(null)) {
                all.add(convert(state, quad));
                onlyFaces = false;
                if (iconSprite == null) {
                    iconSprite = quad.sprite();
                    iconTint = tint(state, quad);
                }
            }
        }

        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            boolean lava = fluid.isOf(Fluids.LAVA) || fluid.isOf(Fluids.FLOWING_LAVA);
            Texture texture = texture(lava ? LAVA_TEXTURE : WATER_TEXTURE);
            float height = fluid.isStill() ? 0.89F : Math.max(0.12F, fluid.getHeight());
            for (int face = 0; face < 6; face++) {
                all.add(Look.side(face, 0.001F, 0, 0.001F, 0.999F, height, 0.999F, texture, lava ? -1 : WATER));
            }
            if (iconSprite == null) return Look.model(all, icon(texture, lava ? -1 : WATER));
        }
        if (all.isEmpty()) return fromShape(state);

        PixelImage icon = icon(texture(iconSprite.getContents().getId()), iconTint);
        boolean full = onlyFaces && fluid.isEmpty() && state.isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)
                && faces.stream().noneMatch(List::isEmpty);
        if (!full) return Look.model(all, icon);
        Look.Quad[][] cube = new Look.Quad[6][];
        for (int i = 0; i < 6; i++) cube[i] = faces.get(i).toArray(Look.Quad[]::new);
        return Look.cube(cube, !state.isOpaqueFullCube(), icon);
    }

    /** Chests, signs, heads and similar blocks have no block model, so their outline is shown instead. */
    private Look fromShape(BlockState state) {
        List<Box> boxes = state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN).getBoundingBoxes();
        Sprite sprite = client.getBlockRenderManager().getModels().getModelParticleSprite(state);
        Texture texture = texture(sprite.getContents().getId());
        List<Look.Quad> quads = new ArrayList<>();
        for (Box box : boxes) {
            for (int face = 0; face < 6; face++) {
                quads.add(Look.side(face, (float) box.minX, (float) box.minY, (float) box.minZ,
                        (float) box.maxX, (float) box.maxY, (float) box.maxZ, texture, -1));
            }
        }
        return Look.model(quads, icon(texture, -1));
    }

    private Look.Quad convert(BlockState state, BakedQuad quad) {
        Sprite sprite = quad.sprite();
        float[][] corners = new float[4][], uv = new float[4][];
        for (int i = 0; i < 4; i++) {
            Vector3fc position = quad.getPosition(i);
            corners[i] = new float[]{position.x(), position.y(), position.z()};
            long packed = quad.getTexcoords(i);
            uv[i] = new float[]{(Vector2f.getX(packed) - sprite.getMinU()) / (sprite.getMaxU() - sprite.getMinU()),
                    (Vector2f.getY(packed) - sprite.getMinV()) / (sprite.getMaxV() - sprite.getMinV())};
        }
        int face = 1;
        for (int i = 0; i < 6; i++) {
            if (DIRECTIONS[i] == quad.face()) face = i;
        }
        return new Look.Quad(corners, uv, texture(sprite.getContents().getId()), tint(state, quad), face);
    }

    private int tint(BlockState state, BakedQuad quad) {
        if (!quad.hasTint()) return -1;
        // Without a world Minecraft uses the colours of its inventory, for example a neutral green for grass.
        int color = client.getBlockColors().getColor(state, null, null, quad.tintIndex());
        return color == -1 ? -1 : 0xFF000000 | color;
    }

    private Texture texture(Identifier sprite) {
        return textures.computeIfAbsent(sprite, id -> {
            Optional<Resource> resource = client.getResourceManager()
                    .getResource(id.withPath(path -> "textures/" + path + ".png"));
            if (resource.isPresent()) {
                try (InputStream stream = resource.get().getInputStream(); NativeImage image = NativeImage.read(stream)) {
                    // Animated textures contain their frames below each other.
                    int width = image.getWidth(), height = Math.min(image.getHeight(), width);
                    int[] pixels = new int[width * height];
                    for (int y = 0; y < height; y++) {
                        for (int x = 0; x < width; x++) pixels[y * width + x] = image.getColorArgb(x, y);
                    }
                    return new Texture(width, height, pixels);
                } catch (IOException ignored) {
                    // Falls through to the plain colour.
                }
            }
            return Texture.plain(0xFF8E8E93);
        });
    }

    private static PixelImage icon(Texture texture, int tint) {
        int[] pixels = new int[texture.width * texture.height];
        for (int y = 0; y < texture.height; y++) {
            for (int x = 0; x < texture.width; x++) {
                int color = texture.pixel(x, y);
                if (tint != -1) {
                    color = color & 0xFF000000 | (color >> 16 & 0xFF) * (tint >> 16 & 0xFF) / 255 << 16
                            | (color >> 8 & 0xFF) * (tint >> 8 & 0xFF) / 255 << 8 | (color & 0xFF) * (tint & 0xFF) / 255;
                }
                pixels[y * texture.width + x] = color;
            }
        }
        return new PixelImage(texture.width, texture.height, pixels);
    }

    private static int mapColor(BlockState state) {
        MapColor color = state.getMapColor(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        return color == MapColor.CLEAR ? 0xFFB9C7CF : 0xFF000000 | color.color;
    }
}
