package com.icecheat.opmatica.client.player;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/**
 * A visit to a place in the world without its interface. It starts only when {@link #startTravelling} is called, which
 * the interface does after the player has confirmed it. The original position is always remembered.
 */
public final class PlayerMode {
    public enum State { OFF, TRAVELLING, IN_WORLD, RETURNING }

    /** Something the player should be told. The name is part of the translation key. */
    public enum Event { ARRIVED, REFUSED, RETURNED, RETURN_REFUSED }

    /** A place in the world. */
    public record Place(Vec3d position, String world) {}

    private static final double ARRIVED_DISTANCE = 1.5;
    private static final long WAIT_NANOS = 4_000_000_000L;

    private final PlayerAccess player;
    private State state = State.OFF;
    private Place saved;
    private Vec3d target;
    private long deadline;
    private boolean movingOn;

    public PlayerMode(PlayerAccess player) { this.player = player; }

    public State state() { return state; }
    /** Where the player was before Player Mode started, or null. */
    public Place saved() { return saved; }
    public PlayerAccess player() { return player; }

    /** Asks the server to bring the player to a place in the world. Returns false when that is not possible. */
    public boolean startTravelling(BlockPos feet) {
        if (player.position() == null || !player.canTeleport() || player.check(feet) != PlayerAccess.Landing.SAFE) return false;
        // Going on to another place keeps the first position.
        movingOn = state == State.IN_WORLD;
        if (!movingOn) save();
        travel(Vec3d.ofBottomCenter(feet), State.TRAVELLING);
        return true;
    }

    private void save() {
        Vec3d position = player.position();
        saved = position == null ? null : new Place(position, player.world());
    }

    private void travel(Vec3d destination, State next) {
        target = destination;
        state = next;
        deadline = System.nanoTime() + WAIT_NANOS;
        player.requestTeleport(destination);
    }

    public boolean canReturn() {
        return state == State.IN_WORLD && saved != null && player.position() != null
                && saved.world().equals(player.world()) && player.canTeleport();
    }

    /** Asks the server to bring the player back. */
    public void goBack() {
        if (canReturn()) travel(saved.position(), State.RETURNING);
    }

    /** Ends the mode where the player is now. */
    public void end() {
        state = State.OFF;
        target = null;
        saved = null;
    }

    /** Call it once per frame. Returns what happened, or null. */
    public Event update() {
        switch (state) {
            case TRAVELLING, RETURNING -> {
                boolean returning = state == State.RETURNING;
                Vec3d position = player.position();
                if (position != null && position.distanceTo(target) < ARRIVED_DISTANCE) {
                    if (returning) end();
                    else state = State.IN_WORLD;
                    return returning ? Event.RETURNED : Event.ARRIVED;
                }
                if (System.nanoTime() > deadline) {
                    if (returning || movingOn) state = State.IN_WORLD;
                    else end();
                    return returning ? Event.RETURN_REFUSED : Event.REFUSED;
                }
            }
            case IN_WORLD -> {
                // The player has left the server.
                if (player.position() == null) end();
            }
            case OFF -> {}
        }
        return null;
    }
}
