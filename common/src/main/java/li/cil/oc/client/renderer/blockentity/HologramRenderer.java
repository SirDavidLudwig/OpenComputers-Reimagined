package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import li.cil.oc.core.device.Hologram;
import li.cil.oc.world.level.block.entity.SurveyEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.Random;
import java.util.WeakHashMap;

import static li.cil.oc.core.device.Hologram.HEIGHT;
import static li.cil.oc.core.device.Hologram.WIDTH;
import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class HologramRenderer implements BlockEntityRenderer<SurveyEntity, HologramRenderer.State> {
    // Corner bits are x, y, z. Faces follow Direction order.
    private static final int[][] FACES = {{0,1,5,4},{2,6,7,3},{0,2,3,1},{4,5,7,6},{0,4,6,2},{1,3,7,5}};
    private static final float[] LIGHT = {0.54f,1,0.86f,0.86f,0.7f,0.7f};
    private final Random flicker = new Random();
    private final WeakHashMap<Hologram,int[]> meshes = new WeakHashMap<>();

    static final class State extends BlockEntityRenderState {
        Hologram display;
        int[] mesh;
        double time;
        float yaw;
    }

    public static void register(BlockEntityType<SurveyEntity> type) {
        BlockEntityRendererRegistry.register(type, context -> new HologramRenderer());
    }

    @Override public State createRenderState() { return new State(); }
    @Override public boolean shouldRenderOffScreen() { return true; }

    @Override public void extractRenderState(SurveyEntity entity, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity,state,partialTick,camera,overlay);
        state.display = entity.projection();
        if (state.display == null) return;
        state.yaw = 180 - entity.getBlockState().getValue(FACING).toYRot();
        state.mesh = meshes.computeIfAbsent(state.display,HologramRenderer::mesh);
        state.time = (entity.getLevel().getGameTime() + (double)partialTick) / 20;
    }

    private static int[] mesh(Hologram display) {
        var mesh = new IntArrayList();
        var directions = Direction.values();
        for (int x = 0; x < WIDTH; x++) for (int z = 0; z < WIDTH; z++) for (int y = 0; y < HEIGHT; y++) {
            int value = display.get(x,y,z);
            if (value == 0) continue;
            for (var dir : directions) {
                int i = x + dir.getStepX(), j = y + dir.getStepY(), k = z + dir.getStepZ();
                if (i >= 0 && i < WIDTH && j >= 0 && j < HEIGHT && k >= 0 && k < WIDTH && display.get(i,j,k) != 0)
                    continue;
                mesh.add(x | y << 8 | z << 16 | dir.ordinal() << 24);
                mesh.add(ARGB.scaleRGB(0xc0000000 | display.rgb(value),LIGHT[dir.ordinal()]));
            }
        }
        return mesh.toIntArray();
    }

    private static void rotate(PoseStack pose, Hologram.Rotation r, double amount) {
        if (r.degrees() == 0) return;
        pose.rotate(new Quaternionf().rotationAxis((float)Math.toRadians(r.degrees() * amount % 360),
                (float)r.x(),(float)r.y(),(float)r.z()));
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        var h = state.display;
        if (h == null) return;
        pose.pushPose();
        double s = h.scale();
        pose.translate(0.5,0.5,0.5);
        pose.rotateDegrees(Axis.YP,state.yaw);
        pose.translate(3*s*h.x(),s*(1 + 2*h.y()),3*s*h.z());
        rotate(pose,h.rotation(),1);
        rotate(pose,h.speed(),state.time);
        // Briefly contract around the display center so a compact scan stays inside its cube.
        if (flicker.nextFloat() < 0.025f)
            pose.scale(1 - flicker.nextFloat()*0.02f, 1 - flicker.nextFloat()*0.002f, 1 - flicker.nextFloat()*0.02f);
        float unit = (float)(s / 16);
        pose.scale(unit,unit,unit);
        pose.translate(-WIDTH / 2, -HEIGHT / 2, -WIDTH / 2);
        var mesh = state.mesh;
        // Minecraft's lightning pipeline blends position/color quads with SRC_ALPHA, ONE.
        collector.submitCustomGeometry(pose, RenderTypes.lightning(), (transform, vertices) -> {
            for (int i = 0; i < mesh.length; i += 2) {
                int packed = mesh[i];
                int x = packed & 255, y = packed >> 8 & 255, z = packed >> 16 & 255;
                for (int corner : FACES[packed >>> 24]) {
                    vertices.addVertex(transform,x + (corner & 1),y + (corner >> 1 & 1),z + (corner >> 2))
                            .setColor(mesh[i+1]);
                }
            }
        });
        pose.popPose();
    }
}
