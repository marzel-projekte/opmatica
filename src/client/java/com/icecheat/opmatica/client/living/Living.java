package com.icecheat.opmatica.client.living;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.living.WorldRules.Water;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.net.FabricSession;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.Falling;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.fluid.FluidState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ServerPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerLoadedC2SPacket;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.network.packet.s2c.play.AdvancementUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.CommandTreeS2CPacket;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardDisplayS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardObjectiveUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ServerMetadataS2CPacket;
import net.minecraft.network.packet.s2c.play.StatisticsS2CPacket;
import net.minecraft.network.packet.s2c.play.TeamS2CPacket;
import net.minecraft.network.packet.s2c.play.TickStepS2CPacket;
import net.minecraft.network.packet.s2c.play.UpdateTickRateS2CPacket;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ConnectedClientData;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.level.storage.LevelStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Lets everything in a schematic live: redstone, falling sand, water, mobs and so on. Minecraft's own rules work in a
 * {@link LivingWorld}, and whatever they change also changes in the schematic. Main thread only.
 */
public final class Living {
    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    public static final int MAX_VIEW_DISTANCE = 16;
    private static final int MAX_SIMULATION_DISTANCE = 10;
    /** How many chunks around the schematic are there as well. All of them are empty, but every one takes time. */
    private static final int MARGIN = 6;
    /** Furnaces and hoppers change all the time, so their content is only looked at once per second. */
    private static final int DATA_INTERVAL = 20;
    /** Water next to more changed blocks than this only flows after something else touches it. */
    private static final int MAX_WAKING = 100_000;
    /** More blocks than this are placed in many ticks, and each of them takes no longer than this. */
    private static final int MANY = 4096;
    private static final long NANOS_PER_TICK = 10_000_000;
    private static final long NANOS_PER_FRAME = 2_000_000;
    private static final int REHEARSED_TICKS = 20, MAX_REHEARSED_TICKS = 400, REHEARSED_MILLIS = 5;
    private static final int QUIET = Block.NOTIFY_LISTENERS | Block.FORCE_STATE_AND_SKIP_CALLBACKS_AND_DROPS;

    private final SchematicEditor editor;
    private final Supplier<BlockPos> origin;
    private final Path folder;
    private final Executor worker;
    private final LevelStorage.Session files;
    private final LivingGenerator generator;
    private final LivingServer server;
    private final LivingWorld world;
    private final LivingPlayer player;
    /** Lets the player come in, or null when they are inside. */
    private Runnable joining;
    /** What still has to be done after a big change, in this order. Until then the time stands still. */
    private final Deque<Work> unfinished = new ArrayDeque<>();
    private List<Packet<?>> answers = new ArrayList<>();
    private int sinceData;
    private boolean tooBig;

    /**
     * @param origin where the first block of the schematic lies in the world. Changes when the schematic grows.
     * @param cache  a folder for files that are only needed while the world lives
     */
    public Living(LivingData data, SchematicEditor editor, Supplier<BlockPos> origin, GameProfile profile, Vec3d place, float yaw, float pitch,
                  Path cache, Executor worker) throws IOException {
        MinecraftClient client = MinecraftClient.getInstance();
        this.editor = editor;
        this.origin = origin;
        this.worker = worker;
        worker.execute(() -> deleteOld(cache));
        folder = cache.resolve(UUID.randomUUID().toString());
        files = LevelStorage.create(folder).createSessionWithoutSymlinkCheck("world");
        generator = data.generator();
        generator.update(editor.document(), origin.get(), true);
        int size = Math.max(editor.grid().width, editor.grid().length) / 16 + MARGIN;
        int distance = Math.clamp(client.options.getClampedViewDistance(), 2, Math.min(size, MAX_VIEW_DISTANCE));
        server = new LivingServer(data, data.world(generator), files, client.getApiServices(), profile, distance, Math.min(distance, MAX_SIMULATION_DISTANCE));
        world = server.world();
        player = new LivingPlayer(server, world, profile, client.options.getSyncedOptions());
        player.refreshPositionAndAngles(place, yaw, pitch);
        LivingConnection connection = new LivingConnection(packet -> answers.add(packet));
        joining = () -> server.getPlayerManager().onPlayerConnect(connection, player,
                new ConnectedClientData(profile, 0, client.options.getSyncedOptions(), false));
    }

    /**
     * Lets a tiny world live for a moment. The first one is many times slower than all others, which would hold up the
     * game when the player comes in. Not for the main thread.
     */
    static void rehearse(LivingData data, Path cache, Executor worker) {
        try {
            BlockGrid grid = new BlockGrid(1, 1, 1);
            grid.set(0, 0, 0, Blocks.STONE.getDefaultState());
            SchematicEditor editor = new SchematicEditor(new SchematicDocument(grid, BlockPos.ORIGIN, new HashMap<>(), List.of(), "", ""));
            Living living = new Living(data, editor, () -> BlockPos.ORIGIN, MinecraftClient.getInstance().getGameProfile(), new Vec3d(0.5, 1, 0.5), 0, 0, cache, worker);
            try {
                for (int ready = 0, ticks = 0; ready < REHEARSED_TICKS && ticks < MAX_REHEARSED_TICKS; ticks++) {
                    living.tick();
                    living.deliver(packet -> {});
                    if (living.isReady()) ready++;
                    Thread.sleep(REHEARSED_MILLIS);
                }
            } finally {
                living.close();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException | LinkageError e) {
            // If this is a real problem, the player hears about it when they come in.
            LOGGER.warn("The first living world could not be tried out", e);
        }
    }

    /** Making the world and coming in both take a moment, so they do not have to happen in the same tick. */
    private void join() {
        if (joining == null) return;
        Runnable now = joining;
        joining = null;
        now.run();
        player.changeGameMode(GameMode.CREATIVE);
        setFlying(true);
        receive(new PlayerLoadedC2SPacket());
    }

    /** Does a part of something. Returns true when all of it is done. */
    private interface Work {
        boolean proceed(long end);
    }

    /** Whether a big change is not finished yet. */
    public boolean isBusy() { return !unfinished.isEmpty(); }

    /** Whether the world is loaded where the player is, and as it should be. Before that it cannot take anything that the player does. */
    public boolean isReady() { return joining == null && !isBusy() && world.hasChunk(player); }

    /** The player has this number in the world, and the game has to use the same one. */
    public int playerId() { return player.getId(); }

    /** Takes over what the player has in the game, for example after a command has given them something. */
    public void copyInventory(PlayerInventory from) {
        join();
        PlayerInventory to = player.getInventory();
        for (int i = 0; i < from.size(); i++) {
            if (!ItemStack.areEqual(from.getStack(i), to.getStack(i))) to.setStack(i, from.getStack(i).copy());
        }
        to.setSelectedSlot(from.getSelectedSlot());
        player.playerScreenHandler.syncState();
    }

    public void setGameMode(GameMode mode) {
        join();
        player.changeGameMode(mode);
    }

    public void setFlying(boolean flying) {
        join();
        player.getAbilities().flying = flying;
        player.sendAbilitiesUpdate();
    }

    /** Not as a step of the player, because Minecraft refuses one that ends below a ceiling under which they have to crouch. */
    public void moveTo(Vec3d place) {
        place(player, place);
        player.networkHandler.syncWithPlayerPosition();
    }

    /** Moves a player, who crouches at once where the ceiling is low, because they would be inside of it otherwise. */
    public static void place(PlayerEntity player, Vec3d place) {
        player.setVelocity(Vec3d.ZERO);
        player.refreshPositionAndAngles(place, player.getYaw(), player.getPitch());
        Box standing = player.getDimensions(EntityPose.STANDING).getBoxAt(place).contract(1.0E-5);
        if (!player.isSpectator() && !player.getEntityWorld().isSpaceEmpty(player, standing)) player.setPose(EntityPose.CROUCHING);
    }

    /** Something that the player does. */
    @SuppressWarnings("unchecked")
    public void receive(Packet<?> packet) {
        ((Packet<ServerPlayPacketListener>) packet).apply(player.networkHandler);
    }

    /** Somebody who may not build uses a door, a lever or a button. That is not a step of the player. */
    public void use(BlockHitResult hit) { inOrder(() -> useNow(hit)); }

    private void useNow(BlockHitResult hit) {
        flush(false);
        world.getBlockState(hit.getBlockPos()).onUse(world, player, hit);
        flush(false);
    }

    /** Lets one tick pass. */
    public void tick() {
        if (joining != null) {
            join();
            return;
        }
        generator.update(editor.document(), origin.get(), false);
        long end = System.nanoTime() + NANOS_PER_TICK;
        while (!unfinished.isEmpty() && unfinished.peek().proceed(end)) unfinished.remove();
        if (server.getTickManager().isFrozen() == unfinished.isEmpty()) server.getTickManager().setFrozen(!unfinished.isEmpty());
        server.advance();
        flush(false);
        if (++sinceData >= DATA_INTERVAL) flushData();
    }

    /** Call it often while somebody waits for this world. */
    public void hurry() { server.makeChunks(NANOS_PER_FRAME); }

    /** Hands over what the world wants to show. */
    public void deliver(Consumer<Packet<?>> game) {
        List<Packet<?>> now = answers;
        answers = new ArrayList<>();
        for (Packet<?> packet : now) if (isForGame(packet)) game.accept(packet);
    }

    /** Chat, the player list and so on stay those of the real server, and the game has already joined. */
    private static boolean isForGame(Packet<?> packet) {
        return !(packet instanceof GameJoinS2CPacket || packet instanceof PlayerRespawnS2CPacket || packet instanceof CommandTreeS2CPacket
                || packet instanceof PlayerListS2CPacket || packet instanceof PlayerRemoveS2CPacket || packet instanceof CustomPayloadS2CPacket
                || packet instanceof AdvancementUpdateS2CPacket || packet instanceof StatisticsS2CPacket || packet instanceof ServerMetadataS2CPacket
                || packet instanceof DisconnectS2CPacket || packet instanceof TeamS2CPacket || packet instanceof ScoreboardDisplayS2CPacket
                || packet instanceof ScoreboardObjectiveUpdateS2CPacket || packet instanceof UpdateTickRateS2CPacket || packet instanceof TickStepS2CPacket);
    }

    // ---- From the world to the schematic ---------------------------------------------------------------------

    /**
     * Changes the schematic like the world has changed.
     *
     * @param byPlayer the player has done it, so it is a step of its own. Everything else belongs to the step before.
     */
    public void flush(boolean byPlayer) {
        if (!world.hasChanged()) return;
        BlockPos start = origin.get();
        LongSet places = world.takeChanged();
        Long2ObjectMap<BlockState> changes = new Long2ObjectOpenHashMap<>(places.size());
        places.forEach((long packed) -> {
            BlockPos pos = BlockPos.fromLong(packed);
            BlockState state = world.getBlockState(pos);
            // On its way. It is noticed again when it arrives.
            if (state.isOf(Blocks.MOVING_PISTON)) return;
            changes.put(pos.subtract(start).asLong(), saved(state));
        });
        if (changes.isEmpty()) return;
        tooBig |= !(byPlayer ? editor.build(changes, Map.of()) : editor.buildAlong(changes, Map.of()));
        generator.update(editor.document(), origin.get(), false);
    }

    /** Only sources are part of a schematic, what flows out of them comes back by itself. */
    private static BlockState saved(BlockState state) {
        return state.getBlock() instanceof FluidBlock && !state.getFluidState().isStill() ? Blocks.AIR.getDefaultState() : state;
    }

    /** The content of chests, the text of signs and so on. */
    public void flushData() {
        sinceData = 0;
        LongSet places = world.takeChangedData();
        if (places.isEmpty()) return;
        BlockPos start = origin.get();
        Map<BlockPos, NbtCompound> data = new HashMap<>();
        places.forEach((long packed) -> {
            BlockPos pos = BlockPos.fromLong(packed), inside = pos.subtract(start);
            BlockGrid grid = editor.grid();
            BlockEntity entity = world.getBlockEntity(pos);
            if (entity == null || !grid.contains(inside.getX(), inside.getY(), inside.getZ()) || world.getBlockState(pos).isOf(Blocks.MOVING_PISTON)) return;
            NbtCompound nbt = entity.createNbtWithIdentifyingData(world.getRegistryManager());
            for (String place : List.of("x", "y", "z")) nbt.remove(place);
            if (!nbt.equals(editor.document().blockEntities().get(inside))) data.put(inside, nbt);
        });
        if (data.isEmpty()) return;
        editor.buildAlong(Long2ObjectMaps.emptyMap(), data);
        generator.update(editor.document(), start, true);
    }

    /** True once after the schematic could not grow any more. */
    public boolean takeTooBig() {
        boolean was = tooBig;
        tooBig = false;
        return was;
    }

    // ---- From the schematic to the world ---------------------------------------------------------------------

    /** Does something at once, or after everything that is not finished yet. */
    private void inOrder(Runnable action) {
        if (unfinished.isEmpty()) action.run();
        else unfinished.add(end -> {
            action.run();
            return true;
        });
    }

    /**
     * Blocks that a tool has changed in the schematic. Nothing around them reacts, except for water.
     *
     * @param changes do not change any more
     * @param start where the position 0, 0, 0 of the changes lies in the world
     */
    public void follow(Long2ObjectMap<BlockState> changes, BlockPos start) {
        generator.update(editor.document(), origin.get(), true);
        Work work = following(changes, start);
        if (!unfinished.isEmpty() || changes.size() > MANY) unfinished.add(work);
        else work.proceed(Long.MAX_VALUE);
    }

    private Work following(Long2ObjectMap<BlockState> changes, BlockPos start) {
        Iterator<Long2ObjectMap.Entry<BlockState>> blocks = Long2ObjectMaps.fastIterator(changes);
        LongIterator places = changes.keySet().iterator();
        LongSet woken = new LongOpenHashSet();
        return end -> {
            world.follow(() -> {
                for (int i = 1; blocks.hasNext(); i++) {
                    Long2ObjectMap.Entry<BlockState> change = blocks.next();
                    BlockPos pos = BlockPos.fromLong(change.getLongKey()).add(start);
                    if (!world.isOutOfHeightLimit(pos)) world.setBlockState(pos, change.getValue(), QUIET, 0);
                    if (i % 64 == 0 && System.nanoTime() > end) return;
                }
            });
            if (blocks.hasNext()) return false;
            if (WorldRules.water() == Water.STILL || changes.size() > MAX_WAKING) return true;
            for (int i = 1; places.hasNext(); i++) {
                BlockPos pos = BlockPos.fromLong(places.nextLong()).add(start);
                wake(pos, woken);
                for (Direction side : Direction.values()) wake(pos.offset(side), woken);
                if (i % 64 == 0 && System.nanoTime() > end) return false;
            }
            return true;
        };
    }

    /**
     * Blocks that somebody else has built. Everything around them reacts as if they had been placed here.
     *
     * @param start where the position 0, 0, 0 of the changes lies in the world
     */
    public void react(Long2ObjectMap<BlockState> changes, BlockPos start) { inOrder(() -> reactNow(changes, start)); }

    private void reactNow(Long2ObjectMap<BlockState> changes, BlockPos start) {
        Map<BlockPos, BlockState> before = new HashMap<>();
        for (Long2ObjectMap.Entry<BlockState> change : Long2ObjectMaps.fastIterable(changes)) {
            BlockPos pos = BlockPos.fromLong(change.getLongKey()).add(start);
            BlockState old = world.getBlockState(pos);
            if (old != change.getValue() && !world.isOutOfHeightLimit(pos)) before.put(pos, old);
        }
        generator.update(editor.document(), origin.get(), true);
        following(changes, start).proceed(Long.MAX_VALUE);
        before.forEach((pos, old) -> {
            BlockState now = world.getBlockState(pos);
            // Something before it in this list may have moved it already.
            if (now != changes.get(pos.subtract(start).asLong())) return;
            if (now.getBlock() instanceof ButtonBlock button && old.isOf(button) && now.get(ButtonBlock.POWERED)) {
                button.powerOn(old, world, pos, null);
                return;
            }
            if (world.canReact(now, pos) || now.getBlock() instanceof Falling) now.onBlockAdded(world, pos, old, false);
            world.updateNeighbors(pos, now.getBlock());
            now.updateNeighbors(world, pos, Block.NOTIFY_ALL);
            if (now.hasComparatorOutput() || old.hasComparatorOutput()) world.updateComparators(pos, now.getBlock());
            if (!now.emitsRedstonePower() && !old.emitsRedstonePower()) return;
            // Levers and so on also give power to what lies behind the block they are fixed to.
            for (Direction side : Direction.values()) world.updateNeighbors(pos.offset(side), now.getBlock());
        });
    }

    private void wake(BlockPos pos, LongSet woken) {
        FluidState fluid = world.getFluidState(pos);
        if (!fluid.isEmpty() && woken.add(pos.asLong())) world.scheduleFluidTick(pos, fluid.getFluid(), fluid.getFluid().getTickRate(world));
    }

    /** The content of a chest, the text of a sign and so on, as it is in the schematic. */
    public void followData(BlockPos pos) { inOrder(() -> followDataNow(pos)); }

    private void followDataNow(BlockPos pos) {
        NbtCompound nbt = editor.document().blockEntities().get(pos.subtract(origin.get()));
        BlockState state = world.getBlockState(pos);
        if (!state.hasBlockEntity()) return;
        world.follow(() -> {
            try {
                BlockEntity entity = nbt != null ? BlockEntity.createFromNbt(pos, state, nbt, world.getRegistryManager())
                        : ((BlockEntityProvider) state.getBlock()).createBlockEntity(pos, state);
                if (entity == null) return;
                world.removeBlockEntity(pos);
                world.addBlockEntity(entity);
                world.updateListeners(pos, state, state, Block.NOTIFY_ALL);
            } catch (RuntimeException e) {
                // Data of another version or another mod. The block itself is still there.
            }
        });
    }

    /** Puts an entity of the schematic into the world. */
    public void add(Entity entity) { world.follow(() -> world.spawnNewEntityAndPassengers(entity)); }
    public void remove(Entity entity) { world.follow(() -> List.copyOf(entity.streamSelfAndPassengers().toList()).forEach(Entity::discard)); }
    public LivingWorld world() { return world; }
    public BlockState block(BlockPos pos) { return world.getBlockState(pos); }

    /** The player has switched something on or off. */
    public void applyRules(boolean waterStarts) {
        server.applyRules();
        if (!LivingWorld.canHaveMobs()) world.removeMobs();
        if (waterStarts) inOrder(this::startWater);
    }

    private void startWater() {
        BlockGrid grid = editor.grid();
        BlockPos start = origin.get();
        boolean[] fluids = new boolean[grid.palette().size()];
        for (int i = 1; i < fluids.length; i++) fluids[i] = !grid.palette().get(i).getFluidState().isEmpty();
        for (int y = 0; y < grid.height; y++) {
            for (int z = 0; z < grid.length; z++) {
                for (int x = 0; x < grid.width; x++) {
                    if (!fluids[grid.index(x, y, z)] || !LivingGenerator.canLeave(grid, x, y, z)) continue;
                    BlockPos pos = start.add(x, y, z);
                    if (world.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
                    FluidState fluid = world.getFluidState(pos);
                    if (!fluid.isEmpty()) world.scheduleFluidTick(pos, fluid.getFluid(), fluid.getFluid().getTickRate(world));
                }
            }
        }
    }

    // ---- Commands --------------------------------------------------------------------------------------------

    /** @param command without the slash */
    public void run(String command) {
        if (command.startsWith("summon") && !LivingWorld.canHaveMobs()) {
            MinecraftClient.getInstance().player.sendMessage(Text.translatable("opmatica.ui.creative.living.no_mobs"), false);
            return;
        }
        join();
        server.getCommandManager().parseAndExecute(player.getCommandSource(), command);
    }

    public Suggestions suggest(SuggestionsBuilder builder) {
        // The input begins with the slash, which Minecraft's own commands do not know.
        String typed = builder.getInput();
        int slash = typed.startsWith("/") ? 1 : 0;
        StringReader reader = new StringReader(typed);
        reader.setCursor(slash);
        ParseResults<ServerCommandSource> parsed = server.getCommandManager().getDispatcher().parse(reader, player.getCommandSource());
        return server.getCommandManager().getDispatcher().getCompletionSuggestions(parsed).getNow(Suggestions.empty().join());
    }

    // ---- End -------------------------------------------------------------------------------------------------

    /** Nothing of this world is kept, so nothing has to be written. */
    public void close() {
        flush(false);
        flushData();
        FabricSession.end(player.networkHandler);
        // Minecraft's advancements know every player until they leave.
        player.getAdvancementTracker().clearCriteria();
        worker.execute(() -> {
            try {
                world.close();
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("The living world of the schematic could not be closed", e);
            }
            files.tryClose();
            delete(folder);
        });
    }

    /** Removes what earlier games have left behind when they have crashed. Another game may still use a new one. */
    private static void deleteOld(Path cache) {
        if (Files.notExists(cache)) return;
        Instant yesterday = Instant.now().minus(Duration.ofDays(1));
        try (Stream<Path> folders = Files.list(cache)) {
            for (Path old : folders.toList()) if (Files.getLastModifiedTime(old).toInstant().isBefore(yesterday)) delete(old);
        } catch (IOException e) {
            LOGGER.debug("{} could not be cleaned up", cache, e);
        }
    }

    private static void delete(Path folder) {
        if (Files.notExists(folder)) return;
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException problem) throws IOException {
                    Files.delete(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            LOGGER.debug("{} could not be removed", folder, e);
        }
    }
}
