package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.ui.page.SchematicTile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ColorHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.debug.gizmo.GizmoDrawing;

import java.util.List;

/**
 * The measuring tape of OPSUCHT, with which the player marks two blocks and sees how far they are apart. It only looks
 * at the schematic and never changes it, so guests may use it as well. Main thread only.
 */
final class MeasuringTape {
    /** The resource pack of the server shows this number as a tape. Without it one sees golden horse armor. */
    private static final Identifier MODEL = Identifier.ofVanilla("golden_horse_armor");
    private static final float MODEL_DATA = 988;
    private static final int LAST_HOTBAR_SLOT = 8;
    private static final double REACH = 96;
    /** Minecraft fades a message out after a while, in ticks. */
    private static final int REPEAT_TICKS = 40;
    private static final int FIRST = 0xFFFF5A5A, SECOND = 0xFF5AC8FA, REGION = 0xFFFFC642;
    private static final int LIGHT = 0xFFE36B, GOLD = 0xFFB92F, DARK = 0xBF7A18;

    private final MinecraftClient client = MinecraftClient.getInstance();
    /** Relative to the anchor of the session, because that is the same in every world of this schematic. */
    private BlockPos first, second;
    private Text message;
    private int ticks;

    // ---- The item --------------------------------------------------------------------------------------------

    static ItemStack item() {
        NbtCompound ability = new NbtCompound(), items = new NbtCompound(), data = new NbtCompound();
        ability.putInt("MEASURING_TAPE", 1);
        NbtList abilities = new NbtList();
        abilities.add(ability);
        items.put("abilities", abilities);
        data.put("IWCustomItems", items);

        ItemStack stack = new ItemStack(Items.GOLDEN_HORSE_ARMOR);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        stack.set(DataComponentTypes.ITEM_MODEL, MODEL);
        stack.set(DataComponentTypes.CUSTOM_MODEL_DATA, new CustomModelDataComponent(List.of(MODEL_DATA), List.of(), List.of(), List.of()));
        // Otherwise the armor points of a horse would be below the description.
        stack.set(DataComponentTypes.ATTRIBUTE_MODIFIERS, AttributeModifiersComponent.DEFAULT);
        stack.set(DataComponentTypes.CUSTOM_NAME, golden("name", Style.EMPTY.withBold(true).withItalic(false)));
        stack.set(DataComponentTypes.LORE, new LoreComponent(List.of(
                Text.empty(),
                golden("lore.1", Style.EMPTY.withItalic(true)),
                golden("lore.2", Style.EMPTY.withItalic(true)),
                Text.empty(),
                line("signed", Formatting.GRAY, colored("OPSUCHT", Formatting.RED), colored("01.11.2026", Formatting.AQUA)),
                Text.empty(),
                effect("first", "left"),
                effect("second", "right"),
                Text.empty(),
                line("kind", Formatting.GRAY, colored("»", Formatting.DARK_GRAY), line("kind.item", Formatting.AQUA)),
                line("rarity", Formatting.GRAY, colored("»", Formatting.DARK_GRAY), line("rarity.priceless", Formatting.AQUA)))));
        return stack;
    }

    private static Text effect(String corner, String button) {
        return line("effect", Formatting.GRAY, colored("➥", Formatting.DARK_GRAY), line("effect." + corner, Formatting.GREEN),
                line("effect." + button, Formatting.DARK_GRAY).styled(style -> style.withItalic(true)));
    }

    private static MutableText line(String key, Formatting color, Object... parts) {
        return Text.translatable("opmatica.ui.tape." + key, parts).styled(style -> style.withColor(color).withItalic(false));
    }

    private static MutableText colored(String text, Formatting color) { return Text.literal(text).formatted(color); }

    /** Every letter has a colour of its own, so the language is the one that was chosen when the item was made. */
    private static Text golden(String key, Style style) {
        String text = Text.translatable("opmatica.ui.tape." + key).getString();
        MutableText result = Text.empty().setStyle(style);
        for (int i = 0; i < text.length(); i++) {
            float place = 2F * i / Math.max(1, text.length() - 1);
            int color = place < 1 ? ColorHelper.lerp(place, LIGHT, GOLD) : ColorHelper.lerp(place - 1, GOLD, DARK);
            result.append(Text.literal(text.substring(i, i + 1)).withColor(color & 0xFFFFFF));
        }
        return result;
    }

    /** Also true for a real one from the server. */
    static boolean is(ItemStack stack) {
        CustomModelDataComponent data = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        return data != null && !data.floats().isEmpty() && data.floats().getFirst() == MODEL_DATA && MODEL.equals(stack.get(DataComponentTypes.ITEM_MODEL));
    }

    /** Gives the player one, unless they have one or there is no room. */
    static void give(PlayerInventory inventory) {
        for (int i = 0; i < inventory.size(); i++) if (is(inventory.getStack(i))) return;
        int slot = inventory.getStack(LAST_HOTBAR_SLOT).isEmpty() ? LAST_HOTBAR_SLOT : inventory.getEmptySlot();
        if (slot >= 0) inventory.setStack(slot, item());
    }

    // ---- Measuring -------------------------------------------------------------------------------------------

    /** Takes the clicks before Minecraft gets them, so that nothing is built or broken. Call it at the start of a tick without an open screen. */
    void handleKeys(SchematicSession session) {
        if (session.player.isSpectator() || !is(session.player.getMainHandStack())) return;
        if (take(client.options.attackKey)) mark(session, true);
        if (take(client.options.useKey)) mark(session, false);
    }

    private static boolean take(KeyBinding key) {
        boolean pressed = false;
        while (key.wasPressed()) pressed = true;
        // Otherwise Minecraft would go on as if it was held down.
        key.setPressed(false);
        return pressed;
    }

    private void mark(SchematicSession session, boolean one) {
        BlockPos pos = target(session, REACH);
        if (pos == null) return;
        if (one) first = pos;
        else second = pos;
        message = first == null || second == null
                ? Text.translatable("opmatica.ui.tape.marked." + (one ? "first" : "second"), Text.keybind((one ? client.options.useKey : client.options.attackKey).getId()))
                : size(first, second);
        ticks = 0;
    }

    /** The block at which the player looks, relative to the anchor of the session. Null when there is none. */
    static BlockPos target(SchematicSession session, double reach) {
        ClientPlayerEntity player = session.player;
        Vec3d eyes = player.getEyePos();
        BlockHitResult hit = session.world.raycast(new RaycastContext(eyes, eyes.add(player.getRotationVector().multiply(reach)),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        return hit.getType() == HitResult.Type.MISS ? null : hit.getBlockPos().subtract(anchor(session));
    }

    private static Text size(BlockPos from, BlockPos to) {
        int x = Math.abs(from.getX() - to.getX()) + 1, y = Math.abs(from.getY() - to.getY()) + 1, z = Math.abs(from.getZ() - to.getZ()) + 1;
        return Text.translatable("opmatica.ui.tape.size", Math.max(x, z), Math.min(x, z), y, SchematicTile.number((long) x * y * z));
    }

    /** Shows what is marked while the player holds the tape in one of their hands. */
    void tick(SchematicSession session) {
        if (message == null || session.player.isSpectator() || !is(session.player.getMainHandStack()) && !is(session.player.getOffHandStack())) {
            ticks = 0;
            return;
        }
        if (ticks++ % REPEAT_TICKS == 0) client.inGameHud.setOverlayMessage(message, false);
        BlockPos anchor = anchor(session);
        if (first != null && second != null) outline(Box.enclosing(first.add(anchor), second.add(anchor)), 0.005, REGION);
        if (first != null) outline(new Box(first.add(anchor)), 0.01, FIRST);
        if (second != null) outline(new Box(second.add(anchor)), 0.015, SECOND);
    }

    private static void outline(Box box, double distance, int color) {
        GizmoDrawing.box(box.expand(distance), DrawStyle.stroked(color, 2)).ignoreOcclusion();
    }

    private static BlockPos anchor(SchematicSession session) { return BlockPos.ofFloored(session.anchor()); }
}
