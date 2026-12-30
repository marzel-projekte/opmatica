package com.icecheat.opmatica.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.easymarket.EasyPlaceMarket;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.spraycan.SprayCanHandler;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.net.Online;
import com.icecheat.opmatica.client.ui.core.Theme;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.core.UiSettings;
import com.icecheat.opmatica.client.update.ModUpdate;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            FabricLoader.getInstance().getConfigDir().resolve("opmatica.json");

    private static final long WRITE_DELAY_MS = 500;
    /** What still has to be written, or null. */
    private static final AtomicReference<String> UNWRITTEN = new AtomicReference<>();

    private static ConfigData config;

    public static void load() {
        try {
            if (Files.notExists(CONFIG_PATH)) {
                config = new ConfigData(); // uses your inline defaults
                save();                    // writes opmatica.json for next launch
                apply();
                return;
            }

            try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                config = GSON.fromJson(reader, ConfigData.class);
            }

            // Gson returns null for an empty file and leaves removed sections null.
            if (config == null) config = new ConfigData();
            if (config.sprayCanHandler == null) config.sprayCanHandler = new ConfigData.SprayCanHandlerConfig();
            if (config.easyPlaceMarket == null) config.easyPlaceMarket = new ConfigData.EasyPlaceMarketConfig();
            if (config.mapartMarket == null) config.mapartMarket = new ConfigData.MapartMarketConfig();
            if (config.library == null) config.library = new ConfigData.LibraryConfig();
            if (config.library.recent == null) config.library.recent = new ArrayList<>();
            if (config.userInterface == null) config.userInterface = new ConfigData.InterfaceConfig();
            if (config.updates == null) config.updates = new ConfigData.UpdateConfig();
            if (config.orders == null) config.orders = new ConfigData.OrdersConfig();
            if (config.orders.known == null) config.orders.known = new HashMap<>();
            if (config.hud == null) config.hud = new ConfigData.HudConfig();
            if (config.online == null) config.online = new ConfigData.OnlineConfig();
            if (config.online.allowed == null) config.online.allowed = new ArrayList<>();
            if (config.playerMode == null) config.playerMode = new ConfigData.PlayerModeConfig();
            if (config.playerMode.rules == null) config.playerMode.rules = new ArrayList<>();
            if (config.together == null) config.together = new ConfigData.TogetherConfig();
            if (config.beta == null || config.beta.key == null || config.beta.account == null) config.beta = new ConfigData.BetaConfig();

            apply();
        } catch (Exception e) {
            e.printStackTrace();
            config = new ConfigData(); // last-resort fallback
            apply();
        }
    }

    public static void save() {
        if (config == null) return;


        config.sprayCanHandler.enabled = SprayCanHandler.isEnabled();
        config.sprayCanHandler.sprayMode = SprayCanHandler.getSprayMode().name();
        config.sprayCanHandler.spraySize = SprayCanHandler.getSpraySize().name();
        config.sprayCanHandler.paintColor = SprayCanHandler.getPaintColor();
        if (config.mapartMarket != null) config.mapartMarket.apiBase = MarketAuth.getApiBase();

        config.easyPlaceMarket.enabled = EasyPlaceMarket.isEnabled();
        config.easyPlaceMarket.sneakClick = EasyPlaceMarket.isSneakClick();

        List<String> recent = SchematicLoader.recentKeys();
        if (recent != null) config.library.recent = new ArrayList<>(recent);
        config.library.sort = UiSettings.getLibrarySort();

        config.userInterface.scalePercent = UiSettings.getScalePercent();
        config.userInterface.animations = UiSettings.isAnimations();
        config.userInterface.accent = UiSettings.getAccent().name();
        config.userInterface.startPage = UiSettings.getStartPage();

        config.updates.check = ModUpdate.isChecking();
        config.updates.install = ModUpdate.isAutomatic();

        config.online.accepted = Online.isAccepted();
        config.online.allowed = new ArrayList<>(Online.chosenNames());

        // Many changes can follow each other quickly, and the game must not wait for the disk.
        if (UNWRITTEN.getAndSet(GSON.toJson(config)) != null) return;
        try {
            OPMaticaClient.getExecutor().schedule(ConfigManager::flush, WRITE_DELAY_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException shuttingDown) {
            flush();
        }
    }

    /** Writes the last changes now if they are not on the disk yet. */
    public static synchronized void flush() {
        String content = UNWRITTEN.getAndSet(null);
        if (content == null) return;
        // Write to a temporary file first so a crash cannot leave an empty config behind.
        Path temporary = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".tmp");
        try {
            Files.writeString(temporary, content);
            Files.move(temporary, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void apply() {
        if (config == null) return;

        Online.restore(config.online.accepted, config.online.allowed);
        if (!config.online.updatesAdded) {
            Online.choose(Online.Service.UPDATES, true);
            config.online.updatesAdded = true;
        }
        SprayCanHandler.setEnabled(config.sprayCanHandler.enabled);

        if (config.mapartMarket == null) config.mapartMarket = new ConfigData.MapartMarketConfig();
        try {
            MarketAuth.setApiBase(config.mapartMarket.apiBase);
        } catch (Exception ignored) {
            config.mapartMarket.apiBase = "https://opmatica-mapart-market.icecheat.workers.dev";
            MarketAuth.setApiBase(config.mapartMarket.apiBase);
        }

        try {
            config.together.apiBase = MarketAuth.checkedAddress(config.together.apiBase);
        } catch (Exception ignored) {
            config.together.apiBase = ConfigData.TogetherConfig.SERVER;
        }
        if (config.together.rooms == null) config.together.rooms = new ArrayList<>();
        config.together.rooms.removeIf(room -> room == null || room.code == null || !Room.isCode(room.code) || room.title == null);

        try {
            SprayCanHandler.setSprayMode(SprayCanHandler.SprayMode.valueOf(config.sprayCanHandler.sprayMode));
        } catch (Exception ignored) {}

        try {
            SprayCanHandler.setSpraySize(SprayCanHandler.SpraySize.valueOf(config.sprayCanHandler.spraySize));
        } catch (Exception ignored) {}

        SprayCanHandler.setPaintColorInternal(config.sprayCanHandler.paintColor);
        EasyPlaceMarket.setEnabled(config.easyPlaceMarket.enabled);
        Boolean sneakClick = config.easyPlaceMarket.sneakClick;
        EasyPlaceMarket.setSneakClick(sneakClick == null ? config.easyPlaceMarket.enabled : sneakClick);

        UiSettings.setLibrarySort(config.library.sort);
        UiSettings.setScalePercent(config.userInterface.scalePercent);
        UiSettings.setAnimations(config.userInterface.animations);
        UiSettings.setStartPage(config.userInterface.startPage);
        ModUpdate.setChecking(config.updates.check);
        ModUpdate.setAutomatic(config.updates.install);
        try {
            UiSettings.setAccent(Theme.Accent.valueOf(config.userInterface.accent));
        } catch (Exception ignored) {}
    }

    public static ConfigData getConfig() {
        return config;
    }
}
