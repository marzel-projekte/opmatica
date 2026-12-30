package com.icecheat.opmatica.client.progress;

import com.icecheat.opmatica.client.creative.CreativeMode;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import fi.dy.masa.malilib.util.LayerRange;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.feature.HeadFeatureRenderer;
import net.minecraft.client.render.entity.model.ArmorStandEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.state.ArmorStandEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.debug.gizmo.GizmoDrawer;
import net.minecraft.world.debug.gizmo.GizmoDrawing;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Litematica draws armor stands, and with them the furniture of a server, exactly like real ones. A box around them shows
 * which ones are only part of the schematic. Main thread only.
 */
public final class StandOutlines {
    private static final int RANGE = 32, MAX_STANDS = 128, TICKS_BETWEEN_LOOKS = 10;
    /** How far a real one may be away in blocks to count as the same. */
    private static final double SAME_PLACE = 0.5;
    private static final int EDGE = 0xFF5AC8FA, FILL = 0x405AC8FA;
    private static final float EDGE_WIDTH = 2;
    private static final double GAP = 0.02;
    /** By name, because the types of these fields differ between versions of Litematica, which would crash the game. */
    private static final Set<String> SWITCHES = Set.of("enableRendering", "enableSchematicRendering", "renderSchematicEntities");
    private static final int[][] SIDES = {{0, 4, 6, 2}, {1, 3, 7, 5}, {0, 1, 5, 4}, {2, 6, 7, 3}, {0, 2, 3, 1}, {4, 5, 7, 6}};
    private static final Box SKULL = new Box(-0.25, 0, -0.25, 0.25, 0.5, 0.25);

    private static ArmorStandEntityModel big, small;
    /** The corners of every box. The bits of an index say on which end of x, y and z the corner is. */
    private static List<Vec3d[]> boxes = List.of();
    private static int ticks;

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null || CreativeMode.isActive()) {
            boxes = List.of();
            return;
        }
        if (ticks++ % TICKS_BETWEEN_LOOKS == 0) look(client);
        if (!boxes.isEmpty() && !client.options.hudHidden) GizmoDrawing.collect((drawer, opacity) -> boxes.forEach(box -> draw(drawer, box)));
    }

    private static void look(MinecraftClient client) {
        boxes = List.of();
        World schematic = SchematicWorldHandler.getSchematicWorld();
        if (schematic == null || !isShown()) return;
        LayerRange layers = DataManager.getRenderLayerRange();
        List<Vec3d[]> found = new ArrayList<>();
        // Not getEntitiesByClass, with which older versions of Litematica call themselves until the game crashes.
        for (Entity entity : schematic.getOtherEntities(null, client.player.getBoundingBox().expand(RANGE),
                entity -> entity instanceof ArmorStandEntity stand && !stand.isMarker() && layers.isPositionWithinRange(entity.getBlockPos()))) {
            ArmorStandEntity stand = (ArmorStandEntity) entity;
            if (isBuilt(client.world, stand)) continue;
            found.add(corners(client, stand));
            if (found.size() == MAX_STANDS) break;
        }
        boxes = found;
    }

    private static boolean isShown() {
        return Configs.Visuals.OPTIONS.stream().allMatch(option -> !SWITCHES.contains(option.getName()) || !(option instanceof ConfigBoolean setting) || setting.getBooleanValue());
    }

    private static boolean isBuilt(World world, ArmorStandEntity wanted) {
        ItemStack item = wanted.getEquippedStack(EquipmentSlot.HEAD);
        return !world.getEntitiesByClass(ArmorStandEntity.class, wanted.getBoundingBox().expand(SAME_PLACE),
                stand -> stand.squaredDistanceTo(wanted) < SAME_PLACE * SAME_PLACE && looksLike(stand.getEquippedStack(EquipmentSlot.HEAD), item)).isEmpty();
    }

    private static boolean looksLike(ItemStack one, ItemStack other) {
        return one.isOf(other.getItem()) && Objects.equals(one.get(DataComponentTypes.ITEM_MODEL), other.get(DataComponentTypes.ITEM_MODEL))
                && Objects.equals(one.get(DataComponentTypes.CUSTOM_MODEL_DATA), other.get(DataComponentTypes.CUSTOM_MODEL_DATA));
    }

    /** Around the item on an invisible stand, exactly where Minecraft draws it, otherwise around the stand. */
    private static Vec3d[] corners(MinecraftClient client, ArmorStandEntity stand) {
        MatrixStack matrices = new MatrixStack();
        if (stand.isInvisible() && client.getEntityRenderDispatcher().getAndUpdateRenderState(stand, 1) instanceof ArmorStandEntityRenderState state
                && (state.wearingSkullType != null || !state.headItemRenderState.isEmpty())) {
            if (big == null) {
                big = new ArmorStandEntityModel(client.getLoadedEntityModels().getModelPart(EntityModelLayers.ARMOR_STAND));
                small = new ArmorStandEntityModel(client.getLoadedEntityModels().getModelPart(EntityModelLayers.ARMOR_STAND_SMALL));
            }
            ArmorStandEntityModel model = state.small ? small : big;
            model.setAngles(state);
            // The same steps as in LivingEntityRenderer and HeadFeatureRenderer.
            matrices.scale(state.baseScale, state.baseScale, state.baseScale);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180 - state.bodyYaw));
            matrices.scale(-1, -1, 1);
            matrices.translate(0, -1.501F, 0);
            model.getRootPart().applyTransform(matrices);
            model.applyTransform(matrices);
            if (state.wearingSkullType != null) {
                matrices.scale(1.1875F, -1.1875F, -1.1875F);
                return corners(matrices, SKULL, stand.getEntityPos());
            }
            HeadFeatureRenderer.translate(matrices, HeadFeatureRenderer.HeadTransformation.DEFAULT);
            return corners(matrices, state.headItemRenderState.getModelBoundingBox(), stand.getEntityPos());
        }
        return corners(matrices, stand.getBoundingBox().offset(stand.getEntityPos().negate()), stand.getEntityPos());
    }

    private static Vec3d[] corners(MatrixStack matrices, Box inside, Vec3d place) {
        Box box = inside.expand(GAP);
        Vec3d[] corners = new Vec3d[8];
        for (int i = 0; i < corners.length; i++) {
            Vector3f corner = new Vector3f((float) ((i & 1) == 0 ? box.minX : box.maxX), (float) ((i & 2) == 0 ? box.minY : box.maxY),
                    (float) ((i & 4) == 0 ? box.minZ : box.maxZ));
            corners[i] = new Vec3d(matrices.peek().getPositionMatrix().transformPosition(corner)).add(place);
        }
        return corners;
    }

    private static void draw(GizmoDrawer drawer, Vec3d[] box) {
        for (int[] side : SIDES) drawer.addQuad(box[side[0]], box[side[1]], box[side[2]], box[side[3]], FILL);
        for (int from = 0; from < box.length; from++) {
            for (int bit = 1; bit < box.length; bit <<= 1) if ((from & bit) == 0) drawer.addLine(box[from], box[from | bit], EDGE, EDGE_WIDTH);
        }
    }

    private StandOutlines() {}
}
