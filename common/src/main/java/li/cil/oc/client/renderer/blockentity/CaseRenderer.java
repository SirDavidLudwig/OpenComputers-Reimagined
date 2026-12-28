package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.world.level.block.ComputerCaseBlock;
import li.cil.oc.world.level.block.entity.ComputerCaseEntity;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public final class CaseRenderer implements BlockEntityRenderer<ComputerCaseEntity, CaseRenderer.State> {
    static final class State extends BlockEntityRenderState {
        boolean powered, activity, fault;
        Direction facing;
    }

    public static void register(BlockEntityType<ComputerCaseEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new CaseRenderer());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(ComputerCaseEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.facing = entity.getBlockState().getValue(ComputerCaseBlock.FACING);
        state.powered = entity.powered();
        state.activity = state.powered && entity.diskActive();
        state.fault = entity.hasFault() && entity.worldTime() % 20 < 10;
    }

    @Override public int getViewDistance() { return 16; }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.powered && !state.fault) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, -state.facing.toYRot());
        pose.translate(-0.5, 0.5, 0.503);
        pose.scale(1f / 16, -1f / 16, 1f / 16);
        // Pixel positions and colors from the original 16x16 front overlays.
        collector.submitTextBackground(pose, 5, 1, 8, 2, state.fault ? 0xffff0000 : 0xff33cc33,
                Font.DisplayMode.NORMAL, FULL_BRIGHT);
        if (state.activity)
            collector.submitTextBackground(pose, 11, 1, 13, 2, 0xff33cc33, Font.DisplayMode.NORMAL, FULL_BRIGHT);
        pose.popPose();
    }
}
