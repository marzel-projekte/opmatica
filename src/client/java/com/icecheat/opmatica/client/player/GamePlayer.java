package com.icecheat.opmatica.client.player;

import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientCommandSource;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;

/** The player of the running game. Teleports only through the server's own command and only when it is offered. */
public final class GamePlayer implements PlayerAccess {
    private static final String COMMAND = "tp";

    private final MinecraftClient client = MinecraftClient.getInstance();

    @Override public Vec3d position() { return client.player == null ? null : client.player.getEntityPos(); }

    @Override
    public String world() {
        return client.world == null ? "" : client.world.getRegistryKey().getValue().toString();
    }

    @Override
    public boolean canTeleport() {
        if (client.player == null) return false;
        // The server only sends the commands that this player may use.
        CommandNode<ClientCommandSource> node = client.player.networkHandler.getCommandDispatcher().getRoot().getChild(COMMAND);
        return node != null && node.canUse(client.player.networkHandler.getCommandSource());
    }

    @Override
    public Landing check(BlockPos feet) {
        ClientWorld world = client.world;
        if (world == null || !world.isPosLoaded(feet)) return Landing.NOT_LOADED;
        if (world.isOutOfHeightLimit(feet) || world.isOutOfHeightLimit(feet.up()) || !world.getWorldBorder().contains(feet)) {
            return Landing.OUTSIDE;
        }
        for (BlockPos pos : new BlockPos[]{feet, feet.up()}) {
            BlockState state = world.getBlockState(pos);
            if (!state.getCollisionShape(world, pos).isEmpty()) return Landing.BLOCKED;
            if (isDangerous(state)) return Landing.DANGEROUS;
        }
        BlockState ground = world.getBlockState(feet.down());
        if (isDangerous(ground)) return Landing.DANGEROUS;
        boolean flies = client.player != null && client.player.getAbilities().allowFlying;
        return flies || !ground.getCollisionShape(world, feet.down()).isEmpty() ? Landing.SAFE : Landing.NO_GROUND;
    }

    private static boolean isDangerous(BlockState state) {
        return state.getFluidState().isIn(FluidTags.LAVA) || state.isIn(BlockTags.FIRE) || state.isIn(BlockTags.CAMPFIRES)
                || state.isOf(Blocks.MAGMA_BLOCK) || state.isOf(Blocks.CACTUS) || state.isOf(Blocks.POWDER_SNOW)
                || state.isOf(Blocks.SWEET_BERRY_BUSH) || state.isOf(Blocks.WITHER_ROSE) || state.isOf(Blocks.COBWEB)
                || state.isOf(Blocks.END_PORTAL) || state.isOf(Blocks.NETHER_PORTAL);
    }

    @Override
    public void requestTeleport(Vec3d target) {
        if (client.player == null) return;
        client.player.networkHandler.sendChatCommand(String.format(Locale.ROOT, "%s %.3f %.3f %.3f", COMMAND,
                target.x, target.y, target.z));
    }
}
