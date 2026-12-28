package li.cil.oc.client;

import li.cil.oc.client.gui.screens.inventory.CaseScreen;
import li.cil.oc.client.gui.screens.inventory.DiskDriveScreen;
import li.cil.oc.client.gui.screens.inventory.RackScreen;
import li.cil.oc.client.gui.screens.inventory.RaidScreen;
import li.cil.oc.client.gui.screens.inventory.RelayScreen;
import li.cil.oc.client.gui.screens.inventory.RobotScreen;
import li.cil.oc.client.gui.screens.inventory.TerminalScreen;
import li.cil.oc.client.renderer.blockentity.CaseRenderer;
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

    public static void init() {
        OCBlockEntityTypes.COMPUTER_CASE.listen(CaseRenderer::register);
        OCBlockEntityTypes.SCREEN.listen(ScreenRenderer::register);
        OCBlockEntityTypes.DISK_DRIVE.listen(DiskDriveRenderer::register);
        OCBlockEntityTypes.RACK.listen(RackRenderer::register);
        OCBlockEntityTypes.ROBOT.listen(RobotRenderer::register);
        OCBlockEntityTypes.RAID.listen(RaidRenderer::register);
        OCBlockEntityTypes.RELAY.listen(RelayRenderer::register);

        OCMenuTypes.COMPUTER_CASE.listen(CaseScreen::register);
        OCMenuTypes.TERMINAL.listen(TerminalScreen::register);
        OCMenuTypes.ROBOT.listen(RobotScreen::register);
        OCMenuTypes.DISK_DRIVE.listen(DiskDriveScreen::register);
        OCMenuTypes.RACK.listen(RackScreen::register);
        OCMenuTypes.RAID.listen(RaidScreen::register);
        OCMenuTypes.RELAY.listen(RelayScreen::register);
    }
}
