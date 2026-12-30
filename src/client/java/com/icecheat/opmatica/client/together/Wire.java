package com.icecheat.opmatica.client.together;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The messages between the mod and a room. The server has the same numbers in opmatica-build-rooms/src/protocol.ts. */
final class Wire {
    /** Raise it when older versions of the mod cannot understand the messages any more. */
    static final int VERSION = 2;
    /**
     * What this mod understands, although older ones can be in the same room and only leave it out. Raise it with every such
     * addition. 0 is every mod before 2.0.0-beta.21, 1 has entities that were pasted or removed,
     * 2 has pings and building contests.
     */
    static final int FEATURES = 2;

    record Account(UUID uuid, String name) {}
    /**
     * The first message. The server sends the schematic only after it, because Java's WebSocket loses a part of what comes
     * right behind the answer that opens the connection.
     */
    static final String HELLO = "hello";

    /**
     * Everybody in the room.
     *
     * @param features what their mod understands, or -1 when the server does not say it
     * @param mod      the version of their mod, may be empty
     */
    record Member(int id, UUID uuid, String name, Role role, int features, String mod) {
        boolean isOlder() { return features >= 0 && features < FEATURES; }
        boolean isNewer() { return features > FEATURES; }
    }

    sealed interface Message {}
    /**
     * @param host    whose world lives, or 0
     * @param ready   false when the schematic comes now
     * @param removed only the owner hears that
     * @param open    whether everybody may come in as a guest. Null when the server does not know that yet
     * @param code    empty for guests who have come in without it
     */
    record RoomState(String code, int you, int host, boolean ready, List<Member> members, Role newcomers, List<Account> removed, Boolean open) implements Message {}
    record SendSchematic() implements Message {}
    /** @param presence null when the player has not moved, {@code cells} is null when nothing was built */
    record Update(int from, boolean swings, Presence presence, Cells cells, BlockPos ping) implements Message {}
    record Ack() implements Message {}
    /** A guest uses a block. Positions are relative to the origin of a placement, {@code spot} is relative to the block. */
    record Use(BlockPos pos, Direction side, Vec3d spot) implements Message {}
    record SchematicPiece(boolean first, boolean last, byte[] bytes) implements Message {}

    private static final byte UPDATE = 1, ACK = 2, SCHEMATIC = 3, USE = 4;
    /** The server knows all of them except for the swinging arm. */
    private static final int HAS_BLOCKS = 1, HAS_PRESENCE = 2, SWINGS = 4, PING = 8, FIRST_PIECE = 1, LAST_PIECE = 2;
    private static final int HEAD = 3, USE_BYTES = 21, PING_BYTES = 12;
    static final int PIECE_BYTES = 256 * 1024;

    static byte[] update(Presence presence, boolean swings, byte[] cells) {
        byte[] place = presence == null ? new byte[0] : presence.write();
        int flags = (cells != null ? HAS_BLOCKS : 0) | (presence != null ? HAS_PRESENCE : 0) | (swings ? SWINGS : 0);
        ByteBuffer message = head(UPDATE, flags, place.length + (cells == null ? 0 : cells.length)).put(place);
        if (cells != null) message.put(cells);
        return message.array();
    }

    /**
     * Shows a place to the others. The server only passes on what looks like the place of a player, so the ping is where
     * the name of the held item would be. Older mods then see an empty hand until the next message.
     */
    static byte[] ping(Presence presence, BlockPos pos) {
        byte[] place = presence.write();
        return head(UPDATE, HAS_PRESENCE | PING, Presence.BYTES + PING_BYTES).put(place, 0, Presence.BYTES - 2).putShort((short) PING_BYTES)
                .putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ()).array();
    }

    static List<byte[]> schematic(byte[] bytes) {
        List<byte[]> pieces = new ArrayList<>();
        for (int from = 0; from < bytes.length; from += PIECE_BYTES) {
            int length = Math.min(PIECE_BYTES, bytes.length - from);
            int flags = (from == 0 ? FIRST_PIECE : 0) | (from + length == bytes.length ? LAST_PIECE : 0);
            pieces.add(head(SCHEMATIC, flags, length).put(bytes, from, length).array());
        }
        return pieces;
    }

    static byte[] use(BlockPos pos, Direction side, Vec3d spot) {
        return head(USE, 0, USE_BYTES).putLong(pos.asLong()).put((byte) side.getIndex())
                .putFloat((float) spot.x).putFloat((float) spot.y).putFloat((float) spot.z).array();
    }

    // What only the owner can say.
    static String role(UUID player, Role role) { return order("role", player, role); }
    static String newcomers(Role role) { return order("newcomers", null, role); }
    static String remove(UUID player) { return order("remove", player, null); }
    static String letBack(UUID player) { return order("let_back", player, null); }

    /** @param title what everybody reads in the list, or null to make the room private */
    static String open(String title) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "public");
        if (title != null) json.addProperty("title", title);
        return json.toString();
    }

    private static String order(String type, UUID player, Role role) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        if (player != null) json.addProperty("uuid", player.toString());
        if (role != null) json.addProperty("role", role.name().toLowerCase(Locale.ROOT));
        return json.toString();
    }

    /** The room fills in who has sent it. */
    private static ByteBuffer head(byte kind, int flags, int length) {
        return ByteBuffer.allocate(HEAD + length).put(kind).put((byte) 0).put((byte) flags);
    }

    /** Returns null for a message of a newer server. */
    static Message read(String text) throws IOException {
        try {
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            switch (json.get("type").getAsString()) {
                case "room" -> {
                    List<Member> members = new ArrayList<>();
                    for (JsonElement element : json.getAsJsonArray("members")) {
                        JsonObject member = element.getAsJsonObject();
                        members.add(new Member(member.get("id").getAsInt(), UUID.fromString(member.get("uuid").getAsString()),
                                member.get("name").getAsString(), Role.read(member.get("role")),
                                member.has("features") ? member.get("features").getAsInt() : -1, member.has("mod") ? member.get("mod").getAsString() : ""));
                    }
                    List<Account> removed = new ArrayList<>();
                    if (json.has("removed")) for (JsonElement element : json.getAsJsonArray("removed")) {
                        JsonObject account = element.getAsJsonObject();
                        removed.add(new Account(UUID.fromString(account.get("uuid").getAsString()), account.get("name").getAsString()));
                    }
                    return new RoomState(json.get("code").getAsString(), json.get("you").getAsInt(), json.get("host").getAsInt(),
                            json.get("ready").getAsBoolean(), List.copyOf(members), Role.read(json.get("newcomers")), List.copyOf(removed),
                            json.has("public") ? json.get("public").getAsBoolean() : null);
                }
                case "send_schematic" -> { return new SendSchematic(); }
                default -> { return null; }
            }
        } catch (RuntimeException e) {
            throw new IOException("Unreadable message", e);
        }
    }

    /** Returns null for a message of a newer server. */
    static Message read(byte[] bytes) throws IOException {
        if (bytes.length < 2) throw new IOException("Empty message");
        if (bytes[0] == ACK) return new Ack();
        if (bytes[0] != UPDATE && bytes[0] != SCHEMATIC && bytes[0] != USE) return null;
        if (bytes.length < HEAD) throw new IOException("Incomplete message");
        int flags = bytes[2];
        if (bytes[0] == SCHEMATIC) {
            return new SchematicPiece((flags & FIRST_PIECE) != 0, (flags & LAST_PIECE) != 0, Arrays.copyOfRange(bytes, HEAD, bytes.length));
        }
        ByteBuffer rest = ByteBuffer.wrap(bytes, HEAD, bytes.length - HEAD);
        if (bytes[0] == USE) {
            if (rest.remaining() < USE_BYTES) throw new IOException("Incomplete message");
            BlockPos pos = BlockPos.fromLong(rest.getLong());
            Direction side = Direction.byIndex(rest.get());
            return new Use(pos, side, new Vec3d(rest.getFloat(), rest.getFloat(), rest.getFloat()));
        }
        if ((flags & PING) != 0) {
            if (rest.remaining() < Presence.BYTES + PING_BYTES) throw new IOException("Incomplete message");
            rest.position(rest.position() + Presence.BYTES);
            return new Update(bytes[1] & 0xFF, false, null, null, new BlockPos(rest.getInt(), rest.getInt(), rest.getInt()));
        }
        Presence presence = (flags & HAS_PRESENCE) != 0 ? Presence.read(rest) : null;
        Cells cells = (flags & HAS_BLOCKS) != 0 ? Cells.read(bytes, rest.position()) : null;
        return new Update(bytes[1] & 0xFF, (flags & SWINGS) != 0, presence, cells, null);
    }

    private Wire() {}
}
