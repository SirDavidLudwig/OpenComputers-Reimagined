package li.cil.oc.client.renderer.blockentity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import li.cil.oc.world.level.block.entity.PrintEntity;
import li.cil.oc.world.level.block.entity.PrintModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class PrintRenderer implements BlockEntityRenderer<PrintEntity,PrintRenderer.State> {
    record Part(PrintModel.Box box, TextureAtlasSprite sprite) {}
    static final class State extends BlockEntityRenderState {
        List<Part> parts;
        Direction facing;
    }

    public static void register(BlockEntityType<PrintEntity> type) {
        BlockEntityRendererRegistry.register(type,context -> new PrintRenderer());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(PrintEntity print, State state, float partialTick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(print,state,partialTick,camera,overlay);
        state.facing = print.getBlockState().getValue(FACING);
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
        state.parts = print.boxes().stream().map(box -> {
            var id = box.texture();
            var path = id.getPath().replaceFirst("^blocks?/","");
            var sprite = atlas.getSprite(id.withPath("block/"+path));
            return new Part(box,sprite);
        }).toList();
    }

    // Corners use the high X, Y and Z bits of a three-bit index.
    private static final int[][] FACES = {{4,0,1,5},{2,6,7,3},{1,0,2,3},{4,5,7,6},{0,4,6,2},{5,1,3,7}};

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(0.5,0,0.5);
        pose.rotateDegrees(Axis.YP,180-state.facing.toYRot());
        pose.translate(-0.5,0,-0.5);
        collector.submitCustomGeometry(pose,RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS),(transform,vertices) -> {
            for (var part : state.parts) {
                var b = part.box;
                var sprite = part.sprite;
                for (var face : Direction.values()) for (int i=0; i<4; i++) {
                    int corner = FACES[face.ordinal()][i];
                    float x = ((corner&1)==0 ? b.x() : b.endX())/16f;
                    float y = ((corner&2)==0 ? b.y() : b.endY())/16f;
                    float z = ((corner&4)==0 ? b.z() : b.endZ())/16f;
                    vertices.addVertex(transform,x,y,z).setColor(b.tint())
                            .setUv(i==0 || i==3 ? sprite.getU0() : sprite.getU1(),i<2 ? sprite.getV1() : sprite.getV0())
                            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(state.lightCoords)
                            .setNormal(transform,face.getStepX(),face.getStepY(),face.getStepZ());
                }
            }
        });
        pose.popPose();
    }
}
