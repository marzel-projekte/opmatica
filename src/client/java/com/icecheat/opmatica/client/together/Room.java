package com.icecheat.opmatica.client.together;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.config.ConfigData.KnownRoom;
import com.icecheat.opmatica.client.config.ConfigManager;
import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.library.SchematicDocument;
import com.icecheat.opmatica.client.library.SchematicTransfer;
import com.icecheat.opmatica.client.market.MarketAuth;
import com.icecheat.opmatica.client.together.Wire.Member;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Building together in one schematic. Every member has the whole schematic, and the server passes on what changes. It
 * also stores all of it, so everybody can go on at any time, whoever else is there.
 *
 * <p>Few messages: a member sends at most one every {@link #SEND_TICKS} ticks, with everything that has happened since the
 * last one, only every second time while just moving, and none at all while nothing happens. As long as nobody else is
 * there, only the blocks are sent, and only every {@link #ALONE_TICKS} ticks.
 *
 * <p>Same result for everybody: the server puts all changes in one order, and the last one at a place counts. An own
 * change that is still on its way will be later in that order than everything that arrives before the server has confirmed
 * it. So such places ignore what arrives.
 *
 * <p>Main thread only.
 */
public final class Room {
    public enum State {
        CONNECTING,
        /** Connected, but the schematic has not arrived yet. */
        WAITING,
        ACTIVE,
        /** The connection is lost. What the player builds in the meantime is sent later. */
        RECONNECTING,
        ENDED
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("OPMatica");
    private static final int SEND_TICKS = 5, SEND_TICKS_IN_CROWD = 8, CROWD = 5, ALONE_TICKS = 600;
    /** Bigger changes than this many full messages are spread over some time. */
    private static final int MESSAGES_AT_ONCE = 2;
    private static final int MAX_CELL_BYTES = 280 * 1024;
    private static final int MAX_SCHEMATIC_BYTES = 32 << 20;
    private static final long SCHEMATIC_WAIT_NANOS = 60_000_000_000L;
    private static final long PING_NANOS = 500_000_000L;
    private static final int[] RETRY_SECONDS = {1, 3, 8, 15, 30};
    /** After this time a connection counts as good, so a new problem gets all attempts again. */
    private static final long STABLE_NANOS = 60_000_000_000L;

    // The same numbers as in opmatica-build-rooms/src/protocol.ts.
    private static final int KICKED = 4403, GONE = 4404, REPLACED = 4409, DELETED = 4410;

    private static Room current;
    private static Failure failure;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private State state = State.CONNECTING;
    /** Null until the room is open, empty while a guest has not been told. */
    private String code;
    /** The number of the public room through which the player has come in, or null. */
    private String pass;
    private RoomSocket socket;
    /** Counts the connections, so that nothing from an old one is heard any more. */
    private int connection;
    private int attempts;
    private boolean signedInAgain;
    private long activeSince, waitingSince;

    private int you, host;
    private List<Member> members = List.of();
    /** Whose other version the player has already heard about. */
    private final Set<UUID> compared = new HashSet<>();
    private Role newcomers = Role.BUILDER;
    private List<Wire.Account> removed = List.of();
    private Boolean open;
    private final Avatars avatars = new Avatars();

    /** What the members build in. Null until the schematic of somebody else has arrived. */
    private SchematicEditor editor;
    private String title;
    /** The file of the player that belongs to the room, or null. */
    private String file;
    /** Opens what has arrived. Returns null when that is not possible any more. */
    private BiFunction<SchematicDocument, String, SchematicEditor> opener;
    private ByteArrayOutputStream pieces;
    /** Counts how often the schematic has been announced, because only the last one matters. */
    private int delivery;
    private boolean reconnecting;
    /** The state of the others after the connection was lost, until it is taken over. */
    private SchematicDocument newest;

    private final List<Wire.Message> inbox = new ArrayList<>();
    /** The server wants to have the whole schematic. */
    private boolean copyWanted;
    /** Own changes that have not been sent, and those that the server has not confirmed yet. */
    private final LongSet unsent = new LongLinkedOpenHashSet();
    private final Set<UUID> unsentEntities = new LinkedHashSet<>();
    private final Deque<Part> unconfirmed = new ArrayDeque<>();

    /** What one message is about: places and numbers of entities. */
    private record Part(LongSet places, Set<UUID> entities) {}

    private int sinceSent;
    private boolean swung, introduce;
    /** Nobody may build at the moment, for example because the time of a contest is up. */
    private boolean locked;
    private final Pings pings = new Pings();
    private long pingedAt = System.nanoTime() - PING_NANOS;
    private Presence last;
    /** Where the player has just pointed, until it is sent. */
    private BlockPos pinged;

    private Room() {}

    // ---- Coming and going ------------------------------------------------------------------------------------

    /** The room of the player, or null. */
    public static Room current() { return current; }

    /** Why the player could not enter the room with this code, which is null for a public room. */
    public record Failure(String code, Text reason) {}

    /** The last attempt to enter a room that did not work, once. */
    public static Failure takeFailure() {
        Failure taken = failure;
        failure = null;
        return taken;
    }

    /** What the player may do in the schematic. Everything while there is no room. */
    public static boolean mayBuild() { return current == null || current.role().mayBuild() && !current.locked; }

    /**
     * Opens a room for the schematic in which the player is.
     *
     * @param file where the schematic is stored, or null
     */
    public static void open(SchematicEditor editor, String title, String file) {
        if (current != null) return;
        current = new Room();
        current.title = title;
        current.file = file;
        current.share(editor);
        current.connect();
    }

    /**
     * Enters the room of somebody else.
     *
     * @param code   its code, or the {@link PublicRooms.Entry#door()} of a public room
     * @param opener opens the schematic with its name and brings the player into it. May return null when that is impossible.
     */
    public static void join(String code, BiFunction<SchematicDocument, String, SchematicEditor> opener) {
        if (current != null) return;
        failure = null;
        current = new Room();
        if (code.startsWith(PublicRooms.DOOR)) current.pass = code.substring(PublicRooms.DOOR.length());
        else current.code = normalize(code);
        current.opener = opener;
        current.connect();
    }

    /** Players may type a code in any form. */
    public static String normalize(String code) { return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT); }
    public static boolean isCode(String code) { return normalize(code).matches("[A-HJ-NP-Z2-9]{6}"); }

    /** Leaves the room. The schematic with everything that was built stays open. */
    public static void leave() {
        if (current == null) return;
        current.sendRest();
        current.end(null);
    }

    /** True from the moment the player has entered a code until the schematic is there. */
    public static boolean isJoining() { return current != null && current.editor == null; }

    /** Leaves unless the player has already seen the schematic. */
    public static void cancelJoining() {
        if (isJoining()) leave();
    }

    private void share(SchematicEditor editor) {
        this.editor = editor;
        editor.share((places, entities) -> {
            unsent.addAll(places);
            unsentEntities.addAll(entities);
        });
    }

    private boolean hasUnsent() { return !unsent.isEmpty() || !unsentEntities.isEmpty(); }

    private void forgetUnsent() {
        unsent.clear();
        unsentEntities.clear();
    }

    /** What was on its way when the connection broke has to be sent again. */
    private void takeBackUnconfirmed() {
        for (Part part : unconfirmed) {
            unsent.addAll(part.places());
            unsentEntities.addAll(part.entities());
        }
        unconfirmed.clear();
    }

    /** @param reason part of a translation key, or null when the player wanted it */
    private void end(String reason) { endWith(reason == null ? null : Text.translatable("opmatica.ui.together.ended." + reason)); }

    private void endWith(Text reason) {
        if (state == State.ENDED) return;
        state = State.ENDED;
        connection++;
        if (socket != null) socket.close();
        if (editor != null) editor.share(null);
        avatars.clear();
        if (current == this) current = null;
        if (reason == null) return;
        if (editor == null) failure = new Failure(hasCode() ? code : null, reason);
        else if (client.player != null) client.player.sendMessage(reason, false);
    }

    // ---- Connection ------------------------------------------------------------------------------------------

    private void connect() {
        int number = ++connection;
        OPMaticaClient.getNetworkExecutor().execute(() -> {
            String token = MarketAuth.requireSessionToken(client);
            if (token == null) {
                String error = MarketAuth.getLastError();
                client.execute(() -> {
                    if (number == connection) refused(error == null ? Text.translatable("opmatica.ui.together.ended.sign_in") : Text.literal(error), true);
                });
                return;
            }
            try {
                RoomSocket.open(address(), token, new RoomSocket.Receiver() {
                    @Override public void received(Wire.Message message) {
                        client.execute(() -> {
                            if (number == connection) accept(message);
                        });
                    }

                    @Override public void closed(int code) {
                        client.execute(() -> {
                            if (number == connection) lost(code);
                        });
                    }
                }).whenComplete((opened, failure) -> client.execute(() -> {
                    if (number != connection) {
                        if (opened != null) opened.close();
                    } else if (failure != null) refused(failure, token);
                    else {
                        socket = opened;
                        opened.send(Wire.HELLO);
                    }
                }));
            } catch (IOException | RuntimeException e) {
                client.execute(() -> {
                    if (number == connection) refused(e, token);
                });
            }
        });
    }

    private URI address() {
        String base = ConfigManager.getConfig().together.apiBase.replaceFirst("^http", "ws") + (hasCode() || pass == null ? "/rooms" : "/public");
        String mod = FabricLoader.getInstance().getModContainer("opmatica").orElseThrow().getMetadata().getVersion().getFriendlyString();
        String version = "?v=" + Wire.VERSION + "-" + dataVersion() + "&f=" + Wire.FEATURES + "&m=" + URLEncoder.encode(mod, StandardCharsets.UTF_8);
        String door = hasCode() ? code : pass;
        return URI.create(base + (door == null ? "" : "/" + door) + version);
    }

    /** Only guests of a public room have none. */
    public boolean hasCode() { return code != null && !code.isEmpty(); }

    private static int dataVersion() { return SharedConstants.getGameVersion().dataVersion().id(); }

    /** What exactly does not match. The room says its own version in the same form as the player. */
    private static String versionProblem(WebSocketHandshakeException refusal) {
        String[] room = refusal.getResponse().headers().firstValue("X-Room-Version").orElse("").split("-");
        if (room.length != 2 || !room[0].matches("\\d{1,4}") || !room[1].matches("\\d{1,6}")) return "version";
        int messages = Integer.parseInt(room[0]);
        if (messages != Wire.VERSION) return messages > Wire.VERSION ? "version_too_old" : "version_too_new";
        return Integer.parseInt(room[1]) == dataVersion() ? "version" : "version_game";
    }

    private void refused(Throwable failure, String token) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        int status = cause instanceof WebSocketHandshakeException handshake ? handshake.getResponse().statusCode() : 0;
        if (status == 401 && !signedInAgain) {
            signedInAgain = true;
            MarketAuth.expireSession(token);
            connect();
            return;
        }
        String reason = switch (status) {
            case 401 -> "sign_in";
            case 403 -> "kicked";
            case 404 -> hasCode() ? "not_found" : "not_public";
            case 412 -> "too_many_rooms";
            case 423 -> "full";
            case 426 -> versionProblem((WebSocketHandshakeException) cause);
            case 429 -> "too_many";
            default -> "unavailable";
        };
        if ((status == 403 || status == 404) && hasCode()) KnownRooms.forget(code);
        if (status == 0) LOGGER.warn("The room could not be reached: {}", cause.toString());
        refused(Text.translatable("opmatica.ui.together.ended." + reason), status == 0 || status >= 500 || status == 429);
    }

    private void refused(Text reason, boolean temporary) {
        // Only somebody who was already inside waits for better times.
        if (!temporary || state != State.RECONNECTING || !retry()) endWith(reason);
    }

    private void lost(int why) {
        socket = null;
        // What was still on its way belongs to the old connection.
        connection++;
        delivery++;
        newest = null;
        if (why == KICKED) forgetAndEnd("kicked");
        else if (why == DELETED) forgetAndEnd("deleted");
        else if (why == REPLACED) end("replaced");
        else if (editor == null) end(why == GONE ? "gone" : "not_arrived");
        else {
            if (state == State.ACTIVE) {
                if (System.nanoTime() - activeSince > STABLE_NANOS) attempts = 0;
                tell(Text.translatable("opmatica.ui.together.reconnecting"));
            }
            state = State.RECONNECTING;
            reconnecting = true;
            if (!retry()) end("lost");
        }
    }

    private void forgetAndEnd(String reason) {
        if (hasCode()) KnownRooms.forget(code);
        end(reason);
    }

    private boolean retry() {
        if (attempts >= RETRY_SECONDS.length || !hasCode() && pass == null) return false;
        int number = connection;
        signedInAgain = false;
        OPMaticaClient.getNetworkExecutor().schedule(() -> client.execute(() -> {
            if (number == connection && state == State.RECONNECTING) connect();
        }), RETRY_SECONDS[attempts++], TimeUnit.SECONDS);
        return true;
    }

    // ---- What the room says ----------------------------------------------------------------------------------

    private void accept(Wire.Message message) {
        switch (message) {
            case Wire.RoomState room -> accept(room);
            case Wire.SendSchematic ignored -> copyWanted = true;
            case Wire.SchematicPiece piece -> accept(piece);
            // They need the world of the schematic.
            case Wire.Update update -> inbox.add(update);
            case Wire.Use use -> inbox.add(use);
            case Wire.Ack ack -> inbox.add(ack);
        }
    }

    private void accept(Wire.RoomState room) {
        Role before = role();
        boolean known = state == State.ACTIVE;
        if (known) announceChanges(room.members());
        // Strangers see the others from now on.
        if (known && open != null && room.open() != null && !open.equals(room.open())) tell(Text.translatable("opmatica.ui.together.now." + (room.open() ? "public" : "private")));
        open = room.open();
        boolean told = known && !hasCode() && !room.code().isEmpty();
        code = room.code();
        you = room.you();
        host = room.host();
        members = room.members();
        if (known) compareVersions();
        newcomers = room.newcomers();
        removed = room.removed();
        if (told) remember();
        // Whoever is new does not know anything about the others yet.
        introduce = true;
        if (known && role() != before) tell(Text.translatable("opmatica.ui.together.now." + role().name().toLowerCase(Locale.ROOT)));
        if (!room.ready()) {
            // Also when the player was a builder until now and has done something that nobody else will get.
            state = State.WAITING;
            waitingSince = System.nanoTime();
            delivery++;
            // The schematic contains all of it.
            inbox.clear();
            pieces = null;
            newest = null;
        } else if (state == State.CONNECTING || state == State.RECONNECTING) {
            // The server has no schematic yet. What was on its way when the connection broke may have got lost.
            inbox.removeIf(Wire.Ack.class::isInstance);
            takeBackUnconfirmed();
            activate();
        }
    }

    private void activate() {
        state = State.ACTIVE;
        activeSince = System.nanoTime();
        newest = null;
        remember();
        if (reconnecting) tell(Text.translatable("opmatica.ui.together.reconnected"));
        compareVersions();
        reconnecting = false;
    }

    private void remember() {
        String owner = members.stream().filter(member -> member.role() == Role.OWNER).map(Member::name).findFirst().orElse(null);
        if (hasCode()) KnownRooms.remember(code, title, owner, isOwner(), file);
    }

    private void announceChanges(List<Member> now) {
        for (Member member : now) {
            if (members.stream().noneMatch(known -> known.uuid().equals(member.uuid()))) tell(Text.translatable("opmatica.ui.together.joined", member.name()));
        }
        for (Member member : members) {
            if (now.stream().noneMatch(known -> known.uuid().equals(member.uuid()))) tell(Text.translatable("opmatica.ui.together.left", member.name()));
        }
    }

    /** Says once per player what does not work because of another version of the mod. */
    private void compareVersions() {
        for (Member member : members) {
            if (member.id() == you || client.player == null || !member.isOlder() && !member.isNewer() || !compared.add(member.uuid())) continue;
            client.player.sendMessage(Text.translatable("opmatica.ui.together." + (member.isOlder() ? "older" : "newer"), member.name()), false);
        }
    }

    private void tell(Text text) { client.inGameHud.setOverlayMessage(text, false); }

    private void accept(Wire.SchematicPiece piece) {
        if (state != State.WAITING) return;
        waitingSince = System.nanoTime();
        if (piece.first()) pieces = new ByteArrayOutputStream();
        if (pieces == null) return;
        pieces.writeBytes(piece.bytes());
        if (pieces.size() > MAX_SCHEMATIC_BYTES) {
            end("too_big");
            return;
        }
        if (!piece.last()) return;
        byte[] bytes = pieces.toByteArray();
        pieces = null;
        int number = connection, awaited = delivery;
        OPMaticaClient.getExecutor().execute(() -> {
            SchematicTransfer.Received received = null;
            try {
                received = SchematicTransfer.unpack(bytes);
            } catch (IOException | RuntimeException | StackOverflowError | OutOfMemoryError e) {
                LOGGER.warn("The schematic of the room could not be read", e);
            }
            SchematicTransfer.Received result = received;
            client.execute(() -> {
                if (number == connection && awaited == delivery) arrived(result);
            });
        });
    }

    private void arrived(SchematicTransfer.Received received) {
        if (received == null) {
            end("unreadable");
        } else if (editor != null) {
            // Is taken over in the next tick.
            newest = received.document();
        } else {
            title = received.title();
            SchematicEditor opened = opener.apply(received.document(), title);
            if (state == State.ENDED) return;
            if (opened == null) {
                end("not_possible");
                return;
            }
            share(opened);
            activate();
        }
    }

    // ---- Every tick ------------------------------------------------------------------------------------------

    /** Call it once per tick, wherever the player is. */
    public static void watch() {
        if (current == null || current.state != State.WAITING || System.nanoTime() - current.waitingSince <= SCHEMATIC_WAIT_NANOS) return;
        current.end(isJoining() ? "not_arrived" : "lost");
    }

    /** Call it once per tick while the player is in the world of the schematic. */
    public void tick(RoomSite site) {
        if (state == State.ENDED) return;
        if (newest != null) {
            takeOverNewest(site);
            if (state == State.ENDED) return;
        }
        if (state != State.WAITING) {
            List<Wire.Message> now = List.copyOf(inbox);
            inbox.clear();
            for (Wire.Message message : now) {
                handle(message, site);
                if (state == State.ENDED) return;
            }
        }
        avatars.keep(members, site);
        pings.tick(site);
        if (pinged != null) {
            if (state == State.ACTIVE && socket != null) socket.send(Wire.ping(presence(site), pinged));
            pinged = null;
            // Older mods have to see again what the player holds.
            introduce = true;
        }
        Presence ofHost = isHost() ? null : avatars.presence(host);
        site.setButtonsWork(ofHost != null && ofHost.has(Presence.LIVING));
        swung |= site.player().handSwinging && site.player().handSwingTicks <= 0;
        sinceSent++;
        if (state != State.ACTIVE || socket == null) return;
        if (!role().mayBuild()) forgetUnsent();
        if (members.size() < 2) {
            // Nobody looks, so it only has to be stored. Whoever comes in gets the rest at once.
            if (hasUnsent() && sinceSent >= (unsent.size() > Cells.MAX ? SEND_TICKS : ALONE_TICKS)) sendBlocks(null, false);
        } else if (sinceSent >= sendTicks()) {
            send(site);
        }
        // After the changes so far are on their way, because they are part of it.
        if (copyWanted) sendSchematic();
        copyWanted = false;
    }

    private int sendTicks() { return members.size() < CROWD ? SEND_TICKS : SEND_TICKS_IN_CROWD; }

    /** Where somebody is can wait longer than what they build. */
    private int moveTicks() { return 2 * sendTicks(); }

    private void handle(Wire.Message message, RoomSite site) {
        if (message instanceof Wire.Ack) {
            unconfirmed.pollFirst();
        } else if (message instanceof Wire.Use use) {
            if (isHost()) site.use(use.pos(), use.side(), use.spot());
        } else if (message instanceof Wire.Update update) {
            if (update.cells() != null && !takeOver(update.cells(), site)) {
                end("too_big");
                return;
            }
            if (update.from() == you) return;
            for (Member member : members) {
                if (member.id() != update.from()) continue;
                if (update.ping() != null) pings.add(member.id(), member.name(), update.ping());
                else avatars.update(member, update.presence(), update.swings(), site, moveTicks() + 1);
            }
        }
    }

    private boolean takeOver(Cells cells, RoomSite site) {
        cells.blocks().keySet().removeIf((long pos) -> {
            if (!unsent.contains(pos) && unconfirmed.stream().noneMatch(sent -> sent.places().contains(pos))) return false;
            cells.data().remove(BlockPos.fromLong(pos));
            return true;
        });
        return build(cells, site);
    }

    /** Returns false when the schematic would get too big. */
    private static boolean build(Cells cells, RoomSite site) {
        if (!cells.blocks().isEmpty() && !site.takeOver(cells.blocks(), cells.data())) return false;
        if (cells.hasEntities()) site.takeOver(cells.entities(), cells.gone());
        return true;
    }

    private static Presence presence(RoomSite site) {
        return Presence.of(site.player(), site.player().getEntityPos().subtract(site.anchor()), site.isLiving());
    }

    private void send(RoomSite site) {
        Presence now = presence(site);
        Presence news = introduce || !now.equals(last) ? now : null;
        boolean swings = swung;
        // Others see somebody move just as smoothly, only a little later. Most messages would be about that.
        if (!hasUnsent() && !swings && !introduce && sinceSent < moveTicks()) return;
        if (hasUnsent()) sendBlocks(news, swings);
        else if (news != null || swings) socket.send(Wire.update(news, swings, null));
        else return;
        last = now;
        introduce = swung = false;
        sinceSent = 0;
    }

    /** @param news for the first message, or null */
    private void sendBlocks(Presence news, boolean swings) {
        for (int i = 0; i < MESSAGES_AT_ONCE && hasUnsent(); i++) {
            Part part = takeUnsent();
            byte[] cells = pack(part);
            unconfirmed.addLast(part);
            socket.send(Wire.update(i == 0 ? news : null, i == 0 && swings, cells));
        }
        sinceSent = 0;
    }

    /** The server has to know everything before the player leaves. */
    private void sendRest() {
        if (state != State.ACTIVE || socket == null || !role().mayBuild()) return;
        while (hasUnsent()) socket.send(Wire.update(null, false, pack(takeUnsent())));
    }

    private Part takeUnsent() {
        LongSet places = new LongLinkedOpenHashSet();
        LongIterator all = unsent.iterator();
        while (places.size() < Cells.MAX && all.hasNext()) {
            places.add(all.nextLong());
            all.remove();
        }
        Part part = new Part(places, new LinkedHashSet<>());
        // The blocks to which they are fixed come first.
        if (unsent.isEmpty()) {
            part.entities().addAll(unsentEntities);
            unsentEntities.clear();
        }
        return part;
    }

    /** Puts what does not fit into one message back, so it is sent with the next one. */
    private byte[] pack(Part part) {
        try {
            while (true) {
                Cells cells = collect(part);
                byte[] bytes = cells.write();
                if (bytes.length <= MAX_CELL_BYTES) return bytes;
                LongSet places = part.places();
                if (!part.entities().isEmpty()) {
                    if (places.isEmpty() && part.entities().size() == 1) {
                        LOGGER.warn("The entity {} is too big for the others", part.entities());
                        return new Cells(cells.blocks(), Map.of()).write();
                    }
                    Iterator<UUID> all = part.entities().iterator();
                    for (int back = places.isEmpty() ? part.entities().size() / 2 : part.entities().size(); back > 0; back--) {
                        unsentEntities.add(all.next());
                        all.remove();
                    }
                    continue;
                }
                if (places.size() == 1) {
                    LOGGER.warn("The content of the block at {} is too big for the others", BlockPos.fromLong(places.iterator().nextLong()));
                    return new Cells(cells.blocks(), Map.of()).write();
                }
                LongIterator all = places.iterator();
                for (int back = places.size() / 2; back > 0; back--) {
                    unsent.add(all.nextLong());
                    all.remove();
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Writing to memory cannot fail", e);
        }
    }

    /** How everything in it is now. */
    private Cells collect(Part part) {
        SchematicDocument document = editor.document();
        BlockPos offset = document.offset();
        BlockGrid grid = document.grid();
        Function<BlockPos, BlockPos> inside = pos -> pos.subtract(offset);
        Cells cells = Cells.collect(part.places(), pos -> {
            BlockPos place = inside.apply(pos);
            return grid.get(place.getX(), place.getY(), place.getZ());
        }, pos -> document.blockEntities().get(inside.apply(pos)));
        if (part.entities().isEmpty()) return cells;
        Map<UUID, NbtCompound> known = EntityData.byNumber(document.entities());
        for (UUID number : part.entities()) {
            NbtCompound entity = known.get(number);
            if (entity == null) cells.gone().add(number);
            else cells.entities().add(EntityData.move(entity, offset));
        }
        return cells;
    }

    private void sendSchematic() {
        SchematicDocument now = editor.document();
        SchematicDocument copy = new SchematicDocument(now.grid().copy(), now.offset(), new HashMap<>(now.blockEntities()),
                List.copyOf(now.entities()), now.author(), now.description());
        RoomSocket target = socket;
        OPMaticaClient.getExecutor().execute(() -> {
            try {
                byte[] bytes = SchematicTransfer.pack(copy, title);
                if (bytes.length > MAX_SCHEMATIC_BYTES) client.execute(() -> tell(Text.translatable("opmatica.ui.together.too_big_to_send")));
                else Wire.schematic(bytes).forEach(target::send);
            } catch (IOException | RuntimeException e) {
                LOGGER.error("The schematic could not be sent", e);
            }
        });
    }

    /** Everything as the others have it, except for what the player has built since the connection was lost. */
    private void takeOverNewest(RoomSite site) {
        takeBackUnconfirmed();
        if (!role().mayBuild()) forgetUnsent();
        Cells own = collect(new Part(unsent, unsentEntities)), others = differences(newest, editor.document());
        if (!build(others, site) || !build(own, site)) {
            end("too_big");
            return;
        }
        activate();
    }

    static Cells differences(SchematicDocument now, SchematicDocument before) {
        Cells cells = new Cells(new Long2ObjectOpenHashMap<>(), new HashMap<>());
        BlockPos offset = now.offset(), shift = before.offset().subtract(offset);
        now.grid().compare(before.grid(), shift.getX(), shift.getY(), shift.getZ(), (x, y, z, block) ->
                cells.blocks().put(new BlockPos(x, y, z).add(offset).asLong(), block == null ? Blocks.AIR.getDefaultState() : block));
        now.blockEntities().forEach((pos, data) -> {
            NbtCompound old = before.blockEntities().get(pos.subtract(shift));
            if (old == null || !data.equals(SchematicTransfer.withoutPlace(old))) add(cells, now, pos);
        });
        before.blockEntities().keySet().forEach(pos -> {
            if (!now.blockEntities().containsKey(pos.add(shift))) add(cells, now, pos.add(shift));
        });
        // A block that only looks different keeps its content.
        cells.blocks().keySet().forEach((long packed) -> {
            BlockPos pos = BlockPos.fromLong(packed);
            NbtCompound data = now.blockEntities().get(pos.subtract(offset));
            if (data != null) cells.data().put(pos, data);
        });
        Map<UUID, NbtCompound> entities = EntityData.byNumber(now.entities()), old = EntityData.byNumber(before.entities());
        entities.forEach((number, entity) -> {
            if (!old.containsKey(number)) cells.entities().add(EntityData.move(entity, offset));
        });
        old.keySet().stream().filter(number -> !entities.containsKey(number)).forEach(cells.gone()::add);
        return cells;
    }

    private static void add(Cells cells, SchematicDocument document, BlockPos pos) {
        BlockState state = document.grid().get(pos.getX(), pos.getY(), pos.getZ());
        cells.blocks().put(pos.add(document.offset()).asLong(), state == null ? Blocks.AIR.getDefaultState() : state);
    }

    // ---- For the interface -----------------------------------------------------------------------------------

    public State state() { return state; }
    /** What the others have to enter, or null until the room is open. See {@link #hasCode}. */
    public String code() { return code; }
    /** True for the one whose world lives. The others see what happens there. */
    public boolean isHost() { return members.isEmpty() || you == host; }
    public UUID ownId() { return members.stream().filter(member -> member.id() == you).map(Member::uuid).findFirst().orElse(null); }
    public void setLocked(boolean locked) { this.locked = locked; }

    /**
     * Shows a place to everybody in the room for a few seconds.
     *
     * @param pos relative to the origin of a placement
     */
    public void ping(BlockPos pos) {
        if (state != State.ACTIVE || System.nanoTime() - pingedAt < PING_NANOS) return;
        pingedAt = System.nanoTime();
        pinged = pos;
        pings.add(you, client.getSession().getUsername(), pos);
    }

    public boolean isOwner() { return role() == Role.OWNER; }
    /** Whether everybody can come in as a guest. Null when the server does not offer that. */
    public Boolean open() { return open; }
    /** What everybody is who comes for the first time. */
    public Role newcomers() { return newcomers; }

    /** What the player may do. Until the room is open, it can only be the own one. */
    public Role role() { return members.stream().filter(member -> member.id() == you).map(Member::role).findFirst().orElse(Role.OWNER); }

    /** The file of the own schematic from which the room was opened, or null. */
    public String file() {
        KnownRoom known = KnownRooms.of(code);
        return file != null ? file : known == null || !isOwner() ? null : known.file;
    }

    /** Numbers the members from 1 on. */
    public int you() { return you; }

    /** One player for the list in the menu. {@code place} is null when nobody knows where they are. */
    public record Player(int id, UUID uuid, String name, boolean you, Role role, Vec3d place, Version version) {}
    /** How the mod of a player compares to the own one, as far as that matters. */
    public enum Version { SAME, OLDER, NEWER }
    /** Somebody who cannot come back. */
    public record Removed(UUID uuid, String name) {}

    public List<Player> players() {
        return members.stream().map(member -> {
            Presence presence = avatars.presence(member.id());
            return new Player(member.id(), member.uuid(), member.name(), member.id() == you, member.role(), presence == null ? null : presence.position(),
                    member.isOlder() ? Version.OLDER : member.isNewer() ? Version.NEWER : Version.SAME);
        }).toList();
    }

    /** Who does not see pasted entities, separated by commas. Empty when everybody does. */
    public String withoutEntities() { return without(1); }
    /** Who does not know building contests, in the same form. */
    public String withoutContests() { return without(2); }

    private String without(int feature) {
        return members.stream().filter(member -> member.features() >= 0 && member.features() < feature).map(Member::name).collect(Collectors.joining(", "));
    }

    public List<Removed> removed() { return removed.stream().map(account -> new Removed(account.uuid(), account.name())).toList(); }

    /**
     * Lets the host use a door, a lever or a button, because the player may not change anything.
     *
     * @param pos  relative to the origin of a placement
     * @param spot relative to {@code pos}
     */
    public void use(BlockPos pos, Direction side, Vec3d spot) {
        if (state == State.ACTIVE && socket != null) socket.send(Wire.use(pos, side, spot));
    }

    // Only the owner can do the following.

    public void setRole(UUID player, Role role) { order(Wire.role(player, role)); }
    public void setNewcomers(Role role) { order(Wire.newcomers(role)); }
    /** Puts the room into the list for everybody, or makes it private again. */
    public void setOpen(boolean open) { order(Wire.open(open ? title : null)); }
    /** Removes somebody, who cannot come back until {@link #letBack}. */
    public void remove(UUID player) { order(Wire.remove(player)); }
    public void letBack(UUID player) { order(Wire.letBack(player)); }

    private void order(String message) {
        if (state == State.ACTIVE && isOwner() && socket != null) socket.send(message);
    }
}
