package com.icecheat.opmatica.client.together;

import com.icecheat.opmatica.client.OPMaticaClient;
import com.icecheat.opmatica.client.net.Online;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Another player of the room. They can be seen, but never stand in the way of building. */
final class Avatar extends OtherClientPlayerEntity {
    /** From this distance on somebody has not walked but was moved. */
    private static final double JUMP = 24;
    /** Skins of players who are not on the same server. Those who are come with the player list. */
    private static final Map<UUID, CompletableFuture<Optional<SkinTextures>>> SKINS = new HashMap<>();

    private boolean placed;

    Avatar(ClientWorld world, UUID uuid, String name, int entityId) {
        super(world, new GameProfile(uuid, name));
        setId(entityId);
        intersectionChecked = false;
    }

    /** @param ticks how long it takes until the next message can come */
    void show(Presence presence, Vec3d origin, int ticks) {
        Vec3d place = origin.add(presence.position());
        if (!placed || place.distanceTo(getEntityPos()) > JUMP) {
            refreshPositionAndAngles(place, presence.yawDegrees(), presence.pitchDegrees());
            resetPosition();
            setHeadYaw(presence.yawDegrees());
            setBodyYaw(presence.yawDegrees());
            getInterpolator().clear();
            placed = true;
        } else {
            getInterpolator().setLerpDuration(ticks);
            updateTrackedPositionAndAngles(place, presence.yawDegrees(), presence.pitchDegrees());
            updateTrackedHeadRotation(presence.yawDegrees(), ticks);
        }
        setOnGround(presence.has(Presence.ON_GROUND));
        setSneaking(presence.has(Presence.SNEAKING));
        setSprinting(presence.has(Presence.SPRINTING));
        getAbilities().flying = presence.has(Presence.FLYING);
        setFlag(GLIDING_FLAG_INDEX, presence.has(Presence.GLIDING));
        setPose(presence.has(Presence.GLIDING) ? EntityPose.GLIDING : presence.has(Presence.SWIMMING) ? EntityPose.SWIMMING
                : presence.has(Presence.SNEAKING) ? EntityPose.CROUCHING : EntityPose.STANDING);
        equip(EquipmentSlot.MAINHAND, presence.held().getDefaultStack());
        equip(EquipmentSlot.CHEST, presence.has(Presence.ELYTRA) ? Items.ELYTRA.getDefaultStack() : ItemStack.EMPTY);
    }

    private void equip(EquipmentSlot slot, ItemStack stack) {
        if (!getEquippedStack(slot).isOf(stack.getItem())) equipStack(slot, stack);
    }

    void swing() { swingHand(Hand.MAIN_HAND); }

    /** On the server they may be in another mode, for example a spectator whom nobody can see. */
    @Override public GameMode getGameMode() { return GameMode.CREATIVE; }
    @Override public boolean canHit() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override protected void tickCramming() {}

    @Override
    public SkinTextures getSkin() {
        if (getPlayerListEntry() != null || !Online.isAllowed(Online.Service.SKINS)) return super.getSkin();
        return SKINS.computeIfAbsent(getUuid(), Avatar::loadSkin).getNow(Optional.empty()).orElseGet(super::getSkin);
    }

    private static CompletableFuture<Optional<SkinTextures>> loadSkin(UUID uuid) {
        MinecraftClient client = MinecraftClient.getInstance();
        return CompletableFuture.supplyAsync(() -> client.getApiServices().profileResolver().getProfileById(uuid), OPMaticaClient.getNetworkExecutor())
                .thenCompose(profile -> profile.isEmpty() ? CompletableFuture.completedFuture(Optional.<SkinTextures>empty())
                        : client.getSkinProvider().fetchSkinTextures(profile.get()))
                .exceptionally(problem -> Optional.empty());
    }
}
