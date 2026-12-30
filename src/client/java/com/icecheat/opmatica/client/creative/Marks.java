package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.editor.SchematicEditor;
import com.icecheat.opmatica.client.library.EntityData;
import com.icecheat.opmatica.client.together.Room;
import com.icecheat.opmatica.client.view3d.BlockGrid;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.text.Text;
import net.minecraft.util.Uuids;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Notes and places in the schematic. They are floating texts of Minecraft with some data of their own, so they are saved
 * with the schematic, can be undone, and everybody in a room sees them. Main thread only.
 */
public final class Marks {
    public enum Kind { NOTE, PLACE }

    /** @param view where the player gets to: in front of a note, or where they stood when they named a place. Relative to the first block of the schematic */
    public record Mark(Kind kind, String text, String author, Vec3d view, float yaw, float pitch, NbtCompound entity) {}

    public static final int MAX_TEXT = 200;
    static final String DATA = "data";
    private static final String OWN = "opmatica_mark";
    private static final double REACH = 96, AHEAD = 3, GAP = 0.4, EYES = 1.62;
    private static final int BACKGROUND = 0xC0302A10;

    // The marks as they were at the last call.
    private static List<Mark> marks = List.of();
    private static SchematicEditor editor;
    private static int revision;

    /** All marks of the schematic in which the player is. */
    public static List<Mark> all() {
        CreativeMode mode = CreativeMode.active();
        if (mode == null) {
            forget();
            return marks;
        }
        SchematicEditor now = mode.session().editor();
        if (now == editor && now.revision() == revision) return marks;
        editor = now;
        revision = now.revision();
        List<Mark> found = new ArrayList<>();
        for (NbtCompound entity : now.document().entities()) {
            NbtCompound own = entity.getCompoundOrEmpty(DATA).getCompoundOrEmpty(OWN);
            NbtList view = own.getListOrEmpty("view"), pos = entity.getListOrEmpty("Pos");
            if (view.size() != 5 || pos.size() != 3) continue;
            Kind kind = "place".equals(own.getString("kind", "")) ? Kind.PLACE : Kind.NOTE;
            Vec3d away = new Vec3d(view.getDouble(0, 0), view.getDouble(1, 0), view.getDouble(2, 0));
            float yaw = (float) view.getDouble(3, 0), pitch = (float) view.getDouble(4, 0);
            // A note can be far from where it was written.
            Vec3d eyes = away.add(0, EYES, 0);
            double distance = eyes.length();
            if (kind == Kind.NOTE && distance > AHEAD) {
                away = eyes.multiply(AHEAD / distance).subtract(0, EYES, 0);
                yaw = (float) Math.toDegrees(Math.atan2(eyes.x, -eyes.z));
                pitch = (float) Math.toDegrees(Math.asin(eyes.y / distance));
            }
            found.add(new Mark(kind, own.getString("text", ""), own.getString("author", ""),
                    away.add(pos.getDouble(0, 0), pos.getDouble(1, 0), pos.getDouble(2, 0)), yaw, pitch, entity));
        }
        return marks = List.copyOf(found);
    }

    /** The schematic must not stay in memory after the visit. */
    static void forget() {
        marks = List.of();
        editor = null;
    }

    /** Puts a note at what the player looks at, or gives the place where they are a name. */
    public static void add(Kind kind, String text) {
        CreativeMode mode = CreativeMode.active();
        if (mode == null || !Room.mayBuild() || text.isBlank()) return;
        SchematicSession session = mode.session();
        session.flush();
        ClientPlayerEntity player = session.player;
        Vec3d origin = Vec3d.of(session.origin()), view = player.getEntityPos().subtract(origin);
        Vec3d wanted = (kind == Kind.PLACE ? player.getEyePos() : target(session)).subtract(origin);
        // Outside of the schematic it would have to grow.
        BlockGrid grid = session.editor().grid();
        Vec3d pos = new Vec3d(Math.clamp(wanted.x, 0.1, grid.width - 0.1), Math.clamp(wanted.y, 0.1, grid.height - 0.1), Math.clamp(wanted.z, 0.1, grid.length - 0.1));
        String author = MinecraftClient.getInstance().getSession().getUsername();
        NbtCompound entity = entity(kind, text.strip(), author, pos);
        NbtCompound own = new NbtCompound(), data = new NbtCompound();
        own.putString("kind", kind == Kind.PLACE ? "place" : "note");
        own.putString("text", text.strip());
        own.putString("author", author);
        own.put("view", doubles(view.x - pos.x, view.y - pos.y, view.z - pos.z, player.getYaw(), player.getPitch()));
        data.put(OWN, own);
        entity.put(DATA, data);
        session.build(new Long2ObjectOpenHashMap<>(), Map.of(), List.of(entity));
        String unaware = Room.current() == null ? "" : Room.current().withoutEntities();
        if (!unaware.isEmpty()) player.sendMessage(Text.translatable("opmatica.ui.marks.older", unaware), false);
    }

    static NbtCompound entity(Kind kind, String text, String author, Vec3d pos) {
        NbtCompound entity = new NbtCompound(), content = new NbtCompound(), light = new NbtCompound();
        entity.putString("id", "minecraft:text_display");
        entity.put(EntityData.NUMBER, Uuids.INT_STREAM_CODEC, UUID.randomUUID());
        entity.put("Pos", doubles(pos.x, pos.y, pos.z));
        content.putString("text", text);
        content.putString("color", kind == Kind.PLACE ? "aqua" : "yellow");
        if (kind == Kind.NOTE) {
            NbtCompound signed = new NbtCompound();
            signed.putString("text", "\n– " + author);
            signed.putString("color", "gray");
            NbtList extra = new NbtList();
            extra.add(signed);
            content.put("extra", extra);
        }
        entity.put("text", content);
        entity.put("billboard", NbtString.of("center"));
        // One should find a place from everywhere.
        entity.putBoolean("see_through", kind == Kind.PLACE);
        entity.putInt("background", kind == Kind.PLACE ? 0 : BACKGROUND);
        entity.putInt("line_width", 160);
        light.putInt("block", 15);
        light.putInt("sky", 15);
        entity.put("brightness", light);
        return entity;
    }

    private static NbtList doubles(double... values) {
        NbtList list = new NbtList();
        for (double value : values) list.add(NbtDouble.of(value));
        return list;
    }

    /** In front of the block at which the player looks, or a bit ahead when there is none. */
    private static Vec3d target(SchematicSession session) {
        ClientPlayerEntity player = session.player;
        Vec3d eyes = player.getEyePos(), view = player.getRotationVector();
        BlockHitResult hit = session.world.raycast(new RaycastContext(eyes, eyes.add(view.multiply(REACH)), RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, player));
        return hit.getType() == HitResult.Type.MISS ? eyes.add(view.multiply(AHEAD)) : hit.getPos().offset(hit.getSide(), GAP);
    }

    public static void remove(Mark mark) {
        CreativeMode mode = CreativeMode.active();
        if (mode != null && Room.mayBuild() && all().contains(mark) && mode.session().isFree(mark.entity())) mode.session().replaceSaved(mark.entity(), null);
    }

    /** Brings the player in front of a note, or to a place. */
    public static void visit(Mark mark) {
        CreativeMode mode = CreativeMode.active();
        if (mode == null) return;
        SchematicSession session = mode.session();
        BlockPos shift = session.origin().subtract(BlockPos.ofFloored(session.anchor()));
        session.visit(mark.view().add(Vec3d.of(shift)));
        session.player.setYaw(mark.yaw());
        session.player.setPitch(mark.pitch());
    }

    /** How far away the player is, in blocks. */
    public static int distance(Mark mark) {
        CreativeMode mode = CreativeMode.active();
        return mode == null ? 0 : (int) Math.round(mode.session().player.getEntityPos().distanceTo(mark.view().add(Vec3d.of(mode.session().origin()))));
    }

    private Marks() {}
}
