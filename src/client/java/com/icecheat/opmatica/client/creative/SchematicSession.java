package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.cache.DiskCache;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.Passengers;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.living.Living;
import com.icecheat.opmatica.client.living.LivingData;
import com.icecheat.opmatica.client.living.WorldRules;
import com.icecheat.opmatica.client.player.Creative;
import com.icecheat.opmatica.client.plot.PlotMaps;
import com.icecheat.opmatica.client.plot.PlotSpot;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.together.RoomSite;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.icecheat.opmatica.client.worldedit.WorldEditSupport;
import com.icecheat.opmatica.mixin.client.PlayerInteractEntityC2SPacketAccessor;
import com.icecheat.opmatica.mixin.client.TextDisplayEntityAccessor;
import com.mojang.brigadier.suggestion.Suggestions;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectArrayMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FireworksComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.Leashable;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.decoration.LeashKnotEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import net.minecraft.network.packet.c2s.play.ChangeGameModeC2SPacket;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PickItemFromBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PickItemFromEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * A schematic as a world of its own with nothing around it: Minecraft's own world, player and packet handler, and in
 * place of a server the rules of {@link Creative}. It is never saved, only the schematic is.
 */
final class SchematicSession implements BuildTools.Site, RoomSite {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    /** Far away from everything that other mods show in the world of the server. */
    private static final int FAR = 1_000_000;
    private static final double REACH = 5;
    private static final int MAX_ENTITIES = 4096;
    private static final int FEW_ENTITIES = 32;
    private static final long ENTITY_NANOS = 4_000_000;
    /** From this number of changes on, a chunk is sent as a whole. */
    private static final int MANY_CHANGES = 1024;
    /** With so many changes altogether, even chunks with fewer ones are sent as a whole. */
    private static final int VERY_MANY_CHANGES = 8192, SOME_CHANGES = 128;
    /** Up to this number of blocks that somebody else has changed at once, a living world reacts to them. */
    private static final int MAX_REACTING = 4096;
    /** How long a rocket without a living world pushes, and how much longer for more gunpowder. */
    private static final int ROCKET_TICKS = 16, TICKS_PER_POWDER = 10;
    private static final int FIRST_CORNER = 0xFFFF5A5A, REGION = 0xFF5AC8FA;

    final ClientWorld world;
    final SchematicPlayer player;
    final ClientPlayerInteractionManager interaction;
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final SchematicSpace space;
    private final SchematicNetwork network;
    private final ClientPlayNetworkHandler server;
    private final SchematicEditor editor;
    private final Creative rules;
    private final ChunkFeed chunks;
    private final FluidFlow fluids;
    /** WorldEdit, or null when it is not installed. */
    private BuildTools tools;
    private CompletableFuture<BuildTools> startingTools;
    /** Lets everything live, or null when the player wants the blocks to stay as they are. */
    private final Living living;
    /** Rockets that push the player, with the tick in which they burn out. */
    private final Map<Entity, Long> rockets = new HashMap<>();
    private int nextId = -1_000_000;
    /** Where a placement of the schematic would have its origin. Does not change when the schematic grows. */
    private final BlockPos base;
    private final Vec3d start;
    private final Queue<Request> requests = new ArrayDeque<>();
    /** The entities of the schematic by their number in it. */
    private final Map<UUID, Entity> shown = new HashMap<>();
    /** What a command changes, as soon as another thread has found out. Null when nothing is in work. */
    private CompletableFuture<Creative.Taken> working;
    private int ticksWorking;
    /** Commands that wait until the one before is done. */
    private final Deque<String> waiting = new ArrayDeque<>();
    /** What tools on another thread want to do to the player. */
    private final Queue<Runnable> forPlayer = new ConcurrentLinkedQueue<>();
    private BuildTools.Selection selection = new BuildTools.Selection(null, null);
    /** Entities that are not all shown yet. */
    private final Deque<Arrival> arriving = new ArrayDeque<>();
    /** Whether something has been clicked in this tick, and whether a tool has handled it. */
    private boolean touched, clicked;

    /** Commands of Minecraft that make sense in a living world. */
    private static final Set<String> WORLD_COMMANDS = Set.of("summon", "kill", "time", "weather", "effect");

    /** A packet together with everything that may change until it is handled. */
    private record Request(Packet<?> packet, Creative.Builder builder, ItemStack held, BlockPos origin, boolean air) {}

    /**
     * @param place where the player begins, relative to the grid
     * @param data  for a living world, or null when the blocks shall stay as they are
     * @param early a world in which a part of the schematic is already there, or null. A living world has to begin with an empty one.
     */
    SchematicSession(SchematicEditor editor, ClientPlayNetworkHandler server, Vec3d place, float yaw, float pitch, LivingData data, SchematicSpace early) throws IOException {
        this.editor = editor;
        this.server = server;
        DynamicRegistryManager.Immutable registries = data == null ? server.getRegistryManager() : data.registries();
        space = early != null ? early : new SchematicSpace(server, registries);
        space.setReceiver(this::receive);
        network = space.network;
        world = space.world;

        BlockGrid grid = editor.grid();
        int highest = world.getTopYInclusive() + 1 - grid.height;
        int height = highest < world.getBottomY() ? world.getBottomY() : Math.min(SchematicSpace.NORMAL_HEIGHT, (highest + world.getBottomY()) / 2);
        // A plot from the server lies where it really is, so that the coordinates are the same.
        PlotSpot spot = PlotSpot.of(editor.document().description());
        base = spot != null ? spot.origin() : new BlockPos(FAR, height, FAR).subtract(editor.document().offset());

        start = Vec3d.of(origin()).add(place);
        living = data == null ? null : new Living(data, editor, this::origin, server.getProfile(), start, yaw, pitch,
                livingFolder(), OPMaticaClient.getExecutor());
        interaction = new ClientPlayerInteractionManager(client, network);
        player = new SchematicPlayer(client, world, network);
        player.setId(living == null ? client.player.getId() : living.playerId());
        player.input = new Elevator(client.options, player, this::moveTo);
        player.setPermissions(LeveledPermissionPredicate.OWNERS);
        player.getAttributeInstance(EntityAttributes.BLOCK_INTERACTION_RANGE).setBaseValue(REACH);
        player.getAttributeInstance(EntityAttributes.ENTITY_INTERACTION_RANGE).setBaseValue(REACH);
        GameMode.CREATIVE.setAbilities(player.getAbilities());
        player.getAbilities().flying = true;
        player.refreshPositionAndAngles(start, yaw, pitch);
        player.resetPosition();
        player.setHeadYaw(yaw);
        player.setBodyYaw(yaw);
        world.addEntity(player);

        rules = new Creative(editor, registries, world.getDimensionEntry(), player, () -> player.getBoundingBox().offset(Vec3d.of(origin()).negate()),
                () -> world.getBottomY() - origin().getY());
        chunks = space.chunks;
        fluids = new FluidFlow(pos -> block(pos.subtract(origin())), editor::grid, this::origin, this::showBlock, world.getBottomY());
        fluids.setEnabled(living == null && WorldRules.water() != WorldRules.Water.STILL);
        chunks.begin(editor, this::origin, this::showFluids, space.outdated());
        showEntities(editor.document().entities());
        if (spot != null) PlotMaps.show(spot.server(), client.world, world, editor.document().entities());
        network.addCommands(GameModes.COMMANDS, command -> setGameMode(GameModes.read(command)), GameModes::suggest);
        if (living != null) network.addCommands(WORLD_COMMANDS, living::run, living::suggest);
    }

    /** Begins to start WorldEdit on another thread, because it takes a moment. Returns true when that is done. */
    boolean prepareTools() {
        if (startingTools == null) startingTools = CompletableFuture.supplyAsync(() -> WorldEditSupport.start(this), OPMaticaClient.getExecutor());
        return startingTools.isDone();
    }

    /** Has to happen before the player comes in. Waits when the tools are not ready yet. */
    void startTools() {
        if (tools != null) return;
        prepareTools();
        tools = startingTools.join();
        if (tools != null) network.addCommands(tools.commands(), this::runCommand, input -> working == null ? tools.suggest(input) : Suggestions.empty().join());
    }

    @Override public BlockPos origin() { return base.add(editor.document().offset()); }

    static Path livingFolder() { return DiskCache.folder().resolve("living"); }

    @Override public ClientWorld world() { return world; }
    @Override public ClientPlayerEntity player() { return player; }
    @Override public Creative rules() { return rules; }
    @Override public void onPlayer(Runnable change) {
        if (client.isOnThread()) change.run();
        else forPlayer.add(change);
    }
    SchematicEditor editor() { return editor; }
    boolean isWorking() { return working != null; }
    /** The rules also know this, but while a command is in work they belong to another thread. */
    private BlockState block(BlockPos inside) { return ChunkFeed.orAir(editor.grid().get(inside.getX(), inside.getY(), inside.getZ())); }
    ClientPlayNetworkHandler network() { return network; }

    /** Call it once per tick while this is the world of the game. */
    void tick() {
        boolean free = finishCommands(false);
        ticksWorking = free && (living == null || !living.isBusy()) ? 0 : ticksWorking + 1;
        if (ticksWorking % 40 == 10) client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.creative.working"), false);
        // One click can send two packets. A tool gets it only once.
        touched = clicked = false;
        GameMode normal = GameModes.normal();
        // The owner of a room can change at any time who may build.
        if (!player.isSpectator() && player.getGameMode() != normal) setGameMode(normal);
        // Minecraft would stop the game until the first chunk is there. The clicks do not get lost.
        for (int left = requests.size(); free && left > 0 && (living == null || living.isReady()); left--) handle(requests.remove());
        if (tools != null && free) selection = tools.selection();
        showSelection(selection);
        // There is nothing to fall onto, so the player comes back.
        if (player.getY() < world.getBottomY() - 48) {
            player.setVelocity(Vec3d.ZERO);
            player.refreshPositionAndAngles(start, player.getYaw(), player.getPitch());
            player.getAbilities().flying = true;
        }
        showArriving(ENTITY_NANOS);
        if (living != null) {
            // It would change the schematic as well.
            if (!free) return;
            living.tick();
            living.deliver(this::show);
            if (living.takeTooBig()) showTooBig();
            return;
        }
        rockets.entrySet().removeIf(rocket -> {
            if (world.getTime() < rocket.getValue()) return false;
            world.removeEntity(rocket.getKey().getId(), Entity.RemovalReason.DISCARDED);
            return true;
        });
        fluids.tick();
        chunks.update(player.getChunkPos());
    }

    /** Call it in every frame until the player comes in. */
    void hurry() {
        if (living != null) living.hurry();
    }

    @Override public boolean isLiving() { return living != null; }

    /** Whether all entities are shown. */
    boolean hasEntities() { return arriving.isEmpty(); }

    /** How much of what the player can see of the schematic is there. */
    int percentLoaded() {
        BlockPos first = origin();
        BlockGrid grid = editor.grid();
        ChunkPos center = player.getChunkPos();
        // A living world shows less than the player has chosen, and it does not show the corners.
        int distance = Math.min(client.options.getClampedViewDistance(), Living.MAX_VIEW_DISTANCE) - 1, all = 0, there = 0;
        for (int x = Math.max(first.getX() >> 4, center.x - distance); x <= Math.min(first.getX() + grid.width - 1 >> 4, center.x + distance); x++) {
            for (int z = Math.max(first.getZ() >> 4, center.z - distance); z <= Math.min(first.getZ() + grid.length - 1 >> 4, center.z + distance); z++) {
                if (Math.hypot(x - center.x, z - center.z) > distance) continue;
                all++;
                if (world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false) != null) there++;
            }
        }
        return all == 0 ? 100 : 100 * there / all;
    }

    /** The player has changed the {@link WorldRules}. */
    void applyRules(boolean waterStarts) {
        if (living != null) living.applyRules(waterStarts);
        else fluids.setEnabled(WorldRules.water() != WorldRules.Water.STILL);
    }

    /** Lets the schematic know everything that has happened so far. */
    void flush() {
        finishCommands(true);
        if (living != null) flushLiving();
    }

    private void flushLiving() {
        living.flush(false);
        living.flushData();
    }

    /** The items of the player have been changed by something else than a click. */
    void inventoryChanged() {
        if (living != null) living.copyInventory(player.getInventory());
    }

    @SuppressWarnings("unchecked")
    private void show(Packet<?> packet) {
        // Opening a chest replaces the screen, and that can end the visit.
        if (client.world == world) ((Packet<ClientPlayPacketListener>) packet).apply(network);
    }

    private void showTooBig() { client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.creative.too_big"), false); }

    // ---- Building together -----------------------------------------------------------------------------------

    @Override public Vec3d anchor() { return Vec3d.of(base); }
    @Override public void setButtonsWork(boolean work) { rules.setButtonsWork(work); }

    @Override
    public boolean takeOver(Long2ObjectMap<BlockState> blocks, Map<BlockPos, NbtCompound> data) {
        finishCommands(true);
        BlockPos offset = editor.document().offset(), origin = origin();
        Long2ObjectMap<BlockState> changes = new Long2ObjectOpenHashMap<>(blocks.size());
        blocks.forEach((pos, state) -> changes.put(BlockPos.add(pos, -offset.getX(), -offset.getY(), -offset.getZ()), state));
        Map<BlockPos, NbtCompound> contents = new HashMap<>();
        data.forEach((pos, nbt) -> contents.put(pos.subtract(offset), nbt));
        Set<BlockPos> newData = editor.takeOver(changes, contents);
        if (newData == null) return false;
        if (living != null && changes.size() <= MAX_REACTING) living.react(changes, origin);
        else show(changes, origin);
        reload(newData, origin);
        return true;
    }

    @Override
    public void takeOver(List<NbtCompound> entities, Set<UUID> gone) {
        finishCommands(true);
        gone.forEach(this::hideEntity);
        showEntities(editor.takeOver(entities, gone));
    }

    @Override
    public void use(BlockPos pos, Direction side, Vec3d spot) {
        finishCommands(true);
        BlockPos origin = origin(), place = pos.add(base), inside = place.subtract(origin);
        if (!Creative.isForGuests(rules.block(inside))) return;
        if (living != null) {
            living.use(new BlockHitResult(Vec3d.of(place).add(spot), side, place, false));
            return;
        }
        Creative.Builder nobody = new Creative.Builder(Vec3d.ofCenter(inside), 0, 0, false);
        apply(rules.useOnBlock(nobody, ItemStack.EMPTY, new BlockHitResult(Vec3d.of(inside).add(spot), side, inside, false)), origin);
    }

    /** @param place relative to the anchor */
    void visit(Vec3d place) {
        Vec3d target = anchor().add(place);
        if (!moveTo(target)) Living.place(player, target);
        setFlying(true);
    }

    /** Returns false when nothing happens, because the living world cannot take it at the moment. */
    private boolean moveTo(Vec3d place) {
        // What the player did before would only arrive afterwards and bring them back.
        if (living != null && (isWorking() || !living.isReady())) return false;
        Living.place(player, place);
        if (living != null) living.moveTo(place);
        return true;
    }

    // ---- In place of a server --------------------------------------------------------------------------------

    private void receive(Packet<?> packet) {
        // Other mods may send something from a thread of their own.
        if (!client.isOnThread()) {
            client.execute(() -> receive(packet));
            return;
        }
        switch (packet) {
            case PlayerInteractBlockC2SPacket use -> remember(use, use.getHand());
            case PlayerInteractItemC2SPacket use -> remember(use, use.getHand());
            case PlayerActionC2SPacket action -> remember(action, Hand.MAIN_HAND);
            case PickItemFromBlockC2SPacket pick -> remember(pick, Hand.MAIN_HAND);
            case PickItemFromEntityC2SPacket pick -> remember(pick, Hand.MAIN_HAND);
            case PlayerInteractEntityC2SPacket use -> remember(use, Hand.MAIN_HAND);
            case HandSwingC2SPacket swing -> remember(swing, swing.getHand());
            case ChangeGameModeC2SPacket change -> setGameMode(change.mode());
            // Other mods keep talking to their server.
            case CustomPayloadC2SPacket payload -> server.sendPacket(payload);
            default -> {
                if (living != null) requests.add(new Request(packet, null, ItemStack.EMPTY, BlockPos.ORIGIN, false));
            }
        }
    }

    /**
     * Changes between building, or only looking around as a guest, and flying through everything. The other modes make no
     * sense here.
     *
     * @param gameMode null when the player has asked for one that does not exist
     */
    void setGameMode(GameMode gameMode) {
        if (gameMode != GameModes.normal() && gameMode != GameMode.SPECTATOR) {
            player.sendMessage(Room.mayBuild() ? Text.translatable("opmatica.ui.creative.mode.unknown") : whyNot(), false);
            return;
        }
        if (gameMode == player.getGameMode()) return;
        boolean flying = player.getAbilities().flying;
        interaction.cancelBlockBreaking();
        player.setGameMode(gameMode);
        interaction.setGameMode(gameMode);
        player.onGameModeChanged(gameMode);
        if (gameMode == GameMode.ADVENTURE) {
            // Guests can look at everything from all sides, and nothing can happen to them.
            player.getAbilities().allowFlying = player.getAbilities().invulnerable = true;
            player.getAbilities().flying = flying;
        }
        if (living != null) living.setGameMode(gameMode);
        player.sendMessage(Text.translatable("commands.gamemode.success.self", gameMode.getTranslatableName()), false);
    }

    /** Why the player may not build. */
    private static Text whyNot() { return Text.translatable("opmatica.ui." + (Contest.isRunning() ? "contest.locked" : "creative.mode.guest")); }

    void setFlying(boolean flying) {
        player.getAbilities().flying = flying;
        if (living != null) living.setFlying(flying);
    }

    private void remember(Packet<?> packet, Hand hand) {
        BlockPos origin = origin();
        Creative.Builder builder = new Creative.Builder(player.getEyePos().subtract(Vec3d.of(origin)), player.getYaw(), player.getPitch(),
                player.shouldCancelInteraction());
        requests.add(new Request(packet, builder, player.getStackInHand(hand).copy(), origin,
                client.crosshairTarget == null || client.crosshairTarget.getType() == HitResult.Type.MISS));
    }

    /** Everything goes to the living world, except for clicks that belong to a tool. */
    private void handleLiving(Request request) {
        if (!player.isSpectator()) {
            switch (request.packet()) {
                case PlayerInteractBlockC2SPacket use -> {
                    BlockHitResult hit = use.getBlockHitResult();
                    BlockPos pos = hit.getBlockPos();
                    if (use.getHand() == Hand.MAIN_HAND && click(() -> tools.useBlock(pos, hit.getSide())) || putStand(request, use)) {
                        confirm(use.getSequence(), pos, pos.offset(hit.getSide()));
                        return;
                    }
                }
                case PlayerInteractItemC2SPacket use -> {
                    if (clicked || use.getHand() == Hand.MAIN_HAND && click(() -> tools.use())) {
                        confirm(use.getSequence());
                        return;
                    }
                }
                case PlayerActionC2SPacket action when action.getAction() == PlayerActionC2SPacket.Action.START_DESTROY_BLOCK -> {
                    if (click(() -> tools.attackBlock(action.getPos(), action.getDirection()))) {
                        confirm(action.getSequence(), action.getPos());
                        return;
                    }
                }
                case PlayerInteractEntityC2SPacket use when useStand(use) -> {
                    return;
                }
                case PickItemFromEntityC2SPacket pick when pickStand(pick) -> {
                    inventoryChanged();
                    return;
                }
                case HandSwingC2SPacket swing when !touched && request.air() -> click(() -> tools.attack());
                default -> {}
            }
        }
        // What has happened by itself until now is not part of this step.
        living.flush(false);
        living.receive(request.packet());
        living.flush(true);
    }

    private void handle(Request request) {
        if (!player.isSpectator() && (!Room.mayBuild() || isForbidden(request.packet()))) {
            handleGuest(request);
            return;
        }
        if (living != null) {
            handleLiving(request);
            return;
        }
        if (player.isSpectator()) {
            if (request.packet() instanceof PlayerInteractBlockC2SPacket use) world.handlePlayerActionResponse(use.getSequence());
            return;
        }
        // The schematic may have grown since then, but the player has not moved for that reason.
        BlockPos origin = origin(), shift = request.origin().subtract(origin);
        Creative.Builder then = request.builder();
        Creative.Builder builder = new Creative.Builder(then.eyes().add(Vec3d.of(shift)), then.yaw(), then.pitch(), then.sneaking());
        switch (request.packet()) {
            case PlayerInteractBlockC2SPacket use -> {
                BlockHitResult hit = use.getBlockHitResult();
                BlockPos pos = hit.getBlockPos();
                if (use.getHand() == Hand.MAIN_HAND && click(() -> tools.useBlock(pos, hit.getSide())) || putStand(request, use)) {
                    confirm(use.getSequence(), pos, pos.offset(hit.getSide()));
                    return;
                }
                apply(rules.useOnBlock(builder, request.held(), new BlockHitResult(hit.getPos().subtract(Vec3d.of(origin)), hit.getSide(),
                        pos.subtract(origin), hit.isInsideBlock())), origin);
                confirm(use.getSequence(), pos, pos.offset(hit.getSide()));
            }
            case PlayerInteractItemC2SPacket use -> {
                if (clicked || use.getHand() == Hand.MAIN_HAND && click(() -> tools.use())) {
                    confirm(use.getSequence());
                    return;
                }
                if (request.held().isOf(Items.FIREWORK_ROCKET) && player.isGliding()) boost(request.held());
                apply(rules.useBucket(builder, request.held(), player.getBlockInteractionRange()), origin);
                confirm(use.getSequence());
            }
            case PlayerActionC2SPacket action -> {
                switch (action.getAction()) {
                    case START_DESTROY_BLOCK -> {
                        if (!click(() -> tools.attackBlock(action.getPos(), action.getDirection()))) apply(rules.breakBlock(action.getPos().subtract(origin)), origin);
                        confirm(action.getSequence(), action.getPos());
                    }
                    case SWAP_ITEM_WITH_OFFHAND -> {
                        ItemStack other = player.getOffHandStack();
                        player.equipStack(EquipmentSlot.OFFHAND, player.getMainHandStack());
                        player.setStackInHand(Hand.MAIN_HAND, other);
                    }
                    default -> {}
                }
            }
            // Every click swings the arm. Only one into the air has not been handled by now.
            case HandSwingC2SPacket swing -> {
                if (!touched && request.air()) click(() -> tools.attack());
            }
            case PickItemFromBlockC2SPacket pick -> take(rules.pickBlock(pick.pos().subtract(origin)));
            case PickItemFromEntityC2SPacket pick -> pickStand(pick);
            case PlayerInteractEntityC2SPacket use -> useStand(use);
            default -> {}
        }
    }

    /** Nothing changes here. What a guest may use is used by the host, and comes back like everything else. */
    private void handleGuest(Request request) {
        switch (request.packet()) {
            case PlayerInteractBlockC2SPacket use -> {
                BlockHitResult hit = use.getBlockHitResult();
                BlockPos pos = hit.getBlockPos();
                if (Creative.isForGuests(rules.block(pos.subtract(origin())))) {
                    Room.current().use(pos.subtract(base), hit.getSide(), hit.getPos().subtract(Vec3d.of(pos)));
                }
                confirm(use.getSequence(), pos, pos.up(), pos.down(), pos.offset(hit.getSide()));
            }
            case PlayerInteractItemC2SPacket use -> {
                if (request.held().isOf(Items.FIREWORK_ROCKET) && player.isGliding()) boost(request.held());
                confirm(use.getSequence());
            }
            case PlayerActionC2SPacket action -> confirm(action.getSequence(), action.getPos());
            default -> {}
        }
    }

    /** A rocket pushes a player with an elytra. Normally the server sends it. */
    private void boost(ItemStack stack) {
        FireworksComponent fireworks = stack.get(DataComponentTypes.FIREWORKS);
        int powder = fireworks == null ? 1 : fireworks.flightDuration();
        FireworkRocketEntity rocket = new FireworkRocketEntity(world, stack, player);
        rocket.setId(nextId--);
        world.addEntity(rocket);
        rockets.put(rocket, world.getTime() + ROCKET_TICKS + (long) TICKS_PER_POWDER * powder);
    }

    private void apply(Creative.Result result, BlockPos origin) {
        if (result.tooBig()) showTooBig();
        show(result.changes(), origin);
        reload(result.data(), origin);
    }

    /** The content of a chest, the text of a sign and so on is only sent together with its chunk. */
    private void reload(Set<BlockPos> data, BlockPos origin) {
        if (living != null) {
            data.forEach(pos -> living.followData(pos.add(origin)));
            return;
        }
        for (BlockPos pos : data) {
            ChunkPos chunk = new ChunkPos(pos.add(origin));
            chunks.reload(chunk.x, chunk.z);
        }
    }

    /** @param origin where the position 0, 0, 0 of the changes lies in the world */
    private void show(Long2ObjectMap<BlockState> changes, BlockPos origin) {
        if (living != null) {
            if (!changes.isEmpty()) living.follow(changes, origin);
            return;
        }
        fluids.changed(changes.keySet(), origin);
        int limit = changes.size() > VERY_MANY_CHANGES ? SOME_CHANGES : MANY_CHANGES;
        Long2IntOpenHashMap counts = new Long2IntOpenHashMap();
        if (changes.size() > MANY_CHANGES) changes.keySet().forEach((long pos) -> counts.addTo(chunk(pos, origin), 1));
        // Nothing is left for single blocks.
        boolean whole = !counts.isEmpty() && counts.values().intStream().allMatch(count -> count > limit);
        if (!whole) {
            for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
                if (counts.get(chunk(change.getLongKey(), origin)) <= limit) send(BlockPos.fromLong(change.getLongKey()).add(origin), change.getValue());
            }
        }
        for (Long2IntMap.Entry count : counts.long2IntEntrySet()) {
            if (count.getIntValue() <= limit) continue;
            // The light of the chunks around it changes as well.
            for (int i = 0; i < 9; i++) chunks.reload(ChunkPos.getPackedX(count.getLongKey()) + i % 3 - 1, ChunkPos.getPackedZ(count.getLongKey()) + i / 3 - 1);
        }
    }

    private static long chunk(long pos, BlockPos origin) {
        return ChunkPos.toLong(BlockPos.unpackLongX(pos) + origin.getX() >> 4, BlockPos.unpackLongZ(pos) + origin.getZ() >> 4);
    }

    /** Tells Minecraft how the blocks really are. It has already shown what it expects. */
    private void confirm(int sequence, BlockPos... touched) {
        for (BlockPos pos : touched) {
            if (living != null) network.onBlockUpdate(new BlockUpdateS2CPacket(pos, living.block(pos)));
            else send(pos, rules.block(pos.subtract(origin())));
        }
        world.handlePlayerActionResponse(sequence);
    }

    /** Shows a block of the schematic, or what flows there. */
    private void send(BlockPos pos, BlockState state) {
        chunks.changed(pos);
        showBlock(pos, fluids.over(pos, state));
    }

    private void showFluids(ChunkPos chunk) { fluids.showAgain(chunk); }

    private void showBlock(BlockPos pos, BlockState state) {
        if (chunks.isLoaded(pos) && !world.isOutOfHeightLimit(pos)) network.onBlockUpdate(new BlockUpdateS2CPacket(pos, state));
    }

    private void take(ItemStack stack) {
        if (stack.isEmpty()) return;
        PlayerInventory inventory = player.getInventory();
        int slot = inventory.getSlotWithStack(stack);
        if (PlayerInventory.isValidHotbarIndex(slot)) inventory.setSelectedSlot(slot);
        else if (slot >= 0) inventory.swapSlotWithHotbar(slot);
        else inventory.swapStackWithHotbar(stack);
    }

    /** Minecraft would only give a normal armor stand. */
    private boolean pickStand(PickItemFromEntityC2SPacket pick) {
        ItemStack stack = StandItem.of((living == null ? world : living.world()).getEntityById(pick.id()));
        take(stack);
        return !stack.isEmpty();
    }

    /**
     * Takes a stand of the schematic away, or turns an invisible one when the player is sneaking. Minecraft protects
     * invisible stands, but would give the player what they wear.
     */
    private boolean useStand(PlayerInteractEntityC2SPacket use) {
        int id = ((PlayerInteractEntityC2SPacketAccessor) use).opmatica$getEntityId();
        Map<UUID, NbtCompound> saved = EntityData.byNumber(editor.document().entities());
        for (Map.Entry<UUID, Entity> entry : shown.entrySet()) {
            NbtCompound old = saved.get(entry.getKey());
            if (entry.getValue().getId() != id || old == null || !(entry.getValue() instanceof ArmorStandEntity stand)) continue;
            boolean[] handled = {stand.isInvisible()};
            use.handle(new PlayerInteractEntityC2SPacket.Handler() {
                @Override public void interact(Hand hand) {}
                @Override public void interactAt(Hand hand, Vec3d pos) {
                    if (stand.isInvisible() && use.isPlayerSneaking() && hand == Hand.MAIN_HAND) replaceSaved(old, StandItem.turned(old));
                }
                @Override public void attack() {
                    replaceSaved(old, null);
                    handled[0] = true;
                }
            });
            return handled[0];
        }
        return false;
    }

    void replaceSaved(NbtCompound old, NbtCompound next) {
        flush();
        editor.replaceEntity(old, next);
        EntityData.number(old).ifPresent(this::hideEntity);
        if (next != null) showEntities(EntityData.byNumber(List.of(next)).keySet());
    }

    private boolean putStand(Request request, PlayerInteractBlockC2SPacket use) {
        if (!StandItem.is(request.held())) return false;
        NbtCompound stand = StandItem.place(new ItemPlacementContext(player, use.getHand(), request.held(), use.getBlockHitResult()), origin());
        if (stand != null && !build(new Long2ObjectOpenHashMap<>(), Map.of(), List.of(stand))) showTooBig();
        return true;
    }

    // ---- WorldEdit -------------------------------------------------------------------------------------------

    /** Lets a tool handle a click. Returns true when nothing else should happen. */
    private boolean click(BooleanSupplier action) {
        touched = true;
        if (tools == null || clicked) return clicked;
        if (living != null) living.flush(false);
        BlockPos origin = origin();
        clicked = action.getAsBoolean();
        apply(rules.finish(), origin);
        if (clicked) inventoryChanged();
        return clicked;
    }

    private void runCommand(String command) {
        if (!Room.mayBuild()) {
            player.sendMessage(whyNot(), false);
            return;
        }
        waiting.add(command);
        if (working == null) startCommand();
    }

    /** Millions of blocks take seconds, and the game goes on in the meantime. */
    private void startCommand() {
        if (living != null) flushLiving();
        String command = waiting.remove();
        working = CompletableFuture.supplyAsync(() -> {
            try {
                tools.run(command);
            } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError e) {
                LOGGER.error("The command {} has failed", command, e);
            }
            return rules.take();
        }, OPMaticaClient.getExecutor());
    }

    /**
     * Takes over what the commands have changed and begins with the next one. Nothing else may change the schematic until then.
     *
     * @param wait until all of them are done
     * @return whether nothing is in work any more
     */
    private boolean finishCommands(boolean wait) {
        while (working != null) {
            if (!wait && !working.isDone()) return false;
            BlockPos origin = origin();
            Creative.Taken taken = working.join();
            working = null;
            for (Runnable change = forPlayer.poll(); change != null; change = forPlayer.poll()) change.run();
            apply(rules.apply(taken), origin);
            inventoryChanged();
            if (!waiting.isEmpty()) startCommand();
        }
        return true;
    }

    private static void showSelection(BuildTools.Selection selection) {
        if (selection.region() != null) GizmoDrawing.box(selection.region().expand(0.005), DrawStyle.stroked(REGION, 2)).ignoreOcclusion();
        if (selection.first() != null) GizmoDrawing.box(new Box(selection.first()).expand(0.01), DrawStyle.stroked(FIRST_CORNER, 2)).ignoreOcclusion();
    }

    /** From now on this is the world that the player is waiting for. */
    void come() { space.taken(); }

    void close() {
        finishCommands(true);
        // The next session can only start WorldEdit after this one has ended it.
        BuildTools started = startingTools == null ? null : startingTools.join();
        if (started != null) started.close();
        if (living != null) living.close();
        space.close();
    }

    /**
     * Puts many blocks into the schematic in one step, exactly as they are given.
     *
     * @param changes  by packed position in the grid
     * @param entities in the grid as well, every one with a number of its own
     * @return false when the schematic would get too big. Nothing is changed then.
     */
    boolean build(Long2ObjectMap<BlockState> changes, Map<BlockPos, NbtCompound> data, List<NbtCompound> entities) {
        flush();
        BlockPos origin = origin();
        editor.keepInside(changes);
        if (!entities.stream().allMatch(this::isFree)) entities = entities.stream().filter(this::isFree).toList();
        if (!editor.build(changes, data, entities)) return false;
        apply(new Creative.Result(changes, data.keySet(), false), origin);
        showEntities(EntityData.byNumber(entities).keySet());
        return true;
    }

    /** Whether the player may change something there. During a contest that is only their own field. */
    private boolean isFree(BlockPos pos) { return editor.isFree(pos.subtract(origin())); }

    /** @param entity in the grid */
    boolean isFree(NbtCompound entity) {
        NbtList pos = entity.getListOrEmpty("Pos");
        return editor.isFree(BlockPos.ofFloored(pos.getDouble(0, 0), pos.getDouble(1, 0), pos.getDouble(2, 0)));
    }

    /** Whether a click would change something in the field of somebody else. */
    private boolean isForbidden(Packet<?> packet) {
        if (!editor.isLimited()) return false;
        boolean forbidden = switch (packet) {
            case PlayerInteractBlockC2SPacket use -> !isFree(use.getBlockHitResult().getBlockPos().offset(use.getBlockHitResult().getSide()));
            case PlayerInteractItemC2SPacket use -> client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                    && !isFree(hit.getBlockPos().offset(hit.getSide()));
            case PlayerActionC2SPacket action when action.getAction() == PlayerActionC2SPacket.Action.START_DESTROY_BLOCK -> !isFree(action.getPos());
            case PlayerInteractEntityC2SPacket use -> {
                Entity entity = world.getEntityById(((PlayerInteractEntityC2SPacketAccessor) use).opmatica$getEntityId());
                yield entity != null && !isFree(entity.getBlockPos());
            }
            default -> false;
        };
        if (forbidden) client.inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.contest.outside"), false);
        return forbidden;
    }

    /** Undoes or repeats the last step. */
    void undo(boolean redo) { change(redo ? editor::redo : editor::undo); }

    /** Makes the schematic like an earlier state of it. Returns false when it would get too big. */
    boolean restore(SchematicDocument wanted) {
        if (!editor.canRestore(wanted)) return false;
        change(() -> editor.restore(wanted));
        return true;
    }

    /** Shows everything that a big step changes. */
    private void change(Supplier<SchematicEditor.Touched> step) {
        flush();
        SchematicDocument before = editor.document();
        BlockPos oldOrigin = origin();
        Set<UUID> old = EntityData.byNumber(before.entities()).keySet();
        SchematicEditor.Touched touched = step.get();
        SchematicDocument after = editor.document();
        BlockPos origin = origin();
        // Positions in the world, because a schematic can be higher than it.
        LongArrayList places = new LongArrayList();
        List<BlockState> states = new ArrayList<>();
        Set<BlockPos> data = new HashSet<>();
        if (touched != null) {
            for (int cell : touched.cells()) {
                BlockPos pos = editor.place(cell), place = pos.add(origin);
                if (!world.isOutOfHeightLimit(place)) {
                    places.add(place.asLong());
                    states.add(ChunkFeed.orAir(after.grid().get(pos.getX(), pos.getY(), pos.getZ())));
                }
            }
            data.addAll(touched.data());
        } else if (after != before) {
            BlockPos moved = oldOrigin.subtract(origin);
            after.grid().compare(before.grid(), moved.getX(), moved.getY(), moved.getZ(), (x, y, z, now) -> {
                int height = y + origin.getY();
                if (!world.isOutOfHeightLimit(height)) {
                    places.add(BlockPos.asLong(x + origin.getX(), height, z + origin.getZ()));
                    states.add(ChunkFeed.orAir(now));
                }
            });
            after.blockEntities().forEach((pos, nbt) -> {
                NbtCompound had = before.blockEntities().get(pos.subtract(moved));
                if (had == null || !SchematicTransfer.withoutPlace(nbt).equals(SchematicTransfer.withoutPlace(had))) data.add(pos);
            });
            // A chest that is empty again has nothing any more.
            before.blockEntities().keySet().forEach(pos -> {
                if (!after.blockEntities().containsKey(pos.add(moved))) data.add(pos.add(moved));
            });
        }
        show(new Long2ObjectArrayMap<>(places.toLongArray(), states.toArray()), BlockPos.ORIGIN);
        reload(data, origin);
        Set<UUID> now = EntityData.byNumber(after.entities()).keySet(), added = new HashSet<>(now);
        old.stream().filter(number -> !now.contains(number)).forEach(this::hideEntity);
        added.removeAll(old);
        showEntities(added);
    }

    // ---- Entities --------------------------------------------------------------------------------------------

    /** Shows item frames, paintings, armor stands, animals and so on. They cannot be changed here. */
    private void showEntities(List<NbtCompound> entities) {
        arriving.add(new Arrival(entities));
        if (entities.size() <= FEW_ENTITIES) showArriving(Long.MAX_VALUE);
    }

    /** Hundreds of them take a while, so they come little by little. */
    private void showArriving(long nanos) {
        long begin = System.nanoTime();
        while (!arriving.isEmpty() && System.nanoTime() - begin < nanos) {
            if (nanos != Long.MAX_VALUE && !arriving.peek().ready.isDone()) return;
            if (arriving.peek().next()) arriving.remove();
        }
    }

    /** Entities with their new numbers. Many of them are made ready on another thread. */
    private record Ready(Map<UUID, UUID> numbers, Iterator<List<NbtCompound>> left) {}

    /** Entities that come together. */
    private final class Arrival {
        private final Map<UUID, Entity> known = new HashMap<>();
        private final CompletableFuture<Ready> ready;

        Arrival(List<NbtCompound> entities) {
            List<NbtCompound> all = List.copyOf(entities);
            BlockGrid grid = editor.grid();
            BlockPos origin = origin();
            ready = CompletableFuture.supplyAsync(() -> {
                SavedEntities saved = new SavedEntities(grid, all, origin);
                return new Ready(saved.numbers(), all.stream().map(saved::ready).toList().iterator());
            }, all.size() <= FEW_ENTITIES ? Runnable::run : OPMaticaClient.getExecutor());
        }

        /** Shows one more. Returns true when that was the last one. */
        boolean next() {
            Ready saved = ready.join();
            if (saved.left.hasNext() && nextId >= -1_000_000 - MAX_ENTITIES) {
                saved.left.next().forEach(this::show);
                return false;
            }
            // Whoever holds a leash may come later in the file.
            for (Entity entity : known.values()) if (entity instanceof Leashable animal) tie(animal, known);
            saved.numbers.forEach((before, number) -> {
                if (known.containsKey(number)) shown.put(before, known.get(number));
            });
            return true;
        }

        private void show(NbtCompound data) {
            try {
                Entity entity = EntityType.loadEntityWithPassengers(data, living == null ? world : living.world(), SpawnReason.LOAD, loaded -> loaded);
                if (entity == null) return;
                if (living != null) living.add(entity);
                else showTexts(entity, data);
                entity.streamSelfAndPassengers().forEach(part -> {
                    known.put(part.getUuid(), part);
                    if (living != null) return;
                    part.setId(nextId--);
                    world.addEntity(part);
                });
            } catch (RuntimeException e) {
                // An entity of another version or another mod. Everything else is still shown.
            }
        }
    }

    /** Minecraft leaves floating texts empty when they are not loaded by a server. */
    private void showTexts(Entity entity, NbtCompound data) {
        Map<UUID, Text> texts = new HashMap<>();
        Passengers.forAll(data, part -> {
            if (part.contains("text")) EntityData.number(part).ifPresent(number -> part.get("text", TextCodecs.CODEC, world.getRegistryManager().getOps(NbtOps.INSTANCE))
                    .ifPresent(text -> texts.put(number, text)));
        });
        if (texts.isEmpty()) return;
        entity.streamSelfAndPassengers().forEach(part -> {
            Text text = texts.get(part.getUuid());
            if (text != null && part instanceof DisplayEntity.TextDisplayEntity display) ((TextDisplayEntityAccessor) display).opmatica$setText(text);
        });
    }

    private void showEntities(Set<UUID> numbers) {
        if (numbers.isEmpty()) return;
        showEntities(editor.document().entities().stream().filter(entity -> EntityData.number(entity).filter(numbers::contains).isPresent()).toList());
    }

    private void hideEntity(UUID number) {
        showArriving(Long.MAX_VALUE);
        Entity entity = shown.remove(number);
        if (entity == null) return;
        if (living != null) {
            living.remove(entity);
            return;
        }
        for (Entity part : entity.streamSelfAndPassengers().toList()) {
            Entity holder = part instanceof Leashable animal ? animal.getLeashHolder() : null;
            world.removeEntity(part.getId(), Entity.RemovalReason.DISCARDED);
            // A living world removes knots without a leash by itself.
            if (holder instanceof LeashKnotEntity && Leashable.collectLeashablesHeldBy(holder).stream().allMatch(animal -> ((Entity) animal).isRemoved())) {
                world.removeEntity(holder.getId(), Entity.RemovalReason.DISCARDED);
            }
        }
    }

    /** Minecraft would only look for the other end of a leash later, and never without a living world. */
    private void tie(Leashable animal, Map<UUID, Entity> known) {
        Leashable.LeashData leash = animal.getLeashData();
        if (leash == null || leash.unresolvedLeashData == null) return;
        // A living world makes the knots at fences by itself.
        if (living != null && leash.unresolvedLeashData.right().isPresent()) return;
        Entity holder = leash.unresolvedLeashData.map(known::get, this::knot);
        // The holder is not part of the schematic, or this version of Minecraft does not have it.
        if (holder == null) animal.setLeashData(null);
        else animal.attachLeash(holder, living != null);
    }

    /** The end of a leash at a fence. */
    private LeashKnotEntity knot(BlockPos fence) {
        for (LeashKnotEntity knot : world.getNonSpectatingEntities(LeashKnotEntity.class, new Box(fence))) {
            if (knot.getAttachedBlockPos().equals(fence)) return knot;
        }
        LeashKnotEntity knot = new LeashKnotEntity(world, fence);
        knot.setId(nextId--);
        world.addEntity(knot);
        return knot;
    }
}
