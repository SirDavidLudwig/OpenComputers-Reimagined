package li.cil.oc;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.BlockHitResult;

public class CaseClientTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var connection = world.getConnection();
            connection.waitForChunksDownload();
            world.getServer().runOnServer(server -> {
                var player = connection.getServerPlayer();
                var level = connection.getServerLevel();
                var pos = player.blockPosition().east();
                var state = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:computer_case_3"))
                        .defaultBlockState();
                level.setBlockAndUpdate(pos, state);
                state.useWithoutItem(level, player, new BlockHitResult(player.position(), Direction.WEST, pos, false));
                if (!(player.containerMenu instanceof CaseMenu)) throw new AssertionError("No case menu");
                ComputerCaseGameTest.equip(player.containerMenu);
            });
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && menu.getSlot(9).hasItem());
            context.takeScreenshot("case");
            context.clickScreenButton("gui.opencomputers.start");
            context.clickScreenButton("gui.opencomputers.terminal");
            awaitText(context, "/home #");
            context.getInput().typeChars("echo 1235");
            context.getInput().pressKey(InputConstants.KEY_LEFT);
            context.getInput().typeChar('4');
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitText(context, "12345\n/home #");
            context.takeScreenshot("terminal");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.clickScreenButton("gui.opencomputers.stop");
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && !menu.powered());
        }
    }

    private static void awaitText(ClientGameTestContext context, String expected) {
        context.waitFor(mc -> {
            if (!(mc.player.containerMenu instanceof CaseMenu menu) || menu.display == null) return false;
            var lines = new StringBuilder();
            for (int i = 1; i <= menu.display.viewportHeight(); i++)
                lines.append(menu.display.line(i).stripTrailing()).append('\n');
            return lines.toString().contains(expected);
        }, 600);
    }
}
