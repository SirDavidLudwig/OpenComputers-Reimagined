package li.cil.oc;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.core.device.TextScreen;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

final class ScreenRenderer implements BlockEntityRenderer<ScreenEntity, ScreenRenderer.State> {
    static final class State extends BlockEntityRenderState {
        TextScreen display;
        Direction yaw, pitch;
    }

    static void register(BlockEntityType<ScreenEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new ScreenRenderer());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(ScreenEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.display = entity.display;
        state.yaw = entity.getBlockState().getValue(ScreenBlock.FACING);
        state.pitch = entity.getBlockState().getValue(ScreenBlock.PITCH);
    }

    @Override public int getViewDistance() { return 16; }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        var display = state.display;
        if (display == null) return;
        int width = display.viewportWidth() * 4, height = display.viewportHeight() * 8;
        // The glass occupies the middle twelve pixels of the original 16px block texture.
        float scale = 0.74f / Math.max(width, height);
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, -state.yaw.toYRot());
        pose.rotateDegrees(Axis.XP, -90 * state.pitch.getStepY());
        pose.translate(0, 0, 0.502);
        pose.scale(scale, -scale, scale);
        pose.translate(-width / 2f, -height / 2f, 0);
        for (int y = 0; y < height; y += 8) {
            int start = 0, background = 0;
            for (int x = 0; x <= width; x += 4) {
                var cell = x < width ? display.cell(x / 4 + 1, y / 8 + 1) : null;
                int color = cell == null ? 0 : cell.background();
                if (color != background) {
                    if (background != 0) collector.submitTextBackground(pose, start, y, x, y + 8,
                            0xff000000 | background, Font.DisplayMode.NORMAL, FULL_BRIGHT);
                    background = color;
                    start = x;
                }
                if (cell == null || cell.codePoint() == ' ') continue;
                var glyph = FormattedCharSequence.codepoint(cell.codePoint(), TerminalScreen.TERMINAL);
                collector.submitText(pose, x, y, glyph, false, Font.DisplayMode.NORMAL,
                        FULL_BRIGHT, 0xff000000 | cell.foreground(), 0, 0);
            }
        }
        pose.popPose();
    }
}
