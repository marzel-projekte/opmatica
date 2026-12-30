package com.icecheat.opmatica.client.together;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Where a player is and what they look like. Everything is rounded to what is sent, so two equal ones mean that nothing
 * has to be sent.
 *
 * @param x    relative to the origin of a placement, like {@code y} and {@code z}
 * @param yaw  a full turn has 256 steps, like {@code pitch}
 * @param held what the player has in the main hand
 */
record Presence(float x, float y, float z, byte yaw, byte pitch, short flags, Item held) {
    static final int SNEAKING = 1, GLIDING = 2, SPECTATOR = 4, SPRINTING = 8, FLYING = 16, ON_GROUND = 32, ELYTRA = 64, SWIMMING = 128,
            /** The world of this player lives, so redstone and so on works for everybody. */
            LIVING = 256;

    /** Without the name of the item, which comes after them. */
    static final int BYTES = 18;

    static Presence of(ClientPlayerEntity player, Vec3d position, boolean living) {
        int flags = (player.isInSneakingPose() ? SNEAKING : 0) | (player.isGliding() ? GLIDING : 0) | (player.isSpectator() ? SPECTATOR : 0)
                | (player.isSprinting() ? SPRINTING : 0) | (player.getAbilities().flying ? FLYING : 0) | (player.isOnGround() ? ON_GROUND : 0)
                | (player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA) ? ELYTRA : 0) | (player.isInSwimmingPose() ? SWIMMING : 0)
                | (living ? LIVING : 0);
        return new Presence(round(position.x), round(position.y), round(position.z), MathHelper.packDegrees(player.getYaw()),
                MathHelper.packDegrees(player.getPitch()), (short) flags, player.getMainHandStack().getItem());
    }

    /** Nobody sees a hundredth of a block, but it would be sent again and again. */
    private static float round(double value) { return Math.round(value * 64) / 64F; }

    boolean has(int flag) { return (flags & flag) != 0; }
    Vec3d position() { return new Vec3d(x, y, z); }
    float yawDegrees() { return MathHelper.unpackDegrees(yaw); }
    float pitchDegrees() { return MathHelper.unpackDegrees(pitch); }

    byte[] write() {
        byte[] item = Registries.ITEM.getId(held).toString().getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(BYTES + item.length).putFloat(x).putFloat(y).putFloat(z).put(yaw).put(pitch).putShort(flags)
                .putShort((short) item.length).put(item).array();
    }

    static Presence read(ByteBuffer from) throws IOException {
        try {
            float x = from.getFloat(), y = from.getFloat(), z = from.getFloat();
            byte yaw = from.get(), pitch = from.get();
            short flags = from.getShort();
            byte[] item = new byte[Math.min(from.getShort() & 0xFFFF, from.remaining())];
            from.get(item);
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) throw new IOException("Impossible place");
            Identifier id = Identifier.tryParse(new String(item, StandardCharsets.UTF_8));
            // An item of another mod is simply not shown.
            return new Presence(x, y, z, yaw, pitch, flags, id == null ? Items.AIR : Registries.ITEM.get(id));
        } catch (BufferUnderflowException e) {
            throw new IOException("Incomplete place", e);
        }
    }
}
