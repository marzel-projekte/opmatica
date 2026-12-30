package com.icecheat.opmatica.client.together;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.DrawStyle;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import net.minecraft.world.debug.gizmo.TextGizmo;

import java.util.HashMap;
import java.util.Map;

/** Places that members have just shown to the others. Everybody has only one at a time. Main thread only. */
final class Pings {
    private static final int TICKS = 100, FADE = 20;
    private static final int[] COLORS = {0xFFC642, 0x5AC8FA, 0xFF6B9D, 0x7CE577, 0xC792EA, 0xFF8A5B, 0x5BE3C8, 0xF2F2F2};

    private static final class Ping {
        final BlockPos pos;
        final String name;
        int left = TICKS;

        Ping(BlockPos pos, String name) {
            this.pos = pos;
            this.name = name;
        }
    }

    private final Map<Integer, Ping> pings = new HashMap<>();

    /** @param pos relative to the anchor */
    void add(int member, String name, BlockPos pos) {
        pings.put(member, new Ping(pos, name));
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_BELL, 1.4F));
    }

    /** Shows them for this tick. */
    void tick(RoomSite site) {
        if (pings.isEmpty()) return;
        pings.values().removeIf(ping -> ping.left-- <= 0);
        Vec3d eyes = site.player().getEyePos();
        pings.forEach((member, ping) -> {
            int alpha = 255 * Math.min(ping.left, FADE) / FADE, color = alpha << 24 | COLORS[member % COLORS.length];
            Box box = new Box(ping.pos).offset(site.anchor()).expand(0.02 + 0.12 * Math.abs(Math.sin(ping.left * 0.2)));
            Vec3d top = new Vec3d(box.getCenter().x, box.maxY, box.getCenter().z), label = top.add(0, 0.6, 0);
            GizmoDrawing.box(box, DrawStyle.filledAndStroked(color, 3, alpha / 4 << 24 | color & 0xFFFFFF)).ignoreOcclusion();
            GizmoDrawing.line(top, top.add(0, 24, 0), color, 3).ignoreOcclusion();
            // As big on the screen from far away as from close by.
            GizmoDrawing.text(ping.name, label, TextGizmo.Style.centered(color).scaled((float) Math.max(0.5, eyes.distanceTo(label) * 0.05))).ignoreOcclusion();
        });
    }
}
