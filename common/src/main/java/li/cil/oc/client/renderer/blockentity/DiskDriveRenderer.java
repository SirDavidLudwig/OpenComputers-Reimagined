package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.DiskDriveBlock;
import li.cil.oc.world.level.block.entity.DiskDriveEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public record DiskDriveRenderer(ItemModelResolver models) implements BlockEntityRenderer<DiskDriveEntity, DiskDriveRenderer.State> {
    private static final Identifier LIGHT = OpenComputers.id("textures/block/diskdrive_front_activity.png");

    static final class State extends BlockEntityRenderState {
        final ItemStackRenderState disk = new ItemStackRenderState();
        Direction facing;
        boolean active;
    }

    public static void register(BlockEntityType<DiskDriveEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new DiskDriveRenderer(context.itemModelResolver()));
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(DiskDriveEntity entity, State state, float partialTick, Vec3 camera,
                                            ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.facing = entity.getBlockState().getValue(DiskDriveBlock.FACING);
        state.active = entity.isActive();
        state.lightCoords = net.minecraft.util.LightCoordsUtil.getLightCoords(entity.getLevel(),
                entity.getBlockPos().relative(state.facing));
        models.updateForTopItem(state.disk, entity.inventory().getItem(0), ItemDisplayContext.FIXED, entity.getLevel(), null, 0);
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.disk.isEmpty()) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, -state.facing.toYRot());
        if (state.active) activityLight(pose, collector, LIGHT);
        pose.translate(0, 3.5 / 16, 6.0 / 16);
        pose.rotateDegrees(Axis.XP, -90);
        pose.scale(0.5f, 0.5f, 0.5f);
        state.disk.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
        pose.popPose();
    }

    static void activityLight(PoseStack pose, SubmitNodeCollector collector, Identifier light) {
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(light), (transform, vertices) -> {
            for (int i = 0; i < 4; i++) {
                int u = i == 1 || i == 2 ? 1 : 0;
                int v = i < 2 ? 1 : 0;
                vertices.addVertex(transform, u - 0.5f, 0.5f - v, 0.502f).setColor(-1).setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT).setNormal(transform, 0, 0, 1);
            }
        });
    }
}
