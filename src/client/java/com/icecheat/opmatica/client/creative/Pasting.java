package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.view3d.Scene.Area;
import it.unimi.dsi.fastutil.longs.Long2ObjectArrayMap;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.UnaryOperator;

/**
 * Another schematic on its way into the one in which the player is. It follows the view of the player until they click.
 * Main thread only, but everything that takes long happens in the background.
 */
public final class Pasting {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** More would stop the game for too long. */
    private static final long MAX_BLOCKS = 1_000_000;
    private static final double REACH = 96, LEAST_DISTANCE = 6;

    /** What the player can do, with the key for it. */
    public enum Control {
        PASTE, CANCEL, ROTATE, MIRROR, HOLD, MOVE;

        /** Null for the wheel of the mouse. */
        public KeyBinding key(GameOptions options) {
            return switch (this) {
                case PASTE -> options.useKey;
                case CANCEL -> options.attackKey;
                case ROTATE -> options.swapHandsKey;
                case MIRROR -> options.dropKey;
                case HOLD -> options.pickItemKey;
                case MOVE -> null;
            };
        }
    }

    /** The schematic as it is turned now, without the empty space around it. */
    private record Shape(SchematicDocument document, long blocks, Ghost ghost) {
        BlockGrid grid() { return document.grid(); }
    }

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final String name;
    /** The last one that is wanted. It may still be in work. */
    private CompletableFuture<Shape> wanted;
    private Shape shape;
    /** Relative to the anchor of the session, because that is the same in every world of this schematic. */
    private BlockPos corner;
    private boolean held;
    /** How far the player has moved it up or down. */
    private int raised;
    private double scrolled;
    /** The player has clicked before it was ready. */
    private boolean clicked;

    Pasting(String name, SchematicDocument document) {
        this.name = name;
        wanted = CompletableFuture.supplyAsync(() -> cut(document), OPMaticaClient.getExecutor());
    }

    public String name() { return name; }
    public boolean isHeld() { return held; }
    /** How big it is, or null while it is not ready. */
    public String size() {
        return shape == null ? null : shape.grid().width + " × " + shape.grid().height + " × " + shape.grid().length + " · " + SchematicTile.number(shape.blocks());
    }

    // ---- In the background -----------------------------------------------------------------------------------

    private static Shape cut(SchematicDocument document) {
        BlockGrid grid = document.grid();
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = -1, y1 = -1, z1 = -1;
        long blocks = 0;
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++) {
                    if (grid.index(x, y, z) == 0) continue;
                    blocks++;
                    x0 = Math.min(x0, x);
                    y0 = Math.min(y0, y);
                    z0 = Math.min(z0, z);
                    x1 = Math.max(x1, x);
                    y1 = Math.max(y1, y);
                    z1 = Math.max(z1, z);
                }
            }
        }
        for (NbtCompound entity : document.entities()) {
            BlockPos pos = EntityData.block(entity);
            if (!grid.contains(pos.getX(), pos.getY(), pos.getZ())) continue;
            x0 = Math.min(x0, pos.getX());
            y0 = Math.min(y0, pos.getY());
            z0 = Math.min(z0, pos.getZ());
            x1 = Math.max(x1, pos.getX());
            y1 = Math.max(y1, pos.getY());
            z1 = Math.max(z1, pos.getZ());
        }
        if (x1 < 0) return new Shape(document, 0, null);
        SchematicEditor editor = new SchematicEditor(document);
        if (x0 > 0 || y0 > 0 || z0 > 0 || x1 < grid.width - 1 || y1 < grid.height - 1 || z1 < grid.length - 1) {
            editor.crop(new Area(x0, y0, z0, x1, y1, z1));
        }
        return new Shape(editor.document(), blocks, blocks > MAX_BLOCKS ? null : Ghost.of(editor.grid()));
    }

    private void turn(UnaryOperator<SchematicDocument> action) {
        wanted = wanted.thenApplyAsync(before -> {
            if (before.ghost() == null) return before;
            SchematicDocument turned = action.apply(before.document());
            return new Shape(turned, before.blocks(), Ghost.of(turned.grid()));
        }, OPMaticaClient.getExecutor());
    }

    private void rotate() {
        turn(document -> {
            SchematicEditor editor = new SchematicEditor(document);
            editor.rotateClockwise();
            return editor.document();
        });
    }

    /** Left and right change places, as the player sees it. */
    private void mirror(boolean alongX) {
        turn(document -> {
            SchematicEditor editor = new SchematicEditor(document);
            editor.mirror(alongX);
            return editor.document();
        });
    }

    // ---- Every tick ------------------------------------------------------------------------------------------

    /**
     * Takes the clicks before Minecraft gets them. Call it at the start of a tick without an open screen.
     *
     * @return false when it is over
     */
    boolean handleKeys(SchematicSession session) {
        if (take(Control.CANCEL)) return false;
        for (Control control : new Control[]{Control.ROTATE, Control.MIRROR, Control.HOLD, Control.PASTE}) {
            if (!take(control)) continue;
            switch (control) {
                case ROTATE -> rotate();
                case MIRROR -> mirror(session.player.getHorizontalFacing().getAxis() == Direction.Axis.Z);
                case HOLD -> {
                    held = !held && corner != null;
                    raised = 0;
                }
                default -> clicked = true;
            }
        }
        return !clicked || !isReady() || !paste(session);
    }

    private boolean take(Control control) {
        KeyBinding key = control.key(client.options);
        boolean pressed = false;
        while (key.wasPressed()) pressed = true;
        // Otherwise Minecraft would go on as if it was held down.
        key.setPressed(false);
        return pressed;
    }

    private boolean isReady() { return shape != null && wanted.isDone() && corner != null; }

    /** Shows where it will be. Returns false when it is over. */
    boolean tick(SchematicSession session) {
        if (wanted.isDone()) {
            Shape next;
            try {
                next = wanted.join();
            } catch (CompletionException e) {
                LOGGER.error("The schematic {} cannot be pasted", name, e);
                tell(Text.translatable("opmatica.ui.paste.failed", name));
                return false;
            }
            if (next != shape && !accept(next, session.world)) return false;
        }
        if (shape == null) return true;
        if (!held) corner = limited(target(session).up(raised), session.world).subtract(anchor(session));
        shape.ghost().show(corner.add(anchor(session)));
        return true;
    }

    private static BlockPos anchor(SchematicSession session) { return BlockPos.ofFloored(session.anchor()); }

    private boolean accept(Shape next, ClientWorld world) {
        if (next.ghost() == null) {
            tell(next.blocks() == 0 ? Text.translatable("opmatica.ui.paste.empty", name)
                    : Text.translatable("opmatica.ui.paste.too_many", SchematicTile.number(MAX_BLOCKS)));
            return false;
        }
        if (next.grid().height > world.getHeight()) {
            tell(Text.translatable("opmatica.ui.paste.too_high"));
            return false;
        }
        // It turns around its middle.
        if (held && shape != null) {
            corner = corner.add((shape.grid().width - next.grid().width) / 2, 0, (shape.grid().length - next.grid().length) / 2);
        }
        shape = next;
        return true;
    }

    /** Next to the block at which the player looks, or some way ahead when there is none. */
    private BlockPos target(SchematicSession session) {
        ClientPlayerEntity player = session.player;
        BlockGrid grid = shape.grid();
        Vec3d eyes = player.getEyePos(), view = player.getRotationVector();
        BlockHitResult hit = session.world.raycast(new RaycastContext(eyes, eyes.add(view.multiply(REACH)), RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, player));
        int halfWidth = grid.width / 2, halfLength = grid.length / 2;
        if (hit.getType() == HitResult.Type.MISS) {
            double distance = LEAST_DISTANCE + Math.max(grid.height, Math.max(grid.width, grid.length));
            return BlockPos.ofFloored(eyes.add(view.multiply(distance))).add(-halfWidth, -grid.height / 2, -halfLength);
        }
        BlockPos pos = hit.getBlockPos();
        return switch (hit.getSide()) {
            case UP -> pos.add(-halfWidth, 1, -halfLength);
            case DOWN -> pos.add(-halfWidth, -grid.height, -halfLength);
            case EAST -> pos.add(1, 0, -halfLength);
            case WEST -> pos.add(-grid.width, 0, -halfLength);
            case SOUTH -> pos.add(-halfWidth, 0, 1);
            case NORTH -> pos.add(-halfWidth, 0, -grid.length);
        };
    }

    private BlockPos limited(BlockPos place, ClientWorld world) {
        return new BlockPos(place.getX(), Math.clamp(place.getY(), world.getBottomY(), world.getTopYInclusive() + 1 - shape.grid().height), place.getZ());
    }

    /** The wheel moves it up and down, or away from the player and back while it is held. */
    void scroll(SchematicSession session, double amount) {
        if (shape == null || corner == null) return;
        scrolled += amount;
        int steps = MathHelper.floor(Math.abs(scrolled)) * (scrolled < 0 ? -1 : 1);
        scrolled -= steps;
        if (steps == 0) return;
        BlockPos anchor = anchor(session);
        if (held) {
            Direction view = Direction.getEntityFacingOrder(session.player)[0];
            corner = limited(corner.add(anchor).offset(view, steps), session.world).subtract(anchor);
        } else if (!limited(corner.add(anchor).up(steps), session.world).equals(corner.add(anchor))) {
            // At the end of the world it does not go on counting.
            raised += steps;
        }
    }

    // ---- Pasting ---------------------------------------------------------------------------------------------

    /** Empty places leave alone what is already there. Returns false when it does not fit. */
    private boolean paste(SchematicSession session) {
        clicked = false;
        session.flush();
        BlockGrid grid = shape.grid();
        BlockPos shift = corner.add(anchor(session)).subtract(session.origin());
        // In the order of the layers, so that a room gets it in few and small messages.
        long[] places = new long[(int) shape.blocks()];
        Object[] states = new Object[places.length];
        int count = 0;
        List<BlockState> palette = grid.palette();
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++) {
                    int index = grid.index(x, y, z);
                    if (index == 0) continue;
                    places[count] = BlockPos.asLong(x + shift.getX(), y + shift.getY(), z + shift.getZ());
                    states[count++] = palette.get(index);
                }
            }
        }
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        shape.document().blockEntities().forEach((pos, nbt) -> data.put(pos.add(shift), nbt));
        List<NbtCompound> entities = EntityData.renew(shape.document().entities()).stream().map(entity -> EntityData.move(entity, shift)).toList();
        if (!session.build(new Long2ObjectArrayMap<>(places, states), data, entities)) {
            tell(Text.translatable("opmatica.ui.creative.too_big"));
            return false;
        }
        tell(Text.translatable("opmatica.ui.paste.done", name, SchematicTile.number(shape.blocks())));
        String unaware = entities.isEmpty() || Room.current() == null ? "" : Room.current().withoutEntities();
        if (!unaware.isEmpty()) client.player.sendMessage(Text.translatable("opmatica.ui.paste.older", unaware), false);
        return true;
    }

    private void tell(Text message) { client.inGameHud.setOverlayMessage(message, false); }
}
