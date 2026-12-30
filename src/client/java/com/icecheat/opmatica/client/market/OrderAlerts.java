package com.icecheat.opmatica.client.market;

import com.google.gson.JsonObject;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigData;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.market.BuildOrder.Status;
import com.icecheat.opmatica.client.net.Online;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Tells customers when somebody takes one of their build orders or reports it as finished. The known state of these
 * orders is part of the settings, so that nothing is missed between two games. The server is only asked while an
 * order waits for another player. Everything here runs on the game thread, apart from the request itself.
 */
public final class OrderAlerts {
    private static final long FIRST_CHECK_MS = 20_000;
    private static final long CHECK_MS = 10 * 60_000;
    /** After a failed request, and while the player is away. */
    private static final long SLOW_CHECK_MS = 30 * 60_000;
    private static final long AWAY_MS = 10 * 60_000;
    private static final int TICKS_BETWEEN_LOOKS = 20;
    private static final SystemToast.Type TOAST = new SystemToast.Type(10_000L);

    private static int ticks;
    private static boolean checking;
    /** 0 until the player has joined. */
    private static long nextCheckAt;
    private static long lastCheckAt;
    private static long lastMovedAt;
    private static float lastYaw, lastPitch;
    /** Shows the new state of an order in the interface, or null as long as that was never opened. */
    private static Consumer<BuildOrder> interfaceUpdate;

    public static boolean isEnabled() { return ConfigManager.getConfig().orders.alerts; }

    public static void setEnabled(boolean enabled) { ConfigManager.getConfig().orders.alerts = enabled; }

    static void onUpdate(Consumer<BuildOrder> update) { interfaceUpdate = update; }

    public static void tick(MinecraftClient client) {
        if (++ticks % TICKS_BETWEEN_LOOKS != 0 || client.player == null) return;
        long now = System.currentTimeMillis();
        // Many players stay online while they are away. The direction of view does not change by itself.
        if (client.currentScreen != null || client.player.getYaw() != lastYaw || client.player.getPitch() != lastPitch) {
            lastYaw = client.player.getYaw();
            lastPitch = client.player.getPitch();
            if (now - lastMovedAt > AWAY_MS) nextCheckAt = Math.min(nextCheckAt, Math.max(now, lastCheckAt + CHECK_MS));
            lastMovedAt = now;
        }
        if (nextCheckAt == 0) nextCheckAt = now + FIRST_CHECK_MS;
        if (checking || now < nextCheckAt || !isEnabled() || !Online.isAllowed(Online.Service.ORDERS)
                || !isWaiting(client) || !OpsuchtServerGuard.isOpsucht(client)) return;
        check(client);
    }

    /** True when another player may do something that the customer wants to know. */
    private static boolean isWaiting(MinecraftClient client) {
        return known(client).values().stream().anyMatch(status -> !status.equals(Status.SUBMITTED.id()));
    }

    private static void check(MinecraftClient client) {
        checking = true;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            JsonObject answer = null;
            try {
                answer = OrderApi.mine(true, 0);
            } catch (Exception e) {
                // The next check tries again.
            }
            JsonObject result = answer;
            client.execute(() -> {
                checking = false;
                lastCheckAt = System.currentTimeMillis();
                boolean slow = result == null || lastCheckAt - lastMovedAt > AWAY_MS;
                nextCheckAt = lastCheckAt + (slow ? SLOW_CHECK_MS : CHECK_MS);
                if (result != null) apply(client, OrderStore.decode(result), OrderStore.hasMore(result));
            });
        });
    }

    private static void apply(MinecraftClient client, List<BuildOrder> orders, boolean more) {
        Set<String> found = new HashSet<>();
        for (BuildOrder order : orders) {
            found.add(order.id());
            learn(order);
            if (interfaceUpdate != null) interfaceUpdate.accept(order);
        }
        // Without this, orders that do not exist any more would be asked for again and again.
        if (!more && known(client).keySet().retainAll(found)) ConfigManager.save();
    }

    /** Compares an order with what was known about it. Orders of other customers are left out. */
    static void learn(BuildOrder order) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || ConfigManager.getConfig() == null || !order.customerId().equalsIgnoreCase(playerId(client))) return;
        Map<String, String> known = known(client);
        String before = known.get(order.id());
        Status status = order.status();
        // The public list may be two minutes old. Orders only become open again after they were cancelled.
        if (status.id().equals(before) || status == Status.OPEN && before != null) return;
        if (status == Status.COMPLETED || status == Status.CANCELLED) {
            if (before == null) return;
            known.remove(order.id());
        } else {
            known.put(order.id(), status.id());
        }
        ConfigManager.save();
        if (before == null || !isEnabled()) return;
        if (status == Status.SUBMITTED) show(client, "submitted", order);
        else if (before.equals(Status.OPEN.id()) && (status == Status.ACCEPTED || status == Status.IN_PROGRESS)) show(client, "accepted", order);
    }

    private static void show(MinecraftClient client, String event, BuildOrder order) {
        Text title = Text.translatable("opmatica.orders.alert." + event + ".title");
        Text text = Text.translatable("opmatica.orders.alert." + event, order.contractor(), order.title());
        client.getToastManager().add(SystemToast.create(client, TOAST, title, text));
        client.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0F));
        if (client.player == null) return;
        // Stays readable for players who were away when the popup appeared.
        client.inGameHud.getChatHud().addMessage(Text.literal("[OPMatica] ").formatted(Formatting.GOLD)
                .append(text.copy().formatted(Formatting.YELLOW)));
    }

    /** State of the unfinished orders of the current account by their id. */
    private static Map<String, String> known(MinecraftClient client) {
        ConfigData.OrdersConfig config = ConfigManager.getConfig().orders;
        return config.known.computeIfAbsent(playerId(client), id -> new LinkedHashMap<>());
    }

    private static String playerId(MinecraftClient client) {
        UUID id = client.getSession().getUuidOrNull();
        return id == null ? "" : id.toString();
    }

    private OrderAlerts() {}
}
