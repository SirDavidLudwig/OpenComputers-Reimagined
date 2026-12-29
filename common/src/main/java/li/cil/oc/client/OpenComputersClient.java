package li.cil.oc.client;

import li.cil.oc.client.gui.screens.inventory.CaseScreen;
import li.cil.oc.client.gui.screens.inventory.WorkshopScreen;
import li.cil.oc.client.gui.screens.inventory.DiskDriveScreen;
import li.cil.oc.client.gui.screens.inventory.RackScreen;
import li.cil.oc.client.gui.screens.inventory.RaidScreen;
import li.cil.oc.client.gui.screens.inventory.RelayScreen;
import li.cil.oc.client.gui.screens.inventory.RobotScreen;
import li.cil.oc.client.gui.screens.inventory.TerminalScreen;
import li.cil.oc.client.renderer.blockentity.PrintRenderer;
import li.cil.oc.client.renderer.blockentity.CaseRenderer;
import li.cil.oc.client.renderer.blockentity.HologramRenderer;
import li.cil.oc.client.renderer.blockentity.DiskDriveRenderer;
import li.cil.oc.client.renderer.blockentity.RackRenderer;
import li.cil.oc.client.renderer.blockentity.RobotRenderer;
import li.cil.oc.client.renderer.blockentity.RaidRenderer;
import li.cil.oc.client.renderer.blockentity.RelayRenderer;
import li.cil.oc.client.renderer.blockentity.ScreenRenderer;
import li.cil.oc.world.inventory.OCMenuTypes;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;

public final class OpenComputersClient {
    private OpenComputersClient() {}

    public static void pickTexture(net.minecraft.world.entity.player.Player player,net.minecraft.core.BlockPos pos,
                                   net.minecraft.core.Direction face) {
        var mc=net.minecraft.client.Minecraft.getInstance();
        var model=mc.getModelManager().getBlockStateModelSet().get(player.level().getBlockState(pos));
        var parts=new java.util.ArrayList<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart>();
        model.collectParts(net.minecraft.util.RandomSource.create(pos.asLong()),parts);
        var sprite=parts.stream().flatMap(p->p.getQuads(face).stream()).findFirst()
                .map(q->q.materialInfo().sprite()).orElseGet(()->model.particleMaterial().sprite());
        var name=sprite.contents().name().toString();
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(name).withStyle(s->s.withUnderlined(true)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent.CopyToClipboard(name))));
    }

    public static void manual() {
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(new li.cil.oc.client.gui.screens.ManualScreen());
    }

    public static void init() {
        dev.architectury.registry.client.level.entity.EntityRendererRegistry.register(
                li.cil.oc.world.entity.OCEntityTypes.DRONE, li.cil.oc.client.renderer.entity.DroneRenderer::new);
        OCBlockEntityTypes.COMPUTER_CASE.listen(CaseRenderer::register);
        OCBlockEntityTypes.PRINT.listen(PrintRenderer::register);
        OCBlockEntityTypes.SURVEY.listen(HologramRenderer::register);
        OCBlockEntityTypes.SCREEN.listen(ScreenRenderer::register);
        OCBlockEntityTypes.DISK_DRIVE.listen(DiskDriveRenderer::register);
        OCBlockEntityTypes.RACK.listen(RackRenderer::register);
        OCBlockEntityTypes.ROBOT.listen(RobotRenderer::register);
        OCBlockEntityTypes.RAID.listen(RaidRenderer::register);
        OCBlockEntityTypes.RELAY.listen(RelayRenderer::register);

        OCMenuTypes.COMPUTER_CASE.listen(CaseScreen::register);
        OCMenuTypes.TERMINAL.listen(TerminalScreen::register);
        OCMenuTypes.ROBOT.listen(RobotScreen::register);
        OCMenuTypes.WORKSHOP.listen(WorkshopScreen::register);
        OCMenuTypes.DISK_DRIVE.listen(DiskDriveScreen::register);
        OCMenuTypes.RACK.listen(RackScreen::register);
        OCMenuTypes.RAID.listen(RaidScreen::register);
        OCMenuTypes.RELAY.listen(RelayScreen::register);
    }
}
