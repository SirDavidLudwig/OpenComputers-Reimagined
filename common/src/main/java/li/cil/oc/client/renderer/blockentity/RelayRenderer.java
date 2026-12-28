package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.RelayEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

public final class RelayRenderer implements BlockEntityRenderer<RelayEntity, RelayRenderer.State> {
    private static final Identifier LIGHT = OpenComputers.id("textures/block/switch_side_on.png");

    static final class State extends BlockEntityRenderState { boolean active; }

    public static void register(BlockEntityType<RelayEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new RelayRenderer());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(RelayEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.active = entity.isActive();
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.active) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        for (int i = 0; i < 4; i++) {
            DiskDriveRenderer.activityLight(pose,collector,LIGHT);
            pose.rotateDegrees(Axis.YP,90);
        }
        pose.popPose();
    }
}
