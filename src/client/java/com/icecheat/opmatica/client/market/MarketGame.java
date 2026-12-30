package com.icecheat.opmatica.client.market;

import com.icecheat.opmatica.client.creative.CreativeMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Connects the map market with the running game. */
public final class MarketGame implements MarketStore.Game {
    private final MinecraftClient client = MinecraftClient.getInstance();

    @Override public void execute(Runnable task) { client.execute(() -> CreativeMode.inServerWorld(task)); }

    @Override
    public String playerId() {
        UUID id = client.getSession().getUuidOrNull();
        return id == null ? "" : id.toString();
    }

    @Override public ItemStack decode(String data) { return MapartItemData.decode(data); }
    @Override public Object registries() { return client.world == null ? null : client.world.getRegistryManager(); }
    @Override public String encode(ItemStack map) throws Exception { return MapartItemData.encode(map); }

    @Override
    public List<ItemStack> maps() {
        List<ItemStack> maps = new ArrayList<>();
        if (client.player == null) return maps;
        for (int slot = 0; slot < PlayerInventory.MAIN_SIZE; slot++) {
            ItemStack stack = client.player.getInventory().getStack(slot);
            if (stack.isOf(Items.FILLED_MAP)
                    && maps.stream().noneMatch(map -> ItemStack.areItemsAndComponentsEqual(map, stack))) maps.add(stack);
        }
        return maps;
    }

    @Override public String uploadProblem() { return OpsuchtServerGuard.error(client); }
}
