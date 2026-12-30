package com.icecheat.opmatica.client.creative;

import com.icecheat.opmatica.client.together.Room;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DaylightDetectorBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.EntityPose;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The elevator of OPSUCHT: daylight sensors in the same column are floors. Whoever stands on one gets to the next one
 * above by jumping and to the next one below by sneaking. It never changes the schematic, so guests may use it as well,
 * unless the sensor is set to the night.
 */
final class Elevator extends KeyboardInput {
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final GameOptions options;
    private final ClientPlayerEntity player;
    /** Moves the player in the living world as well. Returns false when that does not work at the moment. */
    private final Predicate<Vec3d> move;
    private boolean jumped, sneaked;
    /** The jump key has moved the player and is still held down, so it must not make them jump as well. */
    private boolean used;

    Elevator(GameOptions options, ClientPlayerEntity player, Predicate<Vec3d> move) {
        super(options);
        this.options = options;
        this.player = player;
        this.move = move;
    }

    @Override
    public void tick() {
        super.tick();
        boolean jump = playerInput.jump(), sneak = playerInput.sneak();
        // When the key switches sneaking on and off, every press counts.
        boolean down = sneak != sneaked && (sneak || options.getSneakToggled().getValue());
        if (!jump) used = false;
        if (jump && !jumped) used = ride(1);
        else if (down) ride(-1);
        jumped = jump;
        sneaked = sneak;
        if (used) playerInput = new PlayerInput(playerInput.forward(), playerInput.backward(), playerInput.left(), playerInput.right(),
                false, sneak, playerInput.sprint());
    }

    /** Returns false when the player does not stand on a floor or when there is no other one in this direction. */
    private boolean ride(int step) {
        BlockPos here = player.getBlockPos();
        if (!player.isOnGround() || player.getAbilities().flying || player.isSpectator() || player.hasVehicle() || !isFloor(here)) return false;
        List<BlockPos> floors = floors(here);
        boolean guest = Room.current() != null && !Room.current().role().mayBuild();
        if (guest && isPrivate(here)) return false;
        int next = floors.indexOf(here) + step;
        while (guest && next >= 0 && next < floors.size() && isPrivate(floors.get(next))) next += step;
        if (next < 0 || next >= floors.size()) return false;
        if (!move.test(top(floors.get(next)))) return false;
        client.inGameHud.setTitleTicks(0, 30, 10);
        client.inGameHud.setSubtitle(Text.translatable("opmatica.ui.creative.floor",
                Text.literal(next + 1 + "/" + floors.size()).formatted(Formatting.AQUA)).formatted(Formatting.GRAY));
        // Minecraft shows the small line only together with a big one.
        client.inGameHud.setTitle(Text.empty());
        client.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1));
        return true;
    }

    /** From the lowest to the highest. Those on which the player has no room do not count. */
    private List<BlockPos> floors(BlockPos here) {
        World world = player.getEntityWorld();
        List<BlockPos> floors = new ArrayList<>();
        for (int y = world.getBottomY(); y <= world.getTopYInclusive(); y++) {
            BlockPos pos = here.withY(y);
            if (isFloor(pos) && (y == here.getY()
                    || world.isSpaceEmpty(player, player.getDimensions(EntityPose.CROUCHING).getBoxAt(top(pos)).contract(1.0E-5)))) floors.add(pos);
        }
        return floors;
    }

    private boolean isFloor(BlockPos pos) { return player.getEntityWorld().getBlockState(pos).isOf(Blocks.DAYLIGHT_DETECTOR); }

    /** A sensor that is set to the night, which is the blue one, is not for guests. */
    private boolean isPrivate(BlockPos pos) { return player.getEntityWorld().getBlockState(pos).get(DaylightDetectorBlock.INVERTED); }

    private Vec3d top(BlockPos pos) {
        World world = player.getEntityWorld();
        BlockState state = world.getBlockState(pos);
        return Vec3d.ofBottomCenter(pos).add(0, state.getCollisionShape(world, pos).getMax(Direction.Axis.Y), 0);
    }
}
