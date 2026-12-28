package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.RobotEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public record RobotRenderer(ItemModelResolver models) implements BlockEntityRenderer<RobotEntity, RobotRenderer.State> {
    private static final Identifier TEXTURE = OpenComputers.id("textures/item/robot.png");

    static final class State extends BlockEntityRenderState {
        float x, y, z, angle, scan;
        int light;
        final ItemStackRenderState tool = new ItemStackRenderState();
        boolean block, bow;
        float swing;
    }

    public static void register(BlockEntityType<RobotEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new RobotRenderer(context.itemModelResolver()));
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(RobotEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.light = entity.light();
        var item = entity.tool();
        state.tool.clear();
        if (item != Items.AIR && camera.distanceToSqr(Vec3.atCenterOf(entity.getBlockPos())) < 24 * 24) {
            models.updateForTopItem(state.tool, item.getDefaultInstance(), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    entity.getLevel(), null, 0);
            state.block = item instanceof BlockItem;
            state.bow = item == Items.BOW;
            state.swing = entity.swing(partialTick);
        }
        state.angle = -entity.getBlockState().getValue(HorizontalDirectionalBlock.FACING).toYRot();
        var time = entity.getLevel().getGameTime();
        state.scan = (16 + time % 16) / 32f;
        state.x = state.z = 0;
        state.y = state.light < 0 ? -0.03f : 0.03f * (float)Math.sin((time + partialTick) / 20);
        var from = entity.previous();
        if (from != null) {
            float t = entity.remaining(partialTick);
            state.x += from.getStepX() * t;
            state.y += from.getStepY() * t;
            state.z += from.getStepZ() * t;
        }
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(0.5f + state.x, 0.5f + state.y, 0.5f + state.z);
        pose.rotateDegrees(Axis.YP, state.angle);
        for (int side = 0; side < 4; side++) {
            face(state, pose, collector, side);
            pose.rotateDegrees(Axis.YP, 90);
        }
        if (!state.tool.isEmpty()) {
            pose.translate(-0.5f, 1f / 128, 0);
            pose.rotateDegrees(Axis.XP, state.swing);
            if (state.block) {
                pose.rotateDegrees(Axis.YP, 90);
            } else if (state.bow) {
                pose.translate(0, 3f / 16, 2f / 16);
                pose.rotateDegrees(Axis.YP, 180);
                pose.rotateDegrees(Axis.ZP, -10);
            } else {
                pose.translate(0, -1f / 16, 2f / 16);
                pose.rotateDegrees(Axis.YP, 165);
            }
            pose.scale(0.625f, 0.625f, 0.625f);
            state.tool.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
        }
        pose.popPose();
    }

    private static void face(State state, PoseStack pose, SubmitNodeCollector collector, int side) {
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(TEXTURE), (transform, vertices) -> {
            float gap = state.light < 0 ? 0 : 1f / 28;
            // The upper half of the atlas contains two square, top-down projections.
            for (int sign = -1; sign <= 1; sign += 2) {
                for (int i = 0; i < 4; i++) {
                    boolean tip = i == 0 || i == 3;
                    int corner = (side + ((i == 1) == (sign > 0) ? 0 : 1)) % 4;
                    float u = (sign > 0 ? 0 : 0.5f) + (tip ? 0.25f : corner == 1 || corner == 2 ? 0.5f : 0);
                    float v = tip ? 0.25f : corner < 2 ? 0.5f : 0;
                    float x = tip ? 0 : (i == 1 ? -0.4f : 0.4f) * sign;
                    vertices.addVertex(transform, x, sign * (tip ? 0.47f : gap), tip ? 0 : 0.4f)
                            .setColor(-1).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(state.lightCoords).setNormal(transform, 0, sign * 0.68f, 0.73f);
                }
            }
            if (state.light < 0) return;
            for (int i = 0; i < 4; i++) {
                boolean left = i == 0 || i == 3;
                vertices.addVertex(transform, left ? -0.3f : 0.3f, i < 2 ? -gap : gap, 0.3f)
                        .setColor(0xff000000 | state.light).setUv(left ? 0.5f : 1, state.scan + 1f / 64)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT).setNormal(transform, 0, 0, 1);
            }
        });
    }
}
