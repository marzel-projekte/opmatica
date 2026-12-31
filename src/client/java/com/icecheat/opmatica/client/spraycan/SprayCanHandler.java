package com.icecheat.opmatica.client.spraycan;

import com.google.common.collect.MapMaker;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.creative.CreativeMode;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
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
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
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

    /** A block that has no new colour by then gets the old one back. */
    private static final long GIVE_UP_NANOS = 1_000_000_000L;
    /** Paper ignores everything beyond 9 clicks on blocks in 300 ms. One is left for the delays on the way. */
    private static final int MOST_CLICKS = 8;
    private static final long CLICKS_NANOS = 320_000_000L;
    /** Trying again in every tick at the block in the crosshair leaves room for new blocks. */
    private static final int MOST_WITH_REPEATS = 5;
    private static final int MOST_TARGETS = 64;

    private static final class Target {
        final BlockHitResult hit;
        /** Fixed from the start, so that choosing another colour afterwards does not spray the block again. */
        final String color;
        final long found = System.nanoTime();
        /** What the server has there, or null before the first click. */
        BlockState old;
        /** What the player sees instead, or null when that is the block of the server. */
        BlockState shown;
        long first, last;
        int tries;

        Target(BlockHitResult hit, String color) {
            this.hit = hit;
            this.color = color;
        }

        boolean lacksColor(BlockState state) {
            String actual = extractColor(Registries.BLOCK.getId(state.getBlock()).toString());
            return actual != null && !actual.equals(color);
        }
    }

    private static volatile boolean enabled = true;
    /** True while OPMatica itself uses a can. */
    private static boolean spraying = false;
    /** True when the use of a can was stopped in this tick. */
    private static boolean blocked = false;
    /** When OPMatica last used a can. */
    private static long sprayedAt = System.nanoTime();
    /** The blocks over which the crosshair was moved with the key held, and what the server has answered. */
    private static final Map<BlockPos, Target> targets = new LinkedHashMap<>();
    private static ClientWorld world;
    /** Where the crosshair was in the last frame with the key held, or null. */
    private static BlockHitResult seen;
    /** When the last clicks were sent. */
    private static final Deque<Long> clicks = new ArrayDeque<>();
    /** The slot of the player and the one with the can that is selected instead while the key is held, or -1. */
    private static int handBefore = -1, handNow = -1;
    /** The server has already used a wrong can. From then on there is only one colour per tick. */
    private static boolean careful;
    /** How long the server usually takes to confirm a colour. */
    private static long answerNanos = 100_000_000L;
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
    public static ActionResult onBlockUse(PlayerEntity player, World world, Hand hand, BlockHitResult hit) { return onUse(player, world, hand); }

    /** Also without a block, because the server may look for one itself and colour it with the can in the hand. */
    public static ActionResult onUse(PlayerEntity player, World world, Hand hand) {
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

    /** Remembers every block that the crosshair passes while the key is held. Call it in every frame, because in one tick there can be several. */
    public static void look(MinecraftClient client) {
        if (!enabled || client.player == null || client.world == null || client.currentScreen != null || CreativeMode.isActive()
                || !OPMaticaClient.SPRAY_KEY.isPressed() || !(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            seen = null;
            return;
        }
        pass(client, hit);
    }

    /** Adds the block and everything between it and the last one. */
    private static void pass(MinecraftClient client, BlockHitResult hit) {
        if (seen != null && seen.getBlockPos().getManhattanDistance(hit.getBlockPos()) > 1) {
            // Fast players jump over blocks from one look to the next.
            Vec3d eyes = client.player.getEyePos(), from = seen.getPos(), to = hit.getPos();
            double reach = client.player.getBlockInteractionRange();
            int steps = Math.min(32, (int) Math.ceil(from.distanceTo(to) / 0.3));
            for (int i = 1; i < steps; i++) {
                Vec3d way = from.lerp(to, (double) i / steps).subtract(eyes).normalize().multiply(reach);
                BlockHitResult between = client.world.raycast(new RaycastContext(eyes, eyes.add(way), RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, client.player));
                if (between.getType() == HitResult.Type.BLOCK) add(client.world, between);
            }
        }
        add(client.world, hit);
        seen = hit;
    }

    private static void add(ClientWorld now, BlockHitResult hit) {
        if (now != world) {
            targets.clear();
            world = now;
        }
        BlockPos pos = hit.getBlockPos();
        if (targets.size() >= MOST_TARGETS) return;
        String color = neededColor(pos, now.getBlockState(pos));
        if (color == null) return;
        Target known = targets.get(pos);
        if (known == null || !isOpen(known) || known.shown == null && !known.color.equals(color)) targets.put(pos.toImmutable(), new Target(hit, color));
    }

    /** The colour that a block should get, or null when it stays as it is. */
    private static String neededColor(BlockPos pos, BlockState now) {
        // Only blocks that already have a colour can be recoloured.
        String actual = extractColor(Registries.BLOCK.getId(now.getBlock()).toString());
        if (actual == null) return null;
        String needed = paintColor;
        if (sprayMode == SprayMode.SCHEMATIC) {
            WorldSchematic schematic = SchematicWorldHandler.getSchematicWorld();
            needed = schematic == null ? null : extractColor(Registries.BLOCK.getId(schematic.getBlockState(pos).getBlock()).toString());
        }
        return actual.equals(needed) ? null : needed;
    }

    /** Sprays as many blocks as the server accepts, new ones first. Call it at the end of every tick without an open screen. */
    public static void spray(MinecraftClient client, boolean held) {
        ClientPlayerEntity player = client.player;
        BlockPos current = null;
        if (held && enabled && client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            pass(client, hit);
            current = hit.getBlockPos();
        }
        if (targets.isEmpty() || world != client.world) return;

        long now = System.nanoTime();
        while (!clicks.isEmpty() && now - clicks.peek() > CLICKS_NANOS) clicks.remove();
        Map<String, List<Target>> byColor = new LinkedHashMap<>();
        int used = clicks.size();
        for (boolean repeat : new boolean[]{false, true}) {
            for (Iterator<Target> all = targets.values().iterator(); all.hasNext() && used < MOST_CLICKS; ) {
                Target target = all.next();
                BlockPos pos = target.hit.getBlockPos();
                if (repeat != (target.old != null)) continue;
                if (repeat && (pos.equals(current) ? used >= MOST_WITH_REPEATS : now - target.last < answerNanos * 3 / 2 + 50_000_000L)) continue;
                if (!target.lacksColor(repeat ? target.old : world.getBlockState(pos)) || !player.canInteractWithBlockAt(pos, 1)) {
                    if (!repeat) all.remove();
                    continue;
                }
                byColor.computeIfAbsent(target.color, any -> new ArrayList<>()).add(target);
                used++;
            }
        }

        PlayerInventory inventory = player.getInventory();
        for (Map.Entry<String, List<Target>> entry : byColor.entrySet()) {
            String color = entry.getKey();
            int slot = findSprayCanSlot(player, color);
            if (slot >= 9) {
                // The last one goes back first, which can also move the one that is needed.
                putBack(client, player);
                slot = findSprayCanSlot(player, color);
            }
            if (slot == -1) {
                for (Target target : entry.getValue()) if (target.old == null) targets.remove(target.hit.getBlockPos());
                continue;
            }
            // The player may have chosen another slot in the meantime.
            if (handBefore == -1 || inventory.getSelectedSlot() != handNow) handBefore = inventory.getSelectedSlot();
            if (slot >= 9) {
                swap(client, player, slot, handBefore);
                takenFrom = slot;
                takenTo = handBefore;
                takenColor = color;
                slot = handBefore;
            }

            // Minecraft tells the server about the slot itself before the click.
            inventory.setSelectedSlot(slot);
            handNow = slot;
            for (Target target : entry.getValue()) {
                target.last = now;
                useCan(client, player, target.hit);
                clicks.add(now);
                showColor(target, color, now);
            }
            if (careful) break;
        }
    }

    private static boolean isOpen(Target target) { return target.old == null || target.lacksColor(target.old); }

    /** The player gets back what they had in the hand. */
    private static void restoreHand(MinecraftClient client, ClientPlayerEntity player) {
        if (handBefore != -1 && player.getInventory().getSelectedSlot() == handNow) player.getInventory().setSelectedSlot(handBefore);
        handBefore = handNow = -1;
        putBack(client, player);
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
        if (world != client.world) {
            targets.clear();
            world = client.world;
        }
        long now = System.nanoTime();
        boolean stop = !enabled || client.currentScreen != null;
        BlockPos current = seen == null ? null : seen.getBlockPos();
        targets.values().removeIf(target -> {
            if (target.old == null) return stop || now - target.found > GIVE_UP_NANOS;
            if (now - target.first <= GIVE_UP_NANOS) return false;
            // The server does not want it. While the player still looks there, it goes on without showing the colour.
            if (target.shown != null && world.getBlockState(target.hit.getBlockPos()) == target.shown) world.setBlockState(target.hit.getBlockPos(), target.old, Block.NOTIFY_ALL | Block.FORCE_STATE);
            target.shown = null;
            return stop || !target.hit.getBlockPos().equals(current);
        });
        if (stop || !OPMaticaClient.SPRAY_KEY.isPressed() && targets.values().stream().noneMatch(SprayCanHandler::isOpen)) restoreHand(client, client.player);
    }

    /** The server tells what a block is now. Returns true when the player should go on seeing the new colour. */
    public static boolean onServerBlock(ClientWorld from, BlockPos pos, BlockState state) {
        Target target = from == world ? targets.get(pos) : null;
        if (target == null || target.old == null) return false;
        // Many servers first repeat the old block and change it a bit later.
        if (state == target.old) return target.shown != null;
        if (!isOpen(target) && System.nanoTime() - target.last > 2 * answerNanos) {
            // It was already right, so this has nothing to do with the clicks.
            targets.remove(pos);
            return false;
        }
        target.old = state;
        if (isOpen(target)) {
            // The server has used another can than the one in the hand of the player. The next try corrects it.
            careful = true;
            return target.shown != null;
        }
        if (target.tries == 1) answerNanos = Math.min(400_000_000L, (answerNanos * 4 + System.nanoTime() - target.first) / 5);
        target.shown = null;
        return false;
    }

    /** Shows the new colour at once instead of after the answer of the server. */
    private static void showColor(Target target, String color, long now) {
        BlockPos pos = target.hit.getBlockPos();
        target.tries++;
        if (target.old != null) return;
        target.first = now;
        target.old = world.getBlockState(pos);
        // Banners, beds and boxes are more than a colour.
        if (target.old.hasBlockEntity()) return;
        Identifier id = Registries.BLOCK.getId(target.old.getBlock());
        int length = extractColor(id.toString()).length();
        target.shown = Registries.BLOCK.get(id.withPath(path -> color + path.substring(length))).getStateWithProperties(target.old);
        world.setBlockState(pos, target.shown, Block.NOTIFY_ALL | Block.FORCE_STATE);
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

    private SprayCanHandler() {}
}
