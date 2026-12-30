package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A building contest in a room. Every builder gets a field of their own, and when the time is up nobody can build any
 * more until the owner ends the contest. All of it is stored in the signs above the fields, which are floating texts of
 * the schematic, so everybody gets it like everything else that is built. Main thread only.
 */
public final class Contest {
    public static final int MAX_MINUTES = 180;
    public static final int[] SIZES = {16, 24, 32, 48};
    /** What the field of nobody is, so nothing can be changed. */
    private static final BlockBox NOTHING = new BlockBox(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    private static final int GAP = 6, IN_A_ROW = 4, HEIGHT = 64;
    private static final long MINUTE = 60_000;
    private static final String OWN = "opmatica_contest";
    private static final Block[] BORDERS = {Blocks.YELLOW_CONCRETE, Blocks.LIGHT_BLUE_CONCRETE, Blocks.PINK_CONCRETE, Blocks.LIME_CONCRETE,
            Blocks.PURPLE_CONCRETE, Blocks.ORANGE_CONCRETE, Blocks.CYAN_CONCRETE, Blocks.RED_CONCRETE};

    /** @param box relative to the origin of a placement */
    private record Field(UUID owner, BlockBox box, NbtCompound entity) {}

    /** @param end in milliseconds since 1970 on the computer of the owner */
    private record Plan(String id, long end, int minutes, List<Field> fields) {}

    private static SchematicEditor editor;
    private static int revision;
    /** What is stored in the schematic, or null. */
    private static Plan plan;
    /** When it ends on this computer. */
    private static long end;
    private static boolean told;

    public static boolean isRunning() { return plan != null; }

    /** How many seconds are left, or -1 without a contest. */
    public static int secondsLeft() { return plan == null ? -1 : (int) Math.max(0, Math.ceilDiv(end - System.currentTimeMillis(), 1000)); }

    /** Whether the player has a field in it. */
    public static boolean takesPart() { return field() != null; }

    private static Field field() {
        UUID you = Room.current() == null ? null : Room.current().ownId();
        return plan == null ? null : plan.fields().stream().filter(field -> field.owner().equals(you)).findFirst().orElse(null);
    }

    /** Call it once per tick during a visit. */
    static void tick(SchematicSession session) {
        Room room = Room.current();
        if (room == null) {
            forget();
            return;
        }
        SchematicEditor now = session.editor();
        // Whoever comes later has to trust the clock of the owner. The others count from the moment when it began.
        boolean watched = now == editor;
        if (!watched) forget();
        if (!watched || now.revision() != revision) {
            editor = now;
            revision = now.revision();
            follow(read(now), watched, session);
        }
        if (plan == null) return;
        Field field = field();
        boolean over = System.currentTimeMillis() >= end;
        room.setLocked(over || field == null);
        now.limit(over || field == null ? NOTHING : field.box());
        if (!over || told) return;
        told = true;
        show("over", "over_text", SoundEvents.UI_TOAST_CHALLENGE_COMPLETE);
    }

    private static void follow(Plan found, boolean watched, SchematicSession session) {
        Plan before = plan;
        plan = found;
        if (found == null) {
            if (before == null) return;
            release();
            MinecraftClient.getInstance().inGameHud.setOverlayMessage(Text.translatable("opmatica.ui.contest.ended"), false);
            return;
        }
        if (before != null && before.id().equals(found.id())) return;
        long now = System.currentTimeMillis(), length = found.minutes() * MINUTE;
        end = watched ? now + length : Math.min(found.end(), now + length);
        told = false;
        // Undoing could otherwise change something outside of the field.
        editor.forgetSteps();
        if (!watched) return;
        Field field = field();
        if (field != null) {
            BlockBox box = field.box();
            session.visit(new Vec3d((box.getMinX() + box.getMaxX() + 1) / 2.0, box.getMinY() + 1, (box.getMinZ() + box.getMaxZ() + 1) / 2.0));
        }
        show("begins", field == null ? "begins_guest" : "begins_text", SoundEvents.ENTITY_PLAYER_LEVELUP);
    }

    private static void show(String title, String text, SoundEvent sound) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.inGameHud.setTitleTicks(5, 60, 15);
        client.inGameHud.setSubtitle(Text.translatable("opmatica.ui.contest." + text));
        client.inGameHud.setTitle(Text.translatable("opmatica.ui.contest." + title));
        client.getSoundManager().play(PositionedSoundInstance.ui(sound, 1));
    }

    private static void release() {
        editor.limit(null);
        editor.forgetSteps();
        if (Room.current() != null) Room.current().setLocked(false);
    }

    /** The schematic must not stay in memory after the visit. */
    static void forget() {
        if (plan != null) release();
        plan = null;
        editor = null;
    }

    private static Plan read(SchematicEditor editor) {
        Plan found = null;
        for (NbtCompound entity : editor.document().entities()) {
            NbtCompound own = entity.getCompoundOrEmpty(Marks.DATA).getCompoundOrEmpty(OWN);
            int[] box = own.getIntArray("box").orElse(new int[0]);
            UUID owner = own.get("owner", Uuids.INT_STREAM_CODEC).orElse(null);
            if (box.length != 6 || owner == null) continue;
            String id = own.getString("id", "");
            // Two of them could only be there after somebody has pasted an old one.
            if (found != null && !found.id().equals(id)) continue;
            if (found == null) found = new Plan(id, own.getLong("end", 0), Math.clamp(own.getInt("minutes", 1), 1, MAX_MINUTES), new ArrayList<>());
            found.fields().add(new Field(owner, new BlockBox(box[0], box[1], box[2], box[3], box[4], box[5]), entity));
        }
        return found;
    }

    /** Lays out a field for every builder and starts the time. Returns false when the schematic would get too big. */
    public static boolean start(int minutes, int size) {
        CreativeMode mode = CreativeMode.active();
        Room room = Room.current();
        if (mode == null || room == null || !room.isOwner() || isRunning()) return true;
        SchematicSession session = mode.session();
        session.flush();
        BlockGrid grid = session.editor().grid();
        BlockPos offset = session.editor().document().offset();
        List<Room.Player> builders = room.players().stream().filter(player -> player.role().mayBuild()).toList();
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        List<NbtCompound> signs = new ArrayList<>();
        String id = UUID.randomUUID().toString();
        long end = System.currentTimeMillis() + minutes * MINUTE;
        for (int i = 0; i < builders.size(); i++) {
            int x0 = grid.width + GAP + i % IN_A_ROW * (size + GAP), z0 = GAP + i / IN_A_ROW * (size + GAP);
            BlockState floor = Blocks.WHITE_CONCRETE.getDefaultState(), border = BORDERS[i % BORDERS.length].getDefaultState();
            for (int x = -1; x <= size; x++) {
                for (int z = -1; z <= size; z++) {
                    boolean outside = x < 0 || z < 0 || x == size || z == size;
                    blocks.put(BlockPos.asLong(x0 + x, 0, z0 + z), outside ? border : floor);
                }
            }
            Room.Player player = builders.get(i);
            NbtCompound own = new NbtCompound(), data = new NbtCompound();
            own.putString("id", id);
            own.putLong("end", end);
            own.putInt("minutes", minutes);
            own.put("owner", Uuids.INT_STREAM_CODEC, player.uuid());
            BlockPos first = new BlockPos(x0, 0, z0).add(offset), last = first.add(size - 1, HEIGHT - 1, size - 1);
            own.putIntArray("box", new int[]{first.getX(), first.getY(), first.getZ(), last.getX(), last.getY(), last.getZ()});
            data.put(OWN, own);
            NbtCompound sign = Marks.entity(Marks.Kind.PLACE, player.name(), "", new Vec3d(x0 + size / 2.0, 3, z0 - 1.5));
            sign.put(Marks.DATA, data);
            sign.put("transformation", AffineTransformation.ANY_CODEC, new AffineTransformation(null, null, new Vector3f(5), null));
            signs.add(sign);
        }
        return session.build(blocks, Map.of(), signs);
    }

    /** Lets everybody build again. What was built stays. */
    public static void end() {
        CreativeMode mode = CreativeMode.active();
        if (mode == null || plan == null || Room.current() == null || !Room.current().isOwner()) return;
        for (Field field : plan.fields()) mode.session().replaceSaved(field.entity(), null);
    }

    private Contest() {}
}
