package com.icecheat.opmatica.client.spraycan;

import com.google.common.collect.MapMaker;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.mixin.client.ClientWorldAccessor;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PendingUpdateManager;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;


import java.util.*;

public final class SprayCanHandler {

    public static final String PREFIX = "§c§lOPMATICA§8 » §b";

    public enum SprayMode {
        SCHEMATIC("Schematic"),
        PAINT("Paint");

        public final String label;
        SprayMode(String label) { this.label = label; }
    }

    public enum SpraySize {
        ONE_BY_ONE("1x1", 1);

        public final String label;
        public final int n;
        SpraySize(String label, int n) { this.label = label; this.n = n; }
    }

    public static final List<String> COLOR_LIST = List.of(
            "black", "blue", "brown", "cyan", "gray", "green",
            "light_blue", "light_gray", "lime", "magenta", "orange",
            "pink", "purple", "red", "white", "yellow"
    );

    private static final Set<String> MINECRAFT_COLORS = new LinkedHashSet<>(COLOR_LIST);

    private static final Set<String> DYEABLE_SUFFIXES = Set.of(
            "wool", "carpet", "concrete", "concrete_powder",
            "terracotta", "glazed_terracotta", "banner", "wall_banner",
            "shulker_box", "stained_glass", "stained_glass_pane", "bed"
    );

    private static SprayMode sprayMode = SprayMode.SCHEMATIC;
    private static SpraySize spraySize = SpraySize.ONE_BY_ONE;
    private static String paintColor = "white";

    private static final long ANSWER_NANOS = 1_000_000_000L;
    private static volatile boolean enabled = true;
    /** True while OPMatica itself uses a can. */
    private static boolean spraying = false;
    /** True when the use of a can was stopped in this tick. */
    private static boolean blocked = false;
    /** When OPMatica last used a can. */
    private static long sprayedAt = System.nanoTime();
    /** The number of the last click whose colour is shown although the server has not answered yet, or -1. */
    private static int unanswered = -1;
    /** Blocks whose new colour the server has not confirmed yet, as they are on the server. They are sprayed again while the player looks at them. */
    private static final Map<BlockPos, BlockState> unconfirmed = new HashMap<>();
    /** While the key is held, a can from the inventory stays in this place of the hotbar. {@code takenFrom} is -1 without one. */
    private static int takenFrom = -1, takenTo;
    private static String takenColor;

    public static boolean isEnabled() { return enabled; }
    public static void setEnabled(boolean v) { enabled = v; }
    public static SpraySize getSpraySize() { return spraySize; }
    public static SprayMode getSprayMode() { return sprayMode; }
    public static String getPaintColor() { return paintColor; }


    public static void setSprayMode(SprayMode mode) {
        if (mode != null) sprayMode = mode;
    }

    public static void setSpraySize(SpraySize size) {
        if (size != null) spraySize = size;
    }

    public static void setPaintColorInternal(String color) {
        if (color != null && MINECRAFT_COLORS.contains(color.toLowerCase(Locale.ROOT))) {
            paintColor = color.toLowerCase(Locale.ROOT);
        }
    }

    public static void cycleSpreySize(MinecraftClient client) {
        SpraySize[] v = SpraySize.values();
        spraySize = v[(spraySize.ordinal() + 1) % v.length];
        sendActionBar(client, "Spray size: §e" + spraySize.label);
    }

    public static void toggleSprayMode(MinecraftClient client) {
        sprayMode = (sprayMode == SprayMode.SCHEMATIC) ? SprayMode.PAINT : SprayMode.SCHEMATIC;
        if (sprayMode == SprayMode.PAINT)
            sendActionBar(client, "Mode: §ePaint §7(color: §e" + paintColor + "§7)");
        else
            sendActionBar(client, "Mode: §eSchematic");
    }

    public static void cyclePaintColor(MinecraftClient client, boolean forward) {
        int idx = COLOR_LIST.indexOf(paintColor);
        int next = (idx + (forward ? 1 : -1) + COLOR_LIST.size()) % COLOR_LIST.size();
        paintColor = COLOR_LIST.get(next);
        sendActionBar(client, "Paint color: §e" + paintColor);
    }

    public static void sendActionBar(MinecraftClient client, String msg) {
        if (client.player != null)
            client.player.sendMessage(Text.literal(PREFIX + msg), true);
    }

    /**
     * With the spray key on the use key, one click counts twice: Minecraft uses the can in the hand
     * before OPMatica picks the right one. While the click belongs to OPMatica, only OPMatica sprays.
     */
    public static ActionResult onBlockUse(PlayerEntity player, World world, Hand hand, BlockHitResult hit) {
        if (!world.isClient() || spraying || !enabled || CreativeMode.isActive()) return ActionResult.PASS;
        KeyBinding sprayKey = OPMaticaClient.SPRAY_KEY;
        boolean shared = !sprayKey.isUnbound() && sprayKey.equals(MinecraftClient.getInstance().options.useKey);
        if (!shared && !sprayKey.isPressed()) return ActionResult.PASS;
        if (sprayCanColor(player.getStackInHand(hand)) == null) return ActionResult.PASS;
        blocked = true;
        // FAIL sends nothing to the server and also stops the use of the item itself.
        return ActionResult.FAIL;
    }

    /** Says why nothing happened when a click was blocked and OPMatica has not sprayed either. At the end of a tick, after the spraying. */
    public static void tellBlocked(ClientPlayerEntity player) {
        if (blocked && System.nanoTime() - sprayedAt > 1_000_000_000) player.sendMessage(Text.translatable("opmatica.spray.blocked").formatted(Formatting.GOLD), true);
        blocked = false;
    }

    /** Whether the player stands in or on an active placement, or clicks a block inside one. */
    public static boolean isAtSchematic(BlockPos player, BlockPos clicked) {
        for (SchematicPlacement placement : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            if (!placement.isEnabled()) continue;
            for (Box region : placement.getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED).values()) {
                BlockBox box = BlockBox.create(region.getPos1(), region.getPos2());
                if (box.contains(clicked) || box.expand(1).contains(player)) return true;
            }
        }
        return false;
    }

    public static void onSprayKeyHeld(MinecraftClient client) {
        if (!enabled) return;
        if (client.player == null || client.world == null) return;

        HitResult hit = client.crosshairTarget;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return;

        if (sprayMode == SprayMode.SCHEMATIC) {
            WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
            if (schematicWorld == null) return;
            sprayBatch(client, client.player, schematicWorld,
                    buildGrid((BlockHitResult) hit, spraySize), null);
        } else {
            sprayBatch(client, client.player, null,
                    buildGrid((BlockHitResult) hit, spraySize), paintColor);
        }
    }

    private static void sprayBatch(MinecraftClient client, ClientPlayerEntity player,
                                   WorldSchematic schematicWorld,
                                   List<BlockHitResult> hits, String forcedColor) {
        Map<String, List<BlockHitResult>> byColor = new LinkedHashMap<>();

        for (BlockHitResult hit : hits) {
            BlockPos pos = hit.getBlockPos();
            String needed;

            if (forcedColor != null) {
                String worldId = Registries.BLOCK
                        .getId(onServer(client.world, pos).getBlock()).toString();
                if (!isDyeable(worldId)) continue;
                if (forcedColor.equals(extractColor(worldId))) continue;
                needed = forcedColor;
            } else {
                if (schematicWorld == null) continue;
                needed = extractColor(Registries.BLOCK
                        .getId(getSchematicBlockState(schematicWorld, pos).getBlock()).toString());
                if (needed == null) continue;
                String actual = extractColor(Registries.BLOCK
                        .getId(onServer(client.world, pos).getBlock()).toString());
                // Only blocks that already have a colour can be recoloured.
                if (actual == null || needed.equals(actual)) continue;
            }

            byColor.computeIfAbsent(needed, k -> new ArrayList<>()).add(hit);
        }

        if (byColor.isEmpty()) return;

        int prev = player.getInventory().player.getInventory().getSelectedSlot();

        for (Map.Entry<String, List<BlockHitResult>> entry : byColor.entrySet()) {
            String color = entry.getKey();
            List<BlockHitResult> group = entry.getValue();

            int slot = findSprayCanSlot(player, color);
            if (slot >= 9) {
                // The last one goes back first, which can also move the one that is needed.
                putBack(client, player);
                slot = findSprayCanSlot(player, color);
            }
            if (slot == -1) continue;
            if (slot >= 9) {
                swap(client, player, slot, prev);
                takenFrom = slot;
                takenTo = prev;
                takenColor = color;
                slot = prev;
            }

            // Minecraft tells the server about the slot itself, before the click and in the next tick.
            player.getInventory().setSelectedSlot(slot);
            for (BlockHitResult h : group) {
                useCan(client, player, h);
                showColor(client.world, player, h.getBlockPos(), color);
            }
            player.getInventory().setSelectedSlot(prev);
        }
    }

    private static void swap(MinecraftClient client, ClientPlayerEntity player, int slot, int hotbar) {
        client.interactionManager.clickSlot(player.playerScreenHandler.syncId, slot, hotbar, SlotActionType.SWAP, player);
    }

    /** Puts the can from the inventory back to where it was. */
    private static void putBack(MinecraftClient client, ClientPlayerEntity player) {
        // With a chest open, the server does not accept clicks in the inventory.
        if (takenFrom == -1 || player.currentScreenHandler != player.playerScreenHandler) return;
        // Somebody may have moved it in the meantime.
        if (isSprayCanOfColor(player.getInventory().getStack(takenTo), takenColor)) swap(client, player, takenFrom, takenTo);
        takenFrom = -1;
    }

    /** Call it at the end of every client tick outside of the Player Mode, also while a screen is open. */
    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) return;
        if (!OPMaticaClient.SPRAY_KEY.isPressed()) putBack(client, client.player);
        // The server has ignored the click, so nothing else would take the colour back.
        if (unanswered != -1 && System.nanoTime() - sprayedAt > ANSWER_NANOS) {
            client.world.handlePlayerActionResponse(unanswered);
            unanswered = -1;
            unconfirmed.clear();
        }
    }

    private static BlockState onServer(ClientWorld world, BlockPos pos) { return unconfirmed.getOrDefault(pos, world.getBlockState(pos)); }

    /** The server has told what a block is now. */
    public static void onServerBlock(BlockPos pos, BlockState state) {
        // Many servers first repeat the old block and change it a bit later.
        if (!unconfirmed.isEmpty() && unconfirmed.get(pos) != state) unconfirmed.remove(pos);
    }

    /** Shows the new colour at once. If the server answers something else, Minecraft takes the colour back. */
    private static void showColor(ClientWorld world, ClientPlayerEntity player, BlockPos pos, String color) {
        BlockState old = onServer(world, pos);
        Identifier id = Registries.BLOCK.getId(old.getBlock());
        String oldColor = extractColor(id.toString());
        // Banners, beds and boxes are more than a colour.
        if (oldColor == null || old.hasBlockEntity()) return;
        Block block = Registries.BLOCK.get(id.withPath(path -> color + path.substring(oldColor.length())));
        world.setBlockState(pos, block.getStateWithProperties(old), Block.NOTIFY_ALL | Block.FORCE_STATE);
        PendingUpdateManager pending = ((ClientWorldAccessor) world).opmatica$getPendingUpdateManager();
        pending.addPendingUpdate(pos, old, player);
        unanswered = pending.getSequence();
        unconfirmed.put(pos.toImmutable(), old);
    }

    private static void useCan(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        spraying = true;
        sprayedAt = System.nanoTime();
        try {
            client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        } finally {
            spraying = false;
        }
        player.swingHand(Hand.MAIN_HAND);
    }

    private static List<BlockHitResult> buildGrid(BlockHitResult origin, SpraySize size) {
        if (size.n == 1) return List.of(origin);
        BlockPos center = origin.getBlockPos();
        Direction face = origin.getSide();
        if (size.n % 2 == 1)
            return buildOddGrid(center, face, (size.n - 1) / 2);
        else
            return buildEvenGrid(center, face, origin.getPos(), size.n);
    }

    private static List<BlockHitResult> buildOddGrid(BlockPos center, Direction face, int radius) {
        List<BlockHitResult> list = new ArrayList<>((2 * radius + 1) * (2 * radius + 1));
        for (int a = -radius; a <= radius; a++)
            for (int b = -radius; b <= radius; b++)
                list.add(makeFaceHit(planeOffset(center, face, a, b), face));
        return list;
    }

    private static List<BlockHitResult> buildEvenGrid(BlockPos center, Direction face, Vec3d hitVec, int n) {
        double fracA = getFrac(hitVec, center, face, true);
        double fracB = getFrac(hitVec, center, face, false);
        int half = n / 2;
        int startA = fracA < 0.5 ? -half : -(half - 1);
        int startB = fracB < 0.5 ? -half : -(half - 1);
        List<BlockHitResult> list = new ArrayList<>(n * n);
        for (int a = startA; a < startA + n; a++)
            for (int b = startB; b < startB + n; b++)
                list.add(makeFaceHit(planeOffset(center, face, a, b), face));
        return list;
    }

    private static BlockPos planeOffset(BlockPos pos, Direction face, int a, int b) {
        return switch (face.getAxis()) {
            case Y -> pos.add(a, 0, b);
            case X -> pos.add(0, a, b);
            case Z -> pos.add(a, b, 0);
        };
    }

    private static double getFrac(Vec3d hit, BlockPos pos, Direction face, boolean first) {
        return switch (face.getAxis()) {
            case Y -> first ? (hit.x - pos.getX()) : (hit.z - pos.getZ());
            case X -> first ? (hit.y - pos.getY()) : (hit.z - pos.getZ());
            case Z -> first ? (hit.x - pos.getX()) : (hit.y - pos.getY());
        };
    }

    private static BlockHitResult makeFaceHit(BlockPos pos, Direction face) {
        double x = pos.getX() + 0.5, y = pos.getY() + 0.5, z = pos.getZ() + 0.5;
        switch (face) {
            case UP -> y = pos.getY() + 1.0;
            case DOWN -> y = pos.getY() + 0.0;
            case NORTH -> z = pos.getZ() + 0.0;
            case SOUTH -> z = pos.getZ() + 1.0;
            case EAST -> x = pos.getX() + 1.0;
            case WEST -> x = pos.getX() + 0.0;
        }
        return new BlockHitResult(new Vec3d(x, y, z), face, pos, false);
    }

    private static boolean isDyeable(String blockId) {
        int colon = blockId.indexOf(':');
        String path = colon >= 0 ? blockId.substring(colon + 1) : blockId;
        for (String color : MINECRAFT_COLORS) {
            if (path.startsWith(color + "_") &&
                    DYEABLE_SUFFIXES.contains(path.substring(color.length() + 1))) return true;
        }
        return false;
    }

    /** The can in the hand comes first, then the hotbar, then the inventory. -1 when there is none. */
    private static int findSprayCanSlot(ClientPlayerEntity player, String color) {
        PlayerInventory inventory = player.getInventory();
        if (isSprayCanOfColor(inventory.getSelectedStack(), color)) return inventory.getSelectedSlot();
        for (int s = 0; s < 36; s++) if (isSprayCanOfColor(inventory.getStack(s), color)) return s;
        return -1;
    }

    static boolean isSprayCanOfColor(ItemStack stack, String requiredColor) {
        return requiredColor.equalsIgnoreCase(sprayCanColor(stack));
    }

    /** Reading the data of an item copies all of it, and the whole inventory is searched while the key is held. The data never changes. */
    private static final Map<NbtComponent, Optional<String>> KNOWN_COLORS = new MapMaker().weakKeys().makeMap();

    /** The colour of a spray can, or null when the item is not a spray can. */
    private static String sprayCanColor(ItemStack stack) {
        NbtComponent data = stack.isEmpty() ? null : stack.get(DataComponentTypes.CUSTOM_DATA);
        return data == null ? null : KNOWN_COLORS.computeIfAbsent(data, unknown -> Optional.ofNullable(readColor(unknown))).orElse(null);
    }

    private static String readColor(NbtComponent data) {
        NbtCompound root = data.copyNbt();

        if (!root.contains("IWCustomItems")) return null;
        NbtCompound iw = root.getCompound("IWCustomItems").orElse(null);
        if (iw == null) return null;

        if (!iw.contains("abilities")) return null;
        NbtList abilities = iw.getList("abilities").orElse(null);
        if (abilities == null) return null;

        boolean isReplacer = false;
        for (int i = 0; i < abilities.size(); i++) {
            NbtCompound entry = abilities.getCompound(i).orElse(null);
            if (entry != null && entry.contains("COLOR_REPLACER")) {
                isReplacer = true;
                break;
            }
        }
        if (!isReplacer) return null;

        if (!iw.contains("customData")) return null;
        NbtCompound customData = iw.getCompound("customData").orElse(null);
        if (customData == null) return null;

        return customData.getString("color").orElse(null);
    }

    static String extractColor(String blockId) {
        int colon = blockId.indexOf(':');
        String path = colon >= 0 ? blockId.substring(colon + 1) : blockId;
        for (String color : MINECRAFT_COLORS) {
            if (path.startsWith(color + "_")) {
                String suffix = path.substring(color.length() + 1);
                if (DYEABLE_SUFFIXES.contains(suffix)) return color;
            }
        }
        return null;
    }

    static BlockState getSchematicBlockState(World schematicWorld, BlockPos pos) {
        return schematicWorld.getBlockState(pos);
    }

    public static void sprayAtPosition(MinecraftClient client, BlockPos pos) {
        if (!enabled || client.player == null || client.world == null) return;

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) return;

        BlockHitResult fakeHit = new BlockHitResult(
                new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
                Direction.UP,
                pos,
                false
        );
        
        if (sprayMode == SprayMode.SCHEMATIC) {
            sprayBatch(client, client.player, schematicWorld, List.of(fakeHit), null);
        } else {
            sprayBatch(client, client.player, null, List.of(fakeHit), paintColor);
        }
    }

    public static void spraySchematicAtPosition(MinecraftClient client, BlockPos pos) {
        if (!enabled || client.player == null || client.world == null) return;

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) return;

        BlockHitResult fakeHit = new BlockHitResult(
                new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
                Direction.UP,
                pos,
                false
        );

        sprayBatch(client, client.player, schematicWorld, List.of(fakeHit), null);
    }

    private SprayCanHandler() {}
}
