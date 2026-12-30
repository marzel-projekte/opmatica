package com.icecheat.opmatica.client.worldedit;

import com.google.gson.JsonParser;
import com.icecheat.opmatica.client.creative.BuildTools;
import com.mojang.serialization.JsonOps;
import com.sk89q.worldedit.blocks.BaseItemStack;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.extension.platform.AbstractPlayerActor;
import com.sk89q.worldedit.extent.inventory.BlockBag;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.session.SessionKey;
import com.sk89q.worldedit.util.HandSide;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.auth.AuthorizationException;
import com.sk89q.worldedit.util.formatting.WorldEditText;
import com.sk89q.worldedit.util.formatting.text.Component;
import com.sk89q.worldedit.util.formatting.text.TextComponent;
import com.sk89q.worldedit.util.formatting.text.serializer.gson.GsonComponentSerializer;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.gamemode.GameMode;
import com.sk89q.worldedit.world.gamemode.GameModes;
import com.sk89q.worldedit.world.item.ItemType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/** The player inside the schematic, as WorldEdit sees them. Everything is allowed, because nothing leaves this computer. */
final class SchematicActor extends AbstractPlayerActor {
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final BuildTools.Site site;
    private final World world;
    private final Key key;

    /** WorldEdit remembers the clipboard with this key, so it can be taken from one schematic to another. */
    private record Key(UUID getUniqueId, String getName) implements SessionKey {
        @Override public boolean isActive() { return true; }
        @Override public boolean isPersistent() { return false; }
    }

    SchematicActor(BuildTools.Site site, World world) {
        this.site = site;
        this.world = world;
        String name = site.player().getGameProfile().name();
        key = new Key(UUID.nameUUIDFromBytes(("opmatica:" + name).getBytes(StandardCharsets.UTF_8)), name);
    }

    private ClientPlayerEntity player() { return site.player(); }

    @Override public UUID getUniqueId() { return key.getUniqueId(); }
    @Override public SessionKey getSessionKey() { return key; }
    @Override public String getName() { return key.getName(); }
    @Override public World getWorld() { return world; }
    @Override public GameMode getGameMode() { return player().isSpectator() ? GameModes.SPECTATOR : GameModes.CREATIVE; }
    @Override public BaseEntity getState() { throw new UnsupportedOperationException("A player cannot be copied"); }
    @Override public <T> T getFacet(Class<? extends T> type) { return null; }

    // ---- Permissions -----------------------------------------------------------------------------------------

    @Override public String[] getGroups() { return new String[0]; }
    @Override public boolean hasPermission(String permission) { return true; }
    @Override public void checkPermission(String permission) throws AuthorizationException {}
    @Override public BlockBag getInventoryBlockBag() { return null; }

    // ---- Position and items ----------------------------------------------------------------------------------

    @Override
    public Location getLocation() {
        Vec3d pos = player().getEntityPos();
        return new Location(world, Vector3.at(pos.x, pos.y, pos.z), player().getYaw(), player().getPitch());
    }

    @Override public boolean setLocation(Location location) { return trySetPosition(location.toVector(), location.getPitch(), location.getYaw()); }

    @Override
    public boolean trySetPosition(Vector3 pos, float pitch, float yaw) {
        site.onPlayer(() -> {
            player().setVelocity(Vec3d.ZERO);
            player().refreshPositionAndAngles(new Vec3d(pos.x(), pos.y(), pos.z()), yaw, pitch);
        });
        return true;
    }

    @Override public boolean isAllowedToFly() { return true; }
    @Override public void setFlying(boolean flying) { site.onPlayer(() -> player().getAbilities().flying = flying); }

    @Override
    public BaseItemStack getItemInHand(HandSide side) {
        ItemStack stack = player().getStackInHand(side == HandSide.MAIN_HAND ? Hand.MAIN_HAND : Hand.OFF_HAND);
        return new BaseItemStack(ItemType.REGISTRY.get(Registries.ITEM.getId(stack.getItem()).toString()), stack.getCount());
    }

    @Override
    public void giveItem(BaseItemStack stack) {
        // Into the hand, so that the wand can be used at once.
        ItemStack given = new ItemStack(Registries.ITEM.get(Identifier.of(stack.getType().id())), stack.getAmount());
        site.onPlayer(() -> player().getInventory().swapStackWithHotbar(given));
    }

    // ---- Messages --------------------------------------------------------------------------------------------

    @Override public Locale getLocale() { return Locale.forLanguageTag(client.getLanguageManager().getLanguage().replace('_', '-')); }

    @Override
    public void print(Component component) {
        String json = GsonComponentSerializer.INSTANCE.serialize(WorldEditText.format(component, getLocale()));
        Text text = TextCodecs.CODEC.parse(site.world().getRegistryManager().getOps(JsonOps.INSTANCE), JsonParser.parseString(json))
                .result().orElseGet(() -> Text.literal(WorldEditText.reduceToText(component, getLocale())));
        // Some commands answer from another thread.
        client.execute(() -> client.inGameHud.getChatHud().addMessage(text));
    }

    @Override @Deprecated public void printRaw(String text) { print(TextComponent.of(text)); }
    @Override @Deprecated public void printDebug(String text) { printDebug(TextComponent.of(text)); }
    @Override @Deprecated public void print(String text) { printInfo(TextComponent.of(text)); }
    @Override @Deprecated public void printError(String text) { printError(TextComponent.of(text)); }
}
