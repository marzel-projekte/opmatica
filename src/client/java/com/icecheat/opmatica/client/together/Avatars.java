package com.icecheat.opmatica.client.together;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The other players as they stand in the world of the schematic. */
final class Avatars {
    /** Far away from the numbers of the entities that belong to the schematic. */
    private static final int FIRST_ID = -2_000_000;

    private static final class Guest {
        Presence presence;
        /** Null while the player flies through everything as a spectator, or before the first message. */
        Avatar avatar;
    }

    private final Map<Integer, Guest> guests = new HashMap<>();
    /** Changes when the world becomes a living one or the other way round. */
    private ClientWorld world;

    Presence presence(int member) {
        Guest guest = guests.get(member);
        return guest == null ? null : guest.presence;
    }

    void update(Wire.Member member, Presence presence, boolean swings, RoomSite site, int ticks) {
        follow(site);
        Guest guest = guests.computeIfAbsent(member.id(), id -> new Guest());
        if (presence != null) {
            guest.presence = presence;
            show(member, guest, site.anchor(), ticks);
        }
        if (swings && guest.avatar != null) guest.avatar.swing();
    }

    private void show(Wire.Member member, Guest guest, Vec3d anchor, int ticks) {
        if (guest.presence.has(Presence.SPECTATOR)) {
            hide(guest);
            return;
        }
        boolean fresh = guest.avatar == null || guest.avatar.isRemoved();
        if (fresh) guest.avatar = new Avatar(world, member.uuid(), member.name(), FIRST_ID - member.id());
        guest.avatar.show(guest.presence, anchor, ticks);
        if (fresh) world.addEntity(guest.avatar);
    }

    /** Removes everybody who has left, and moves the others when the world is a new one. */
    void keep(List<Wire.Member> members, RoomSite site) {
        guests.entrySet().removeIf(entry -> {
            if (members.stream().anyMatch(member -> member.id() == entry.getKey())) return false;
            hide(entry.getValue());
            return true;
        });
        if (!follow(site)) return;
        for (Wire.Member member : members) {
            Guest guest = guests.get(member.id());
            if (guest != null && guest.presence != null) show(member, guest, site.anchor(), 1);
        }
    }

    private boolean follow(RoomSite site) {
        if (world == site.world()) return false;
        guests.values().forEach(this::hide);
        world = site.world();
        return true;
    }

    private void hide(Guest guest) {
        if (guest.avatar != null) world.removeEntity(guest.avatar.getId(), Entity.RemovalReason.DISCARDED);
        guest.avatar = null;
    }

    void clear() {
        guests.values().forEach(this::hide);
        guests.clear();
    }
}
