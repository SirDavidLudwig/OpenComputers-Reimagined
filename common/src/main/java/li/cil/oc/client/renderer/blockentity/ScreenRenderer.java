package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.client.gui.screens.inventory.TerminalScreen;
import li.cil.oc.core.device.ScreenLayout;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.world.level.block.ScreenBlock;
import li.cil.oc.world.level.block.entity.ScreenEntity;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public final class ScreenRenderer implements BlockEntityRenderer<ScreenEntity, ScreenRenderer.State> {
    public static final class State extends BlockEntityRenderState {
        public TextScreen display;
        Direction yaw, pitch;
        ScreenLayout tile;
        int tint;
    }

    public static void register(BlockEntityType<ScreenEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new ScreenRenderer());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(ScreenEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.tile = entity.tile();
        // A solid block's own light is zero. Sample the air in front of its glass.
        var front = ScreenBlock.front(entity.getBlockState());
        var pos = entity.getBlockPos();
        state.lightCoords = net.minecraft.util.LightCoordsUtil.getLightCoords(entity.getLevel(), pos.relative(front));
        state.display = null;
        if (entity.rendersDisplay()
                && camera.subtract(Vec3.atCenterOf(pos)).dot(front.getUnitVec3()) > 0) {
            int w = entity.tile().width(), h = entity.tile().height();
            var origin = entity.originPos();
            var end = origin.relative(entity.right(), w - 1).relative(entity.up(), h - 1);
            var bounds = AABB.encapsulatingFullBlocks(origin, end);
            // The old renderer measured from a box twice the wall's size.
            var range = bounds.inflate(bounds.getXsize() / 2, bounds.getYsize() / 2, bounds.getZsize() / 2);
            if (range.distanceToSqr(camera) <= 20 * 20 * Math.min(w, h)) state.display = entity.display();
        }
        state.tint = entity.tile().equals(ScreenLayout.SINGLE) && entity.color() == ((ScreenBlock) entity.getBlockState().getBlock()).color
                ? 0 : 0xff000000 | switch (entity.color()) {
                    case BLACK -> 0x444444;
                    case RED -> 0xb3312c;
                    case GREEN -> 0x339911;
                    case BROWN -> 0x51301a;
                    case BLUE -> 0x6666ff;
                    case PURPLE -> 0x7b2fbe;
                    case CYAN -> 0x66ffff;
                    case LIGHT_GRAY -> 0xababab;
                    case GRAY -> 0x666666;
                    case PINK -> 0xd88198;
                    case LIME -> 0x66ff66;
                    case YELLOW -> 0xffff66;
                    case LIGHT_BLUE -> 0xaaaaff;
                    case MAGENTA -> 0xc354cd;
                    case ORANGE -> 0xeb8844;
                    case WHITE -> 0xf0f0f0;
                };
        state.yaw = entity.getBlockState().getValue(ScreenBlock.FACING);
        state.pitch = entity.getBlockState().getValue(ScreenBlock.PITCH);
    }

    // One loaded panel draws the entire text surface, which may cross a section boundary.
    @Override public boolean shouldRenderOffScreen() { return true; }

    private static String part(int x, int y, int w, int h, boolean upright) {
        String column = x == 0 ? "l" : x == w - 1 ? "r" : "m";
        String row = y == 0 ? "b" : y == h - 1 ? "t" : "m";
        String bottom = upright && y == 0 ? "2" : "";
        if (w == 1) return "v" + row + bottom;
        if (h == 1) return "h" + (x == 0 ? "t" : x == w - 1 ? "b" : "m") + bottom;
        return row + column + bottom;
    }

    private static void face(State state, PoseStack pose, SubmitNodeCollector collector, String texture) {
        var id = OpenComputers.id("textures/block/" + texture + ".png");
        collector.submitCustomGeometry(pose, RenderTypes.entitySolid(id), (transform, vertices) -> {
            for (int i = 0; i < 4; i++) {
                int u = i == 1 || i == 2 ? 1 : 0;
                int v = i < 2 ? 1 : 0;
                vertices.addVertex(transform, u - 0.5f, 0.5f - v, 0.501f).setColor(state.tint).setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(state.lightCoords).setNormal(transform, 0, 0, 1);
            }
        });
    }

    private static void bezel(State state, PoseStack pose, SubmitNodeCollector collector) {
        var tile = state.tile;
        int x = tile.x(), y = tile.y(), w = tile.width(), h = tile.height();
        boolean single = tile.equals(ScreenLayout.SINGLE);
        boolean upright = state.pitch == Direction.NORTH;
        face(state, pose, collector, single ? "screen_front" : "screen/f" + part(x, y, w, h, upright));
        pose.pushPose();
        pose.rotateDegrees(Axis.YP, 180);
        face(state, pose, collector, single ? "screen_back" : "screen/b" + part(w - 1 - x, y, w, h, upright));
        pose.popPose();
        for (int sign : new int[]{-1, 1}) {
            if (x == (sign < 0 ? 0 : w - 1)) {
                pose.pushPose();
                pose.rotateDegrees(Axis.YP, 90 * sign);
                face(state, pose, collector, h == 1 ? "screen_back" : "screen/b" + part(0, y, 1, h, upright));
                pose.popPose();
            }
            if (y == (sign < 0 ? 0 : h - 1)) {
                pose.pushPose();
                pose.rotateDegrees(Axis.XP, -90 * sign);
                face(state, pose, collector, w == 1 ? "screen_back" : "screen/b" + part(x, 0, w, 1, !upright));
                pose.popPose();
            }
        }
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        var display = state.display;
        if (display == null && state.tint == 0) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, -state.yaw.toYRot());
        pose.rotateDegrees(Axis.XP, -90 * state.pitch.getStepY());
        if (state.tint != 0) bezel(state, pose, collector);
        if (display != null) draw(state, pose, collector);
        pose.popPose();
    }

    private static void draw(State state, PoseStack pose, SubmitNodeCollector collector) {
        var display = state.display;
        int width = display.viewportWidth() * 4, height = display.viewportHeight() * 8;
        int w = state.tile.width(), h = state.tile.height();
        float scale = (float) state.tile.scale(display.viewportWidth(), display.viewportHeight()) / 4;
        pose.translate((w - 1) / 2f - state.tile.x(), (h - 1) / 2f - state.tile.y(), 0.504);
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
    }
}
