package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.RaidEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

public final class RaidRenderer implements BlockEntityRenderer<RaidEntity, RaidRenderer.State> {
    private static final Identifier LIGHT = OpenComputers.id("textures/block/raid_front_activity.png");

    static final class State extends BlockEntityRenderState { float rotation; boolean active, error; }

    public static void register(BlockEntityType<RaidEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new RaidRenderer());
    }

    private static final Identifier ERROR = OpenComputers.id("textures/block/raid_front_error.png");

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(RaidEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.active = entity.isActive();
        state.error = entity.hasError();
        state.rotation = -entity.getBlockState().getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING).toYRot();
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.active && !state.error) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, state.rotation);
        if (state.active) DiskDriveRenderer.activityLight(pose, collector, LIGHT);
        if (state.error) DiskDriveRenderer.activityLight(pose, collector, ERROR);
        pose.popPose();
    }
}
