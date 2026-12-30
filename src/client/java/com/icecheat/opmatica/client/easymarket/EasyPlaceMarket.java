package com.icecheat.opmatica.client.easymarket;

import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.market.OpsuchtServerGuard;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.util.RayTraceUtils;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import net.minecraft.block.BlockState;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.block.Block;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

public final class EasyPlaceMarket {

    private static volatile boolean enabled = true;
    private static volatile boolean sneakClick = true;
    private static boolean manualSearchConsumed;
    private static final long AUTO_SEARCH_COOLDOWN_MS = 2_000;
    private static long nextAutoSearchMs;

    public static boolean isEnabled() { return enabled; }
    public static void setEnabled(boolean v) { enabled = v; }
    /** Whether sneaking and right-clicking a block with an empty hand searches for it. */
    public static boolean isSneakClick() { return sneakClick; }
    public static void setSneakClick(boolean v) { sneakClick = v; }

    public static ActionResult onBlockUse(PlayerEntity player, World world, Hand hand, BlockHitResult hit) {
        if (!sneakClick || CreativeMode.isActive() || hand != Hand.MAIN_HAND || !player.isSneaking() || !player.getMainHandStack().isEmpty()) {
            return ActionResult.PASS;
        }
        if (manualSearchConsumed) return ActionResult.PASS;

        Block block = world.getBlockState(hit.getBlockPos()).getBlock();
        if (block instanceof AbstractSignBlock) return ActionResult.PASS;
        Item item = block.asItem();
        if (item == Items.AIR) return ActionResult.PASS;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player || client.player == null || client.player.networkHandler == null) {
            return ActionResult.PASS;
        }
        if (!OpsuchtServerGuard.isOpsucht(client)) return ActionResult.PASS;
        if (player.getInventory().contains(item.getDefaultStack())) return ActionResult.PASS;
        // In a schematic the EasyPlace market does the searching.
        if (SprayCanHandler.isAtSchematic(player.getBlockPos(), hit.getBlockPos())) return ActionResult.PASS;
        String name = Registries.ITEM.getId(item).getPath().toUpperCase(java.util.Locale.ROOT);
        MarketCache.keepFresh();
        if (!MarketCache.hasMaterial(name)) return ActionResult.PASS;
        manualSearchConsumed = true;
        sendMarketSearch(client, name);
        return ActionResult.PASS;
    }

    public static void resetManualSearchLatch(MinecraftClient client) {
        if (client.player == null || !client.options.useKey.isPressed()
                || !client.player.isSneaking() || !client.player.getMainHandStack().isEmpty()) {
            manualSearchConsumed = false;
        }
    }

    private static void sendDebug(MinecraftClient client, String msg) {
        if (client.player != null)
            client.player.sendMessage(Text.literal("§7[OPMATICA] §f" + msg), false);
    }

    public static void onEasyPlaceTick(MinecraftClient mc) {
        if (!enabled || CreativeMode.isActive() || mc.player == null || mc.world == null) return;
        if (!OpsuchtServerGuard.isOpsucht(mc)) return;

        MarketCache.keepFresh();

        // Server shop signs use right-click as their own menu interaction. Never
        // let the EasyPlace failure fallback turn that click into a market search.
        if (mc.crosshairTarget instanceof BlockHitResult blockHit
                && mc.world.getBlockState(blockHit.getBlockPos()).getBlock() instanceof AbstractSignBlock) return;

        double reach = mc.player.getBlockInteractionRange();
        RayTraceUtils.RayTraceWrapper traceWrapper = RayTraceUtils.getGenericTrace(
                mc.world, mc.getCameraEntity(), reach, true, true, true);

        if (traceWrapper == null) return;

        if (traceWrapper.getHitType() != RayTraceUtils.RayTraceWrapper.HitType.SCHEMATIC_BLOCK) return;

        BlockPos pos = traceWrapper.getBlockHitResult().getBlockPos();

        assert MinecraftClient.getInstance().world != null;
        BlockState realState = MinecraftClient.getInstance().world.getBlockState(pos);
        if (!realState.isAir()) return;

        World schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) return;

        BlockState schematicState = schematicWorld.getBlockState(pos);
        if (schematicState.isAir()) return;

        ItemStack required = MaterialCache.getInstance()
                .getRequiredBuildItemForState(schematicState);
        if (required.isEmpty()) return;

        Item requiredItem = required.getItem();

        if (!playerHasItem(mc.player, requiredItem)) {
            String name = Registries.ITEM.getId(requiredItem).getPath().toUpperCase(java.util.Locale.ROOT);

            if (MarketCache.isReady() && MarketCache.hasMaterial(name)) {
                // Litematica repeats its failure message while the use key is held.
                long now = System.currentTimeMillis();
                if (now < nextAutoSearchMs) return;
                nextAutoSearchMs = now + AUTO_SEARCH_COOLDOWN_MS;
                sendMarketSearch(mc, name);
            }
        }
    }

    private static boolean playerHasItem(ClientPlayerEntity player, Item item) {
        return player.getInventory().contains(stack -> stack.isOf(item));
    }

    private static void sendMarketSearch(MinecraftClient client, String material) {
        client.player.networkHandler.sendChatCommand("markt search " + material);
    }

    private EasyPlaceMarket() {}
}
