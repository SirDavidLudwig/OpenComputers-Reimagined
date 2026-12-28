package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.RackEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

public final class RackRenderer implements BlockEntityRenderer<RackEntity, RackRenderer.State> {
    private static final Identifier PANEL = OpenComputers.id("textures/block/rack_server.png");
    private static final Identifier ACTIVITY = OpenComputers.id("textures/block/rack_server_activity.png");
    private static final Identifier LIGHT = OpenComputers.id("textures/block/rack_server_on.png");

    static final class State extends BlockEntityRenderState { float rotation; int lights, activity; }

    public static void register(BlockEntityType<RackEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new RackRenderer());
    }

    private static final Identifier ERROR = OpenComputers.id("textures/block/rack_server_error.png");

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(RackEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.lights = entity.lights();
        state.activity = 0;
        for (int i = 0; i < RackEntity.BAYS; i++)
            if (entity.status(i) == 2 && entity.feedback(i).diskActive()) state.activity |= 1 << i;
        state.rotation = -entity.getBlockState().getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING).toYRot();
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.lights == 0) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, state.rotation);
        for (int i = 0; i < RackEntity.BAYS; i++) {
            int status = (state.lights >> (2 * i)) & 3;
            if (status == 0) continue;
            panel(pose, collector, i, PANEL, 0.501f, state.lightCoords);
            if ((state.activity & (1 << i)) != 0)
                panel(pose, collector, i, ACTIVITY, 0.503f, net.minecraft.util.LightCoordsUtil.FULL_BRIGHT);
            if (status > 1) panel(pose, collector, i, status == 2 ? LIGHT : ERROR,
                    0.502f, net.minecraft.util.LightCoordsUtil.FULL_BRIGHT);
        }
        pose.popPose();
    }

    private static void panel(PoseStack pose, SubmitNodeCollector collector, int bay, Identifier texture, float z, int light) {
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(texture), (transform, vertices) -> {
            for (int i = 0; i < 4; i++) {
                float u = i == 1 || i == 2 ? 1 : 0;
                float v = (2 + 3 * (bay + (i < 2 ? 1 : 0))) / 16f;
                vertices.addVertex(transform, u - 0.5f, 0.5f - v, z).setColor(-1).setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(transform, 0, 0, 1);
            }
        });
    }
}
