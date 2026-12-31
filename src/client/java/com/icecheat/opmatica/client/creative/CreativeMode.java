package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.cache.ClassLoading;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.history.History;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.living.LivingData;
import com.icecheat.opmatica.client.living.WorldRules;
import com.icecheat.opmatica.client.player.Creative;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.ui.Workspace;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.mixin.client.GameOptionsAccessor;
import com.icecheat.opmatica.mixin.client.MinecraftClientAccessor;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.brain.task.VillagerTaskListProvider;
import net.minecraft.entity.ai.goal.GoalSelector;
import net.minecraft.entity.ai.pathing.LandPathNodeMaker;
import net.minecraft.entity.ai.pathing.PathNodeNavigator;
import net.minecraft.entity.ai.pathing.WaterPathNodeMaker;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.passive.CamelBrain;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.map.MapState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.registry.RegistryOps;
import net.minecraft.storage.NbtReadView;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.village.TradeOfferList;
import net.minecraft.village.VillagerGossips;
import net.minecraft.world.GameMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Lets the player play inside the opened schematic with everything Minecraft has, while the connection to the server
 * stays. The game then has two worlds: Minecraft works with the one of the schematic, and only for a moment in every
 * tick with the one of the server, where the player stands still like with an open menu. Main thread only.
 */
public final class CreativeMode {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** Distance from the schematic when the player has not chosen a place. */
    private static final double START_DISTANCE = 5;

    /** Nobody waits longer than this for the world of the schematic, in ticks. */
    private static final int MAX_PREPARING = 600;
    private static final int STAGES = 5;
    private static final double PING_REACH = 192;

    private static CreativeMode active;
    /** A visit that has not begun yet, because its world is still being made. The player sees the server until then. */
    private static CreativeMode preparing;
    /** What the player had in the last visit, so that nobody has to collect the blocks again. */
    private static List<NbtElement> inventory;
    private static int selectedSlot;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Workspace workspace;
    private SchematicSession session;
    /** The living world does not work, so nobody tries it again before the player changes something. */
    private boolean failed;
    private boolean announced;
    private final Input serverInput;
    private Side server;
    private float health;
    /** How fast the real player flies, as the server or the player wanted it before other mods saw the creative mode. */
    private float flySpeed;
    private Runnable entered;
    private int prepared;
    /** How much of {@link #prepareEntry} is done. */
    private int stage;
    /** True while Minecraft works with the world of the server. */
    private boolean outside;
    /** Another schematic that the player is about to paste into this one, or null. */
    private Pasting pasting;
    private final MeasuringTape tape = new MeasuringTape();
    /** The screen that belongs to the world of the server, for example an opened chest, or null. */
    private Screen serverScreen;

    /** Everything in Minecraft that belongs to one of the two worlds. */
    private record Side(ClientWorld world, ClientPlayerEntity player, ClientPlayerInteractionManager interaction, Entity camera,
                        HitResult target, Entity targetedEntity, int viewDistance) {
        static Side of(MinecraftClient client) {
            return new Side(client.world, client.player, client.interactionManager, client.getCameraEntity(), client.crosshairTarget,
                    client.targetedEntity, ((GameOptionsAccessor) client.options).opmatica$getServerViewDistance());
        }

        void enter(MinecraftClient client) {
            client.world = world;
            client.player = player;
            client.interactionManager = interaction;
            client.crosshairTarget = target;
            client.targetedEntity = targetedEntity;
            client.options.setServerViewDistance(viewDistance);
            ((MinecraftClientAccessor) client).opmatica$setCameraEntity(camera);
        }

        /** Also changes what is drawn. */
        void show(MinecraftClient client) {
            enter(client);
            client.setCameraEntity(null);
            // Going straight from one world to the other, Sodium would first build all chunks of the old one again.
            client.worldRenderer.setWorld(null);
            client.worldRenderer.setWorld(world);
            client.particleManager.setWorld(world);
            client.gameRenderer.setWorld(world);
            client.setCameraEntity(camera);
        }
    }

    private CreativeMode(Workspace workspace, Vec3d place, float yaw, SchematicSpace early) {
        this.workspace = workspace;
        server = Side.of(client);
        serverInput = client.player.input;
        health = client.player.getHealth();
        session = createSession(place, yaw, 0, needsLiving() ? loadedData() : null, early);
        // The player may have changed the rules in the meantime.
        if (early != null && session.world != early.world) early.close();
    }

    /** Building together, only the world of the host lives. The others see what happens there. */
    static boolean needsLiving() { return WorldRules.needWorld() && (Room.current() == null || Room.current().isHost()); }

    /** Minecraft's data for a living world, or null as long as it is not loaded. */
    private LivingData loadedData() {
        CompletableFuture<LivingData> loading = loadData();
        if (!loading.isDone()) return null;
        try {
            return loading.join();
        } catch (CompletionException e) {
            LivingData.forget();
            fail(e);
            return null;
        }
    }

    private SchematicSession createSession(Vec3d place, float yaw, float pitch, LivingData data, SchematicSpace early) {
        ClientPlayNetworkHandler network = server.player().networkHandler;
        if (data != null) {
            try {
                return new SchematicSession(workspace.editor(), network, place, yaw, pitch, data, null);
            } catch (IOException | RuntimeException | LinkageError e) {
                fail(e);
            }
        }
        try {
            return new SchematicSession(workspace.editor(), network, place, yaw, pitch, null, early);
        } catch (IOException e) {
            // Only a living world needs files.
            throw new UncheckedIOException(e);
        }
    }

    private void fail(Throwable problem) {
        LOGGER.error("The world of the schematic cannot live, so its blocks stay as they are", problem);
        failed = true;
        tell("creative.living.failed");
    }

    public static boolean isActive() { return active != null; }
    static CreativeMode active() { return active; }
    SchematicSession session() { return session; }

    /** Whether Minecraft works with the world of the server at the moment, although the player sees the schematic. */
    public static boolean isOutside() { return active != null && active.outside || preparing != null && preparing.outside; }

    /** Whether the player does not see this world at the moment, so that nothing has to be drawn again when it changes. */
    public static boolean isHidden(ClientWorld world) {
        return active != null && world == active.server.world() || preparing != null && world == preparing.session.world || SchematicSpace.isEarly(world);
    }

    private static final Set<String> SERVER_SETTINGS = Set.of("enableRendering", "easyPlaceMode", "placementRestriction", "pickBlockEnabled");

    /** Whether a setting of Litematica does not count at the moment, because its placements belong to the world of the server. */
    public static boolean turnsOff(ConfigBoolean setting) {
        // By name, because the types of these fields differ between versions of Litematica, which would crash the game.
        return active != null && !active.outside && SERVER_SETTINGS.contains(setting.getName())
                && (Configs.Visuals.OPTIONS.contains(setting) || Configs.Generic.OPTIONS.contains(setting));
    }

    Workspace workspace() { return workspace; }

    /** Loads what the first visit needs. Not for the main thread. */
    public static void loadClasses() {
        ClassLoading.load(SchematicSession.class, SchematicNetwork.class, SchematicConnection.class, SchematicPlayer.class, ChunkFeed.class, FluidFlow.class, ChunkLight.class,
                SchematicSpace.class, SchematicSpace.Piece.class, SchematicSpace.Snapshot.class, ChunkFeed.Content.class, SavedEntities.class, GameModes.class, MeasuringTape.class, Elevator.class, Creative.class, History.class,
                // Mobs of the schematic, of which there are none on most servers.
                VillagerTaskListProvider.class, CamelBrain.class, GoalSelector.class, LandPathNodeMaker.class, WaterPathNodeMaker.class, PathNodeNavigator.class,
                VillagerGossips.class, TradeOfferList.class, NbtReadView.class, MapState.class, DisplayEntity.class);
    }

    /** Begins to load what a living world needs, so that it is there when the player enters the schematic. */
    public static void prepare() {
        if (WorldRules.needWorld()) loadData();
    }

    private static CompletableFuture<LivingData> loadData() {
        return LivingData.load(Util.getMainWorkerExecutor(), SchematicSession.livingFolder(), OPMaticaClient.getExecutor());
    }

    /**
     * Enters the opened schematic as soon as its world is ready.
     *
     * @param place   where the player begins, or null for a place in front of the schematic
     * @param entered happens when the player is inside
     */
    public static void start(Workspace workspace, BlockPos place, Runnable entered) { start(workspace, place, null, entered); }

    /** @param early a world in which a part of the schematic is already there, or null */
    public static void start(Workspace workspace, BlockPos place, SchematicSpace early, Runnable entered) {
        CreativeMode mode = create(workspace, place, early);
        if (mode == null) {
            if (early != null) early.close();
            return;
        }
        mode.entered = entered;
        mode.client.setScreen(null);
        preparing = mode;
        mode.session.come();
    }

    private static void startNow(Workspace workspace, BlockPos place) {
        CreativeMode mode = create(workspace, place, null);
        if (mode != null) mode.enter();
    }

    private static CreativeMode create(Workspace workspace, BlockPos place, SchematicSpace early) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (active != null || preparing != null || client.player == null || client.player.isDead() || !workspace.isReady()) return null;
        BlockGrid grid = workspace.grid();
        return place != null
                ? new CreativeMode(workspace, Vec3d.ofBottomCenter(place), client.player.getYaw(), early)
                : new CreativeMode(workspace, new Vec3d(grid.width / 2.0 + aside(), Math.min(grid.height, lowestLayer(grid) + 2), grid.length + START_DISTANCE), 180, early);
    }

    /** One tick of a world that the player does not see yet. */
    private void tickPreparing() {
        // The living world may only be there after the first ticks.
        boolean waiting = needsLiving() && !failed && !session.isLiving() && loadedData() == null;
        if (client.world != server.world() || client.player != server.player() || client.player.isDead()
                || !workspace.isReady() || workspace.editor() != session.editor()) {
            preparing = null;
            session.close();
            return;
        }
        if (!waiting && !failed && session.isLiving() != needsLiving()) {
            renew(needsLiving() ? loadedData() : null);
        }
        Side outside = Side.of(client);
        inside().enter(client);
        this.outside = true;
        boolean broken = false, ready = false;
        try {
            if (!waiting) session.tick();
            ready = !waiting && session.prepareTools() && session.hasEntities();
            session.world.runQueuedChunkUpdates();
            session.world.getChunkManager().getLightingProvider().doLightUpdates();
        } catch (RuntimeException | StackOverflowError e) {
            fail(e);
            broken = true;
        } finally {
            this.outside = false;
            outside.enter(client);
        }
        // Without a living world it still works.
        if (broken) renew(null);
        int percent = session.percentLoaded();
        if (percent == 100 && ready || ++prepared > MAX_PREPARING) {
            // Whoever is writing something can finish it.
            if (client.currentScreen != null) return;
            if (stage < STAGES) {
                prepareEntry();
                return;
            }
            preparing = null;
            server = Side.of(client);
            health = client.player.getHealth();
            enter();
            // It may hold on to a lot, for example everything that a copied plot was made of.
            Runnable then = entered;
            entered = null;
            if (then != null) then.run();
            return;
        }
        client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.creative.preparing", percent), false);
    }

    private void renew(LivingData data) {
        SchematicSession old = session;
        old.close();
        session = createSession(old.player.getEntityPos().subtract(Vec3d.of(old.origin())), old.player.getYaw(), 0, data, null);
        stage = 0;
    }

    private Side inside() {
        return new Side(session.world, session.player, session.interaction, session.player, null, null, client.options.getViewDistance().getValue());
    }

    /** Nobody shall begin inside of somebody else. */
    private static double aside() { return Room.isJoining() ? 1.5 * (Room.current().you() - 1) : 0; }

    /** Enters the opened schematic and lets others come in as well. */
    public static void startTogether(Workspace workspace, BlockPos place) {
        startNow(workspace, place);
        openRoom();
    }

    /** Lets others come into the schematic in which the player is. */
    public static void openRoom() {
        if (active != null) Room.open(active.workspace.editor(), active.workspace.info().title(), active.workspace.info().path().toString());
    }

    /** Enters the schematic of somebody else as soon as it has arrived. */
    public static void join(Workspace workspace, String code) {
        Room.join(code, (document, title) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (active != null || client.player == null || client.player.isDead()) return null;
            // The owner goes on with the own file.
            workspace.openShared(document, title, Room.current().file());
            startNow(workspace, null);
            return active == null ? null : workspace.editor();
        });
    }

    /** The lowest layer with a block, because a schematic can have much empty space below its floor. */
    private static int lowestLayer(BlockGrid grid) {
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++) if (grid.index(x, y, z) != 0) return y;
            }
        }
        return 0;
    }

    /** Does a part of what has to happen before the player comes in. All of it at once would hold up the game. */
    private void prepareEntry() {
        switch (stage++) {
            case 0 -> SchematicNetwork.fillSearch(session.network());
            case 1 -> SchematicNetwork.fillSearch(server.player().networkHandler);
            case 2 -> session.startTools();
            case 3 -> {
                fillInventory(session.player.getInventory());
                MeasuringTape.give(session.player.getInventory());
            }
            default -> session.inventoryChanged();
        }
    }

    private void enter() {
        while (stage < STAGES) prepareEntry();
        flySpeed = client.player.getAbilities().getFlySpeed();
        // The real player stands still from now on.
        client.player.input = new Input();
        client.interactionManager.cancelBlockBreaking();
        client.setScreen(null);
        active = this;
        History.start(workspace);
        showSession();
    }

    private void showSession() {
        inside().show(client);
        client.interactionManager.setGameModes(GameMode.CREATIVE, GameMode.SPECTATOR);
        session.player.getAbilities().flying = true;
    }

    /**
     * Changes between a world that lives and one in which all blocks stay as they are. The player stays where they are.
     * Does nothing as long as the living one is not loaded.
     */
    private void changeSession() {
        boolean living = !session.isLiving();
        LivingData data = living ? loadedData() : null;
        if (living && data == null) {
            if (!announced && !failed) tell("creative.living.loading");
            announced = true;
            return;
        }
        replaceSession(data);
        if (living && !failed) tell("creative.living.ready");
    }

    private void replaceSession(LivingData data) {
        SchematicSession old = session;
        ClientPlayerEntity before = old.player;
        old.close();
        rememberInventory(before.getInventory());
        // The schematic may have grown at the last moment.
        Vec3d place = before.getEntityPos().subtract(Vec3d.of(old.origin()));
        session = createSession(place, before.getYaw(), before.getPitch(), data, null);
        stage = 0;
        while (stage < STAGES) prepareEntry();
        showSession();
        if (before.isSpectator()) session.setGameMode(GameMode.SPECTATOR);
        session.setFlying(before.getAbilities().flying);
        session.player.setVelocity(before.getVelocity());
    }

    private void fillInventory(PlayerInventory target) {
        if (inventory != null) {
            RegistryOps<NbtElement> ops = session.world.getRegistryManager().getOps(NbtOps.INSTANCE);
            for (int i = 0; i < inventory.size(); i++) {
                target.setStack(i, ItemStack.OPTIONAL_CODEC.parse(ops, inventory.get(i)).result().orElse(ItemStack.EMPTY));
            }
            target.setSelectedSlot(selectedSlot);
            return;
        }
        // The first visit begins with the blocks that the schematic is made of. The last slot is for the measuring tape.
        int slot = 0;
        for (Workspace.Material material : workspace.materials()) {
            ItemStack stack = new ItemStack(material.block());
            if (slot < PlayerInventory.getHotbarSize() - 1 && Creative.isPlaceable(stack.getItem())) target.setStack(slot++, stack);
        }
    }

    /** Ends the visit. The changes stay in the opened schematic. */
    public static void leave() {
        if (active != null) active.leave(null);
    }

    private void leave(String message) {
        forget();
        server.show(client);
        SchematicNetwork.fillSearch(client.player.networkHandler);
        tell(message);
    }

    /** Ends the visit without changing what Minecraft shows. */
    private void forget() {
        active = null;
        Marks.forget();
        Contest.forget();
        // The others get what has happened until now.
        session.flush();
        History.stop();
        Room.leave();
        session.close();
        // Minecraft keeps the pictures of all maps until the player leaves the server. It makes those that are needed again.
        client.getMapTextureManager().clear();
        rememberInventory(session.player.getInventory());
        if (server.player().input.getClass() == Input.class) server.player().input = serverInput;
        // Another mod may have changed it because of the creative mode.
        server.player().getAbilities().setFlySpeed(flySpeed);
    }

    /** As plain data, because the next world can have other enchantments and so on. */
    private void rememberInventory(PlayerInventory last) {
        RegistryOps<NbtElement> ops = session.world.getRegistryManager().getOps(NbtOps.INSTANCE);
        inventory = new ArrayList<>();
        for (int i = 0; i < last.size(); i++) {
            inventory.add(ItemStack.OPTIONAL_CODEC.encodeStart(ops, last.getStack(i)).result().orElseGet(NbtCompound::new));
        }
        selectedSlot = last.getSelectedSlot();
    }

    private void tell(String message) {
        if (message != null) client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui." + message), false);
    }

    /** The player leaves the server while being in the schematic. */
    static void disconnect(DisconnectionInfo info) {
        if (active == null) return;
        ClientPlayNetworkHandler handler = active.server.player().networkHandler;
        active.leave(null);
        handler.getConnection().disconnect(info);
    }

    /** Leaves the schematic as soon as nothing is being drawn, and does something else afterwards. */
    public static void leaveThen(Runnable then) {
        MinecraftClient.getInstance().send(() -> {
            leave();
            then.run();
        });
    }

    // ---- Pasting another schematic ---------------------------------------------------------------------------

    /** Lets the player choose a place for another schematic. Nothing happens to those who may only look around. */
    public static void paste(String name, SchematicDocument document) {
        if (active != null && Room.mayBuild()) active.pasting = new Pasting(name, document);
    }

    /** What the player sees in the main hand, inside a schematic the item from there. Empty without a player. */
    public static ItemStack heldItem() {
        ClientPlayerEntity player = active == null ? MinecraftClient.getInstance().player : active.session.player();
        return player == null ? ItemStack.EMPTY : player.getMainHandStack();
    }

    /** The schematic that is about to be pasted, or null. */
    public static Pasting pasting() { return active == null ? null : active.pasting; }

    /** Takes the clicks for pasting and measuring. Call it at the start of every client tick. */
    public static void takeKeys() {
        CreativeMode mode = active;
        if (mode == null || mode.client.currentScreen != null || mode.client.getOverlay() != null) return;
        boolean ping = false;
        while (OPMaticaClient.PING_KEY.wasPressed()) ping = true;
        if (ping && Room.current() != null) {
            BlockPos seen = MeasuringTape.target(mode.session, PING_REACH);
            if (seen != null) Room.current().ping(seen);
        }
        if (mode.pasting == null) {
            mode.tape.handleKeys(mode.session);
            return;
        }
        if (!Room.mayBuild() || !mode.pasting.handleKeys(mode.session)) mode.pasting = null;
    }

    /** Uses the wheel of the mouse for pasting. Returns false when it still has its normal meaning. */
    public static boolean scroll(double amount) {
        if (active == null || active.pasting == null || active.client.currentScreen != null || active.client.getOverlay() != null) return false;
        active.pasting.scroll(active.session, amount);
        return true;
    }

    // ---- Going back ------------------------------------------------------------------------------------------

    /**
     * Makes the schematic, in which the player is, like an earlier state of it. That can be undone like any other step.
     *
     * @param editor the schematic to which the state belongs
     * @return false when it does not work any more, for example because the player has left it
     */
    public static boolean restore(SchematicEditor editor, SchematicDocument state) {
        return active != null && active.session.editor() == editor && Room.mayBuild() && !editor.isLimited() && active.session.restore(state);
    }

    // ---- Every tick ------------------------------------------------------------------------------------------

    /** The menu shows by itself why a room could not be entered. Whoever has closed it reads it in the chat. */
    private static void tellFailure() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.currentScreen != null || client.player == null) return;
        Room.Failure failure = Room.takeFailure();
        if (failure != null) client.player.sendMessage(failure.reason(), false);
    }

    /** Call it at the end of every client tick. */
    public static void tick() {
        Room.watch();
        tellFailure();
        if (preparing != null) preparing.tickPreparing();
        CreativeMode mode = active;
        if (mode == null) return;
        if (mode.client.isPaused()) {
            // The others go on.
            mode.tickRoom();
            History.tick();
            return;
        }
        if (!mode.workspace.isReady() || mode.workspace.editor() != mode.session.editor()) {
            mode.leave(null);
            return;
        }
        mode.tickSession();
        mode.tickRoom();
        History.tick();
        if (mode.pasting != null && !mode.pasting.tick(mode.session)) mode.pasting = null;
        mode.tape.tick(mode.session);
        inServerWorld(mode::tickServerWorld);
    }

    /** Call it in every frame. With only one step per tick a living world would take many seconds. */
    public static void frame() {
        if (preparing == null) return;
        try {
            preparing.session.hurry();
        } catch (RuntimeException e) {
            // Whoever waits comes in anyway after a while.
            LOGGER.warn("The world of the schematic cannot be made faster", e);
        }
    }

    private void tickRoom() {
        // What the others do waits until a command is done.
        if (Room.current() != null && !session.isWorking()) Room.current().tick(session);
        Contest.tick(session);
    }

    private void tickSession() {
        // An open inventory belongs to the player of the old session.
        boolean free = client.currentScreen == null || client.currentScreen instanceof GameMenuScreen;
        if (free && !failed && session.isLiving() != needsLiving()) changeSession();
        if (!session.isLiving()) {
            session.tick();
            return;
        }
        try {
            session.tick();
        } catch (RuntimeException | StackOverflowError e) {
            // Minecraft would crash here. The schematic is still there, so the visit goes on without a living world.
            fail(e);
            if (active == this) replaceSession(null);
        }
    }

    /** The part of Minecraft's own tick that keeps the connection and the world of the server going. */
    private void tickServerWorld() {
        ClientWorld world = client.world;
        world.getTickManager().step();
        client.interactionManager.tick();
        // The connection may have ended.
        if (client.world != world || client.player == null) return;
        world.tickEntities();
        world.tickBlockEntities();
        world.tick(() -> true);
        world.runQueuedChunkUpdates();
        world.getChunkManager().getLightingProvider().doLightUpdates();
        client.player.networkHandler.sendPacket(ClientTickEndC2SPacket.INSTANCE);
    }

    /** Runs something that belongs to the world of the server. Without a visit in a schematic that is the only world. */
    public static void inServerWorld(Runnable action) {
        if (active == null || active.outside) action.run();
        else active.goOutside(action);
    }

    /** Runs what handles the packets of the server. Only they may change how fast the real player flies during a visit. */
    public static void applyPackets(Runnable action) {
        CreativeMode mode = active;
        if (mode == null) {
            action.run();
            return;
        }
        inServerWorld(() -> {
            mode.server.player().getAbilities().setFlySpeed(mode.flySpeed);
            action.run();
            mode.flySpeed = mode.server.player().getAbilities().getFlySpeed();
        });
    }

    /** The same, later in this frame or in the next one. While something is drawn, no other screen can open. */
    public static void sendToServerWorld(Runnable action) { MinecraftClient.getInstance().send(() -> inServerWorld(action)); }

    /**
     * Runs something that the open screen does or that happens to it. A menu of the server has to work with the player
     * and the connection of the server, all others with those of the schematic.
     */
    public static void forScreen(Runnable action) {
        if (active != null && active.isServerScreen()) inServerWorld(action);
        else action.run();
    }

    private boolean isServerScreen() {
        Screen screen = client.currentScreen;
        if (screen == null) return false;
        if (screen == serverScreen) return true;
        // Another mod can show a menu of the server with a screen of its own.
        return hasServerMenu() && !(screen instanceof ChatScreen || screen instanceof GameMenuScreen
                || screen instanceof InventoryScreen || screen instanceof CreativeInventoryScreen);
    }

    private boolean hasServerMenu() { return server.player().currentScreenHandler != server.player().playerScreenHandler; }

    /** Closes the menu of the server when something wants to close it from inside the schematic. Returns false without one. */
    static boolean closeServerMenu() {
        if (active == null || active.outside || !active.isServerScreen() || !active.hasServerMenu()) return false;
        inServerWorld(() -> active.client.player.closeHandledScreen());
        return true;
    }

    private void goOutside(Runnable action) {
        Side inside = Side.of(client);
        Screen screen = client.currentScreen;
        server.enter(client);
        outside = true;
        try {
            action.run();
        } finally {
            outside = false;
            if (active == this) comeBack(inside, screen);
        }
    }

    private void comeBack(Side inside, Screen screen) {
        if (client.world == null || client.player == null) {
            // Minecraft has left the server and already shows another screen.
            forget();
            return;
        }
        boolean replaced = client.world != server.world() || client.player != server.player();
        float now = client.player.getHealth();
        boolean hurt = now < health;
        health = now;
        if (replaced) {
            forget();
            Side.of(client).show(client);
            tell("creative.ended");
        } else if (hurt) {
            // The player is needed in the world.
            server = Side.of(client);
            leave("player.event.hurt");
        } else {
            server = Side.of(client);
            inside.enter(client);
            if (client.currentScreen != screen) {
                serverScreen = client.currentScreen;
                // The new screen may have replaced the inventory of the schematic without closing it.
                client.player.currentScreenHandler = client.player.playerScreenHandler;
            }
        }
    }

    // ---- Menu ------------------------------------------------------------------------------------------------

    void undo(boolean redo) {
        if (Room.mayBuild()) session.undo(redo);
    }
    boolean isSpectator() { return session.player.isSpectator(); }
    void setSpectator(boolean spectator) { session.setGameMode(spectator ? GameMode.SPECTATOR : GameModes.normal()); }

    /** Goes to where another player is. {@code place} is as {@link Room.Player} has it. */
    public static void visit(Vec3d place) {
        if (active != null) active.session.visit(place);
    }

    /** Where the player is in the schematic, or null outside of it. */
    public static BlockPos place() {
        return active == null ? null : BlockPos.ofFloored(active.session.player.getEntityPos()).subtract(active.session.origin());
    }

    /** Lets the schematic know everything that has happened so far. */
    public static void flush() {
        if (active != null) active.session.flush();
    }

    /** The player has changed the {@link WorldRules}. */
    public static void rulesChanged(boolean waterStarts) {
        if (active == null) return;
        active.failed = active.announced = false;
        if (active.session.isLiving() == needsLiving()) active.session.applyRules(waterStarts);
    }
}
