package li.cil.oc.client.renderer.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.DroneEntity;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;

import static net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

public final class DroneRenderer extends EntityRenderer<DroneEntity,DroneRenderer.State> {
    public static final class State extends EntityRenderState {
        int light;
        float pitch, roll;
    }

    private final ModelPart body, wing, lamp;

    public DroneRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = .4f;
        var mesh = new MeshDefinition();
        var root = mesh.getRoot();
        root.addOrReplaceChild("body",CubeListBuilder.create()
                .texOffs(0,23).addBox(-3,1,-3,6,1,6)
                .texOffs(0,1).addBox(-1,0,-1,2,1,2)
                .texOffs(0,17).addBox(-2,-1,-2,4,1,4),PartPose.ZERO);
        root.addOrReplaceChild("wing",CubeListBuilder.create()
                .texOffs(0,9).addBox(1,0,-7,6,1,6)
                .texOffs(0,27).addBox(2,-1,-3,1,3,1),PartPose.ZERO);
        root.addOrReplaceChild("lamp",CubeListBuilder.create()
                .texOffs(24,0).addBox(1,0,-7,6,1,6),PartPose.ZERO);
        var model = LayerDefinition.create(mesh,64,32).bakeRoot();
        body = model.getChild("body");
        wing = model.getChild("wing");
        lamp = model.getChild("lamp");
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(DroneEntity drone,State state,float partialTick) {
        super.extractRenderState(drone,state,partialTick);
        state.light = drone.light();
        state.pitch = (float)drone.getDeltaMovement().z*50;
        state.roll = (float)drone.getDeltaMovement().x*-50;
    }

    @Override public void submit(State state,PoseStack pose,SubmitNodeCollector collector,CameraRenderState camera) {
        super.submit(state,pose,collector,camera);
        if (state.isInvisible) return;
        var texture = RenderTypes.entityCutout(OpenComputers.id("textures/model/drone.png"));
        pose.pushPose();
        pose.translate(0,.1f+(state.light<0 ? 0 : .05f*(float)Math.sin(state.ageInTicks/10)),0);
        pose.rotateDegrees(Axis.XP,state.pitch);
        pose.rotateDegrees(Axis.ZP,state.roll);
        pose.rotateDegrees(Axis.YP,45);
        collector.submitModelPart(body,pose,texture,state.lightCoords,OverlayTexture.NO_OVERLAY,null,-1,state.outlineColor);
        pose.rotateDegrees(Axis.YP,-45);
        for (int i=0;i<4;i++) {
            pose.rotateDegrees(Axis.YP,90);
            pose.pushPose();
            if (state.light>=0) pose.rotateDegrees(Axis.XP,5*(float)Math.sin(state.ageInTicks*1.4+i*Math.PI));
            collector.submitModelPart(wing,pose,texture,state.lightCoords,OverlayTexture.NO_OVERLAY,null,-1,state.outlineColor);
            if (state.light>=0) collector.submitModelPart(lamp,pose,texture,FULL_BRIGHT,OverlayTexture.NO_OVERLAY,
                    null,0xff000000 | state.light,state.outlineColor);
            pose.popPose();
        }
        pose.popPose();
    }
}
