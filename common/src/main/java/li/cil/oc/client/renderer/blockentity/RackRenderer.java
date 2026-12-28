package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.RackEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public record RackRenderer(ItemModelResolver models) implements BlockEntityRenderer<RackEntity, RackRenderer.State> {
    private static final Identifier DRIVE = OpenComputers.id("textures/block/rack_disk_drive.png");
    private static final Identifier FLOPPY = OpenComputers.id("textures/block/rack_disk_drive_activity.png");
    private static final Identifier TERMINAL = OpenComputers.id("textures/block/rack_terminal_server.png");
    private static final Identifier ON = OpenComputers.id("textures/block/rack_terminal_server_on.png");
    private static final Identifier PAIRED = OpenComputers.id("textures/block/rack_terminal_server_presence.png");
    private static final Identifier PANEL = OpenComputers.id("textures/block/rack_server.png");
    private static final Identifier ACTIVITY = OpenComputers.id("textures/block/rack_server_activity.png");
    private static final Identifier LIGHT = OpenComputers.id("textures/block/rack_server_on.png");

    static final class State extends BlockEntityRenderState {
        float rotation;
        int lights, activity;
        final ItemStackRenderState[] disks = new ItemStackRenderState[RackEntity.BAYS];
    }

    public static void register(BlockEntityType<RackEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new RackRenderer(context.itemModelResolver()));
    }

    private static final Identifier ERROR = OpenComputers.id("textures/block/rack_server_error.png");

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(RackEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.lights = entity.lights();
        state.activity = 0;
        for (int i = 0; i < RackEntity.BAYS; i++) {
            boolean drive = (state.lights & RackEntity.DRIVE << i) != 0;
            if ((entity.status(i) == 2 || drive) && entity.feedback(i).diskActive()) state.activity |= 1 << i;
            int disk = drive ? (state.lights >> (16 + 3 * i)) & 7 : 0;
            if (disk == 0) state.disks[i] = null;
            else {
                if (state.disks[i] == null) state.disks[i] = new ItemStackRenderState();
                var id = OpenComputers.id(disk == 2 ? "openos_disk" : "floppy_disk");
                var item = BuiltInRegistries.ITEM.getValue(id).getDefaultInstance();
                models.updateForTopItem(state.disks[i], item, ItemDisplayContext.FIXED, entity.getLevel(), null, 0);
            }
        }
        state.rotation = -entity.getBlockState().getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING).toYRot();
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.lights == 0) return;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.rotateDegrees(Axis.YP, state.rotation);
        for (int i = 0; i < RackEntity.BAYS; i++) {
            int status = (state.lights >> (2 * i)) & 3;
            if ((state.lights & RackEntity.TERMINAL << i) != 0) {
                panel(pose, collector, i, TERMINAL, 0.501f, state.lightCoords);
                panel(pose, collector, i, ON, 0.502f, FULL_BRIGHT);
                int paired = (state.lights >> (16 + 3 * i)) & 7;
                if (paired > 0) panel(pose, collector, i, PAIRED, 0.503f, FULL_BRIGHT, 7/16f, (6 + 2 * paired)/16f);
                continue;
            }
            boolean drive = (state.lights & RackEntity.DRIVE << i) != 0;
            if (status == 0 && !drive) continue;
            panel(pose, collector, i, drive ? DRIVE : PANEL, 0.501f, state.lightCoords);
            if (state.disks[i] != null) {
                pose.pushPose();
                pose.translate(2 / 16.0, (4.5 - 3 * i) / 16, 6 / 16.0);
                pose.rotateDegrees(Axis.XP, -90);
                pose.scale(0.5f, 0.5f, 0.5f);
                state.disks[i].submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
                pose.popPose();
            }
            if ((state.activity & (1 << i)) != 0)
                panel(pose, collector, i, drive ? FLOPPY : ACTIVITY, 0.503f, FULL_BRIGHT);
            if (status > 1) panel(pose, collector, i, status == 2 ? LIGHT : ERROR,
                    0.502f, FULL_BRIGHT);
        }
        pose.popPose();
    }

    private static void panel(PoseStack pose, SubmitNodeCollector collector, int bay, Identifier texture, float z, int light) {
        panel(pose, collector, bay, texture, z, light, 0, 1);
    }

    private static void panel(PoseStack pose, SubmitNodeCollector collector, int bay, Identifier texture,
                              float z, int light, float left, float right) {
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(texture), (transform, vertices) -> {
            for (int i = 0; i < 4; i++) {
                float u = i == 1 || i == 2 ? right : left;
                float v = (2 + 3 * (bay + (i < 2 ? 1 : 0))) / 16f;
                vertices.addVertex(transform, u - 0.5f, 0.5f - v, z).setColor(-1).setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(transform, 0, 0, 1);
            }
        });
    }
}
