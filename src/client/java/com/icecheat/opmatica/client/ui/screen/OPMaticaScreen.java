package com.icecheat.opmatica.client.ui.screen;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.cache.ClassLoading;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.creative.CreativeMode;
import com.icecheat.opmatica.client.history.Drafts;
import com.icecheat.opmatica.client.image.ImageLoader;
import com.icecheat.opmatica.client.image.PixelImage;
import com.icecheat.opmatica.client.library.FilePicker;
import com.icecheat.opmatica.client.library.LitematicaPlacements;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicFormat;
import com.icecheat.opmatica.client.library.SchematicInfo;
import com.icecheat.opmatica.client.library.SchematicLibrary;
import com.icecheat.opmatica.client.library.SchematicLoader;
import com.icecheat.opmatica.client.mapart.MapartPalette;
import com.icecheat.opmatica.client.mapart.MapartProject;
import com.icecheat.opmatica.client.market.BuildOrder;
import com.icecheat.opmatica.client.market.MapartMarketApi;
import com.icecheat.opmatica.client.market.MapartMarketCache;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.market.MarketGame;
import com.icecheat.opmatica.client.market.MarketStore;
import com.icecheat.opmatica.client.market.OrderStore;
import com.icecheat.opmatica.client.palette.BlockCatalog;
import com.icecheat.opmatica.client.palette.Matcher;
import com.icecheat.opmatica.client.palette.PaletteStudio;
import com.icecheat.opmatica.client.player.GamePlayer;
import com.icecheat.opmatica.client.player.PlayerMode;
import com.icecheat.opmatica.client.plot.Citybuild;
import com.icecheat.opmatica.client.plot.CitybuildFinder;
import com.icecheat.opmatica.client.plot.PlotCapture;
import com.icecheat.opmatica.client.plot.PlotPlan;
import com.icecheat.opmatica.client.plot.PlotScans;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.HubHost;
import com.icecheat.opmatica.client.ui.HubView;
import com.icecheat.opmatica.client.ui.Placements;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.ui.core.Ui;
import com.icecheat.opmatica.client.ui.page.EditorPage;
import com.icecheat.opmatica.client.ui.page.HeaderBar;
import com.icecheat.opmatica.client.ui.page.HomePage;
import com.icecheat.opmatica.client.ui.page.LibraryPage;
import com.icecheat.opmatica.client.ui.page.MapartPage;
import com.icecheat.opmatica.client.ui.page.MarketPage;
import com.icecheat.opmatica.client.ui.page.OrdersPage;
import com.icecheat.opmatica.client.ui.page.PalettePage;
import com.icecheat.opmatica.client.ui.page.PlacementsPage;
import com.icecheat.opmatica.client.ui.page.PlayerPage;
import com.icecheat.opmatica.client.ui.page.PlotsPage;
import com.icecheat.opmatica.client.ui.page.SchematicTile;
import com.icecheat.opmatica.client.ui.page.SettingsPage;
import com.icecheat.opmatica.client.ui.page.TogetherPage;
import com.icecheat.opmatica.client.ui.page.ToolsPage;
import com.icecheat.opmatica.client.ui.page.ViewerPage;
import com.icecheat.opmatica.client.update.WorldEditDownload;
import com.icecheat.opmatica.client.view3d.Scene;
import com.icecheat.opmatica.client.view3d.SceneView;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Connects the OPMatica interface with Minecraft: input and navigation to other screens. */
public final class OPMaticaScreen extends UiScreen implements HubHost {
    private final HubView view;
    private final Placements placements = new LitematicaPlacements();
    private final MapPictures mapPictures = new MapPictures();
    /** Holds items of the current world, so every visit starts with a new one. The offers are cached on disk. */
    private final MarketStore market = new MarketStore(new MarketGame());
    /** Kept between two visits, so that closing the interface loses no work. */
    private static Workspace workspace;
    private static PlayerMode playerMode;
    private static MapartProject mapart;
    private static final PlotPlan plots = new PlotPlan();
    private static final PaletteStudio palette = new PaletteStudio();
    private static PlotScans plotScans;
    private static OrderStore orders;
    private static final PlayerHeads heads = new PlayerHeads();

    public OPMaticaScreen() {
        super(Text.literal("OPMatica"));
        library().refresh();
        MapartMarketCache.preload();
        if (workspace == null) workspace = new Workspace(SchematicLoader::library);
        Drafts.watch(workspace);
        ModelLooks looks = ModelLooks.current();
        workspace.setLookSource(looks::get);
        palette.catalog().setSource(looks, looks::get);
        if (playerMode == null) playerMode = new PlayerMode(new GamePlayer());
        if (plotScans == null) {
            plotScans = new PlotScans(FabricLoader.getInstance().getGameDir().resolve("opmatica").resolve("plot-scans"),
                    OPMaticaClient.getExecutor(), MinecraftClient.getInstance());
        }
        if (orders == null) orders = new OrderStore(new MarketGame(), OPMaticaClient.getNetworkExecutor());
        // The pages may ask for everything above as soon as they are created.
        view = new HubView(this);
    }

    /** Loads what opening the interface for the first time needs. Not for the main thread. */
    public static void loadClasses() {
        ClassLoading.load(OPMaticaScreen.class, UiScreen.class, GuiCanvas.class, PatchTextures.class, PatchElement.class, ImageTextures.class, MapPictures.class,
                PlayerHeads.class, ModelLooks.class, HubView.class, HeaderBar.class, HomePage.class, LibraryPage.class, PlacementsPage.class, ViewerPage.class,
                EditorPage.class, PlayerPage.class, TogetherPage.class, PlotsPage.class, MapartPage.class, PalettePage.class, ToolsPage.class, MarketPage.class,
                OrdersPage.class, SettingsPage.class, Workspace.class, LitematicaPlacements.class, SchematicLibrary.class, SchematicLoader.class,
                MarketStore.class, MapartMarketCache.class, OrderStore.class, GamePlayer.class, WorldEditDownload.class,
                SchematicTile.class, SceneView.class, Scene.class, BlockCatalog.class, Matcher.class, PaletteStudio.class,
                MapartProject.class, MarketGame.class, MapartMarketApi.class, BuildOrder.class);
        try {
            MapartPalette.load();
        } catch (IOException ignored) {
            // Mapart Studio reports it.
        }
    }

    /** Opens the interface. Inside a schematic it still belongs to the world of the server, and begins with what can be pasted. */
    public static void open() {
        boolean inside = CreativeMode.isActive();
        CreativeMode.inServerWorld(() -> MinecraftClient.getInstance().setScreen(OnlineScreen.before(() -> {
            OPMaticaScreen screen = new OPMaticaScreen();
            if (inside) screen.view.openLibrary();
            return screen;
        })));
    }

    static PlayerHeads playerHeads() { return heads; }

    /** The interface as the player left it to play inside the schematic. */
    public static OPMaticaScreen onPlayerPage() {
        OPMaticaScreen screen = new OPMaticaScreen();
        screen.view.openPlayerPage();
        return screen;
    }

    private static MapartProject createMapart() {
        ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "OPMatica mapart");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        try {
            return new MapartProject(MapartPalette.load(), worker, MinecraftClient.getInstance()::execute);
        } catch (IOException e) {
            // The file is part of the mod, so it can only be missing in a broken build.
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected void draw(Ui ui) { view.render(ui); }

    // ---- Input -----------------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (view.captureKey(InputUtil.Type.MOUSE.createFromCode(click.button()))) return true;
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (view.isCapturingKey()) {
            if (input.isEscape()) view.cancelKeyCapture();
            else if (input.key() == GLFW.GLFW_KEY_BACKSPACE || input.key() == GLFW.GLFW_KEY_DELETE) {
                view.captureKey(InputUtil.UNKNOWN_KEY);
            } else view.captureKey(InputUtil.fromKeyCode(input));
            return true;
        }
        if (input.isEscape() && view.closeDialog()) return true;
        if (edit(input)) return true;
        if (input.hasCtrlOrCmd()) {
            // Key codes name positions on an American keyboard, but Z and Y are meant as printed on the keys.
            String letter = GLFW.glfwGetKeyName(input.key(), input.scancode());
            boolean redo = "y".equalsIgnoreCase(letter) || "z".equalsIgnoreCase(letter) && input.hasShift();
            if ((redo || "z".equalsIgnoreCase(letter)) && view.undo(redo)) return true;
        }
        if (navigate(input)) return true;
        if (OPMaticaClient.OPEN_KEY.matchesKey(input)) {
            close();
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public void onFilesDropped(List<Path> files) {
        view.filesDropped(files);
    }

    // ---- HubHost: called while a frame is drawn, so screen changes wait until it is finished ----------------

    @Override
    public void closeInterface() {
        client.send(this::close);
    }

    @Override
    public void signIn() {
        MarketAuth.login(client);
    }

    @Override
    public String playerName() {
        return client.getSession().getUsername();
    }

    @Override public void copyText(String text) { client.keyboard.setClipboard(text); }
    @Override public PixelImage playerHead() { return heads.own(); }
    @Override public PixelImage playerHead(String playerId) { return heads.get(playerId); }

    @Override
    public void saveConfig() {
        ConfigManager.save();
    }

    @Override
    public SchematicLibrary library() {
        return SchematicLoader.library();
    }

    @Override
    public void pickSchematics(Consumer<List<Path>> chosen) {
        List<String> patterns = new ArrayList<>(Arrays.stream(SchematicFormat.values()).map(format -> "*" + format.extension).toList());
        patterns.add("*.zip");
        FilePicker.pick(Ui.t("library.pick_title"), patterns, Ui.t("library.pick_files"), true, chosen);
    }

    @Override
    public void pickPicture(Consumer<List<Path>> chosen) {
        List<String> patterns = ImageLoader.EXTENSIONS.stream().map(extension -> "*" + extension).toList();
        FilePicker.pick(Ui.t("mapart.pick_title"), patterns, Ui.t("mapart.pick_files"), false, chosen);
    }

    @Override
    public MapartProject mapart() {
        if (mapart == null) mapart = createMapart();
        return mapart;
    }


    @Override public PlotPlan plots() { return plots; }
    @Override public PaletteStudio palette() { return palette; }
    @Override public Block heldBlock() { return CreativeMode.heldItem().getItem() instanceof BlockItem item ? item.getBlock() : null; }
    @Override public Citybuild citybuild() { return CitybuildFinder.find(client); }
    @Override public PlotScans plotScans() { return plotScans; }
    @Override public void scanPlots(Citybuild citybuild, Consumer<PlotScans.Outcome> done) { plotScans.scan(client, citybuild, done); }
    @Override public boolean isCapturingPlot() { return PlotCapture.isRunning(); }
    @Override public void cancelPlotCapture() { PlotCapture.cancel(); }

    @Override
    public void capturePlot(Citybuild citybuild) {
        client.send(() -> {
            close();
            PlotCapture.start(workspace, citybuild);
        });
    }

    @Override public Integer groundHeight() { return client.player == null ? null : client.player.getBlockPos().getY() - 1; }
    @Override public MarketStore market() { return market; }
    @Override public OrderStore orders() { return orders; }
    @Override public PixelImage mapPicture(ItemStack map) { return mapPictures.get(map); }

    @Override
    public void placeSchematic(SchematicInfo info, Consumer<BlockPos> done) {
        CreativeMode.sendToServerWorld(() -> SchematicLoader.placeAtPlayer(info, done));
    }

    @Override
    public boolean isPlaced(SchematicInfo info) {
        return SchematicLoader.isPlaced(info);
    }

    @Override
    public Placement placement(SchematicInfo info) {
        SchematicPlacement placement = SchematicLoader.placementOf(info);
        return placement == null ? null : new Placement(placement.getOrigin(), placement.getRotation(), placement.getMirror(),
                placement.isLocked());
    }

    @Override public Placements placements() { return placements; }

    @Override
    public void openTimeLapse(SchematicInfo info) { client.send(() -> client.setScreen(new TimeLapseScreen(this, info, workspace))); }

    @Override
    public void openFolder(Path folder) {
        Util.getOperatingSystem().open(folder);
    }

    @Override
    public void reloadPlacements(SchematicInfo info) {
        // The interface belongs to the world of the server, also while the player is inside a schematic.
        if (client.world != null) SchematicLoader.showSaved(info, workspace.isReady() ? workspace.editor().document().description() : "");
    }

    @Override
    public Workspace workspace() {
        return workspace;
    }

    @Override
    public PlayerMode playerMode() {
        return playerMode;
    }

    @Override
    public void startCreative(BlockPos place) {
        client.send(() -> {
            Room.cancelJoining();
            CreativeMode.start(workspace, place, null);
        });
    }

    @Override
    public void startTogether(BlockPos place) {
        client.send(() -> {
            Room.cancelJoining();
            CreativeMode.startTogether(workspace, place);
        });
    }

    @Override
    public Inside inside() { return !CreativeMode.isActive() ? Inside.NO : Room.mayBuild() ? Inside.BUILDER : Inside.GUEST; }

    @Override
    public void paste(SchematicInfo info, SchematicDocument document) {
        client.send(() -> {
            CreativeMode.paste(info.title(), document);
            close();
        });
    }

    @Override public void leaveCreative(Runnable then) { CreativeMode.leaveThen(then); }
    @Override public void joinTogether(String code) { CreativeMode.join(workspace, code); }

    @Override
    public List<KeyBinding> keyBindings() {
        return OPMaticaClient.keyBindings();
    }

    @Override
    public boolean hasConflict(KeyBinding binding) {
        if (binding.isUnbound()) return false;
        for (KeyBinding other : client.options.allKeys) {
            if (other != binding && other.equals(binding)) return true;
        }
        return false;
    }

    @Override
    public void bind(KeyBinding binding, InputUtil.Key key) {
        binding.setBoundKey(key);
        KeyBinding.updateKeysByCode();
        client.options.write();
    }
}
