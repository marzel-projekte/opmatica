package com.icecheat.opmatica.client;

import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMenu;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.living.LivingWorld;
import com.icecheat.opmatica.client.easymarket.EasyPlaceMarket;
import com.icecheat.opmatica.client.easymarket.MarketCache;
import com.icecheat.opmatica.client.history.Drafts;
import com.icecheat.opmatica.client.hud.HudCards;
import com.icecheat.opmatica.client.market.OpsuchtServerGuard;
import com.icecheat.opmatica.client.market.OrderAlerts;
import com.icecheat.opmatica.client.market.PlayerList;
import com.icecheat.opmatica.client.plot.PlotCapture;
import com.icecheat.opmatica.client.progress.BuildTracker;
import com.icecheat.opmatica.client.progress.HudSettings;
import com.icecheat.opmatica.client.progress.OpenPlaces;
import com.icecheat.opmatica.client.progress.StandOutlines;
import com.icecheat.opmatica.client.progress.WorldChanges;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import com.icecheat.opmatica.client.ui.screen.OPMaticaScreen;
import com.icecheat.opmatica.client.ui.screen.OnlineScreen;
import com.icecheat.opmatica.client.update.ModUpdate;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Environment(EnvType.CLIENT)
public class OPMaticaClient implements ClientModInitializer {

    private static final ScheduledExecutorService EXECUTOR =
            Executors.newScheduledThreadPool(4, new NamedThreadFactory("OPMatica-Worker"));
    /** Requests can wait for many seconds. With threads of their own they never hold up the other work. */
    private static final ScheduledExecutorService NETWORK =
            Executors.newScheduledThreadPool(6, new NamedThreadFactory("OPMatica-Network"));

    /** For files and calculations. Nothing in here may wait for an answer from the internet. */
    public static ScheduledExecutorService getExecutor() { return EXECUTOR; }
    /** For everything that talks to a server. */
    public static ScheduledExecutorService getNetworkExecutor() { return NETWORK; }

    KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("opmatica", "general"));

    public static KeyBinding OPEN_KEY;
    public static KeyBinding SPRAY_KEY;
    public static KeyBinding MODE_KEY;
    public static KeyBinding COLOR_NEXT_KEY;
    public static KeyBinding COLOR_PREV_KEY;
    public static KeyBinding MATERIALS_KEY;
    public static KeyBinding PROGRESS_KEY;
    public static KeyBinding PLACES_KEY;
    /** Only works in a room. */
    public static KeyBinding PING_KEY;

    @Override
    public void onInitializeClient() {

        ConfigManager.load();

        OPEN_KEY       = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.open",        InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_O,            category));
        SPRAY_KEY      = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.spray",       InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V,            category));
        MODE_KEY       = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.mode",        InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G,      category));
        COLOR_NEXT_KEY = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.color_next",  InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET,category));
        COLOR_PREV_KEY = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.color_prev",  InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_BRACKET, category));

        MATERIALS_KEY  = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.materials",   InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_H,            category));
        PROGRESS_KEY   = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.progress",    InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J,            category));
        PLACES_KEY     = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.places",      InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K,            category));
        PING_KEY       = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.opmatica.ping",        InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_B,            category));

        ClientLifecycleEvents.CLIENT_STARTED.register(this::startFeatures);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            NETWORK.shutdown();
            EXECUTOR.shutdown();
            ConfigManager.flush();
            try {
                // A server that does not answer must not keep the game from closing.
                if (!NETWORK.awaitTermination(1, TimeUnit.SECONDS)) NETWORK.shutdownNow();
                if (!EXECUTOR.awaitTermination(5, TimeUnit.SECONDS)) EXECUTOR.shutdownNow();
            } catch (InterruptedException e) {
                NETWORK.shutdownNow();
                EXECUTOR.shutdownNow();
            }
            ModUpdate.finish();
        }, "OPMatica-shutdown"));
    }

    private void startFeatures(MinecraftClient started) {
        UseBlockCallback.EVENT.register(EasyPlaceMarket::onBlockUse);
        UseBlockCallback.EVENT.register(SprayCanHandler::onBlockUse);
        UseItemCallback.EVENT.register(SprayCanHandler::onUse);
        ClientTickEvents.END_CLIENT_TICK.register(EasyPlaceMarket::resetManualSearchLatch);
        ModUpdate.start();
        PlayerList.report();
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> joined(client)));
        if (started.player != null) joined(started);

        ClientTickEvents.START_CLIENT_TICK.register(client -> CreativeMode.takeKeys());
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
        WorldRenderEvents.END_MAIN.register(context -> CreativeMode.frame());
        WorldRenderEvents.END_MAIN.register(context -> SprayCanHandler.look(started));
        ClientTickEvents.END_CLIENT_TICK.register(OrderAlerts::tick);
        ClientTickEvents.END_CLIENT_TICK.register(OnlineScreen::tick);
        ClientTickEvents.END_CLIENT_TICK.register(Drafts::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(Drafts::stop);
        CreativeMenu.register();
        LivingWorld.register();
        PlotCapture.register();
        WorldChanges.register();
        ClientTickEvents.END_CLIENT_TICK.register(BuildTracker::tick);
        ClientTickEvents.END_CLIENT_TICK.register(OpenPlaces::tick);
        ClientTickEvents.END_CLIENT_TICK.register(WorldChanges::clear);
        ClientTickEvents.END_CLIENT_TICK.register(StandOutlines::tick);
        HudCards.register();
        // One after the other, because a slow computer needs its other cores for the game.
        EXECUTOR.execute(() -> {
            HudCards.loadClasses();
            BuildTracker.loadClasses();
            OPMaticaScreen.loadClasses();
            CreativeMode.loadClasses();
        });
    }

    private static void joined(MinecraftClient client) {
        ModUpdate.announce(client);
        if ((EasyPlaceMarket.isEnabled() || EasyPlaceMarket.isSneakClick()) && OpsuchtServerGuard.isOpsucht(client)) MarketCache.keepFresh();
    }

    /** All OPMatica keys in the order they are shown in the settings. */
    public static List<KeyBinding> keyBindings() {
        return List.of(OPEN_KEY, SPRAY_KEY, MODE_KEY, COLOR_NEXT_KEY, COLOR_PREV_KEY, MATERIALS_KEY, PROGRESS_KEY, PLACES_KEY, PING_KEY);
    }

    private void onEndTick(MinecraftClient client) {
        CreativeMode.tick();
        if (!CreativeMode.isActive()) SprayCanHandler.tick(client);
        if (client.player == null || client.currentScreen != null) return;

        boolean open = false;
        while (OPEN_KEY.wasPressed()) open = true;
        if (open) {
            OPMaticaScreen.open();
            return;
        }
        // The other tools belong to the world of the server.
        if (CreativeMode.isActive()) {
            // What was pressed in the schematic must not happen after leaving it.
            for (KeyBinding key : keyBindings()) while (key.wasPressed()) continue;
            return;
        }

        while (PING_KEY.wasPressed()) continue;
        // A quick click can already be over when the tick ends, it still counts.
        boolean spray = SPRAY_KEY.isPressed();
        while (SPRAY_KEY.wasPressed()) spray = true;
        SprayCanHandler.spray(client, spray);
        SprayCanHandler.tellBlocked(client.player);

        boolean settingsChanged = false;
        while (MODE_KEY.wasPressed()) {
            SprayCanHandler.toggleSprayMode(client);
            settingsChanged = true;
        }
        while (COLOR_NEXT_KEY.wasPressed()) {
            SprayCanHandler.cyclePaintColor(client, true);
            settingsChanged = true;
        }
        while (COLOR_PREV_KEY.wasPressed()) {
            SprayCanHandler.cyclePaintColor(client, false);
            settingsChanged = true;
        }
        while (MATERIALS_KEY.wasPressed()) {
            HudSettings.setMaterials(!HudSettings.materials());
            tellHud(client, "materials", HudSettings.materials());
            settingsChanged = true;
        }
        while (PROGRESS_KEY.wasPressed()) {
            HudSettings.setBar(!HudSettings.bar());
            tellHud(client, "bar", HudSettings.bar());
            settingsChanged = true;
        }
        while (PLACES_KEY.wasPressed()) {
            HudSettings.setPlaces(!HudSettings.places());
            tellHud(client, "places", HudSettings.places());
            settingsChanged = true;
        }
        if (settingsChanged) ConfigManager.save();
    }

    /** Without a schematic nothing appears on the screen, so the message says why. */
    private static void tellHud(MinecraftClient client, String part, boolean shown) {
        String state = !shown ? "off" : BuildTracker.followedName() == null ? "nothing" : "on";
        client.player.sendMessage(Text.translatable("opmatica.hud." + part + "." + state), true);
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String base;
        private final AtomicInteger n = new AtomicInteger(1);

        NamedThreadFactory(String base) { this.base = base; }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, base + "-" + n.getAndIncrement());
            t.setDaemon(true);
            // The game itself comes first.
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        }
    }
}
