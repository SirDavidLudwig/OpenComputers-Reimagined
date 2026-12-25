package li.cil.oc;

import li.cil.oc.core.runtime.Machine;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

public class ComputerCaseGameTest {
    @GameTest
    public void computerCase(GameTestHelper test) {
        var id = Identifier.parse("opencomputers:computer_case");
        var block = BuiltInRegistries.BLOCK.getValue(id);
        test.assertTrue(block != Blocks.AIR, "Missing case block");
        test.assertTrue(block.asItem() != Items.AIR && block.asItem() == BuiltInRegistries.ITEM.getValue(id), "Missing case item");
        var pos = new BlockPos(1, 1, 1);
        test.setBlock(pos, block);
        test.assertBlockProperty(pos, LIT, false);
        var visitor = test.makeMockPlayer(GameType.ADVENTURE);
        // Mock players have default abilities until the game mode is applied.
        visitor.gameMode().updatePlayerAbilities(visitor.getAbilities());
        test.assertFalse(visitor.mayBuild(), "Adventure permissions missing");
        test.useBlock(pos, visitor);
        test.assertBlockProperty(pos, LIT, false);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, Items.STICK.getDefaultInstance());
        test.useBlock(pos, player);
        test.assertBlockProperty(pos, LIT, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.useBlock(pos, player);
        test.assertBlockProperty(pos, LIT, true);
        player.setShiftKeyDown(true);
        test.useBlock(pos, player);
        test.assertBlockProperty(pos, LIT, true);
        player.setShiftKeyDown(false);
        test.useBlock(pos, player);
        test.assertBlockProperty(pos, LIT, false);
        test.succeed();
    }

    @GameTest(maxTicks = 50)
    public void serverBootAndRemoval(GameTestHelper test) {
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:computer_case"));
        var pos = new BlockPos(1, 1, 1);
        var other = pos.east();
        test.setBlock(pos, block);
        test.setBlock(other, block);
        var computer = test.getBlockEntity(pos, ComputerCaseEntity.class);
        var idle = test.getBlockEntity(other, ComputerCaseEntity.class);
        test.assertFalse(computer.address().equals(idle.address()), "Duplicate computer address");
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        test.useBlock(pos, player);
        test.runAfterDelay(8, () -> {
            test.assertTrue(computer.state() == Machine.State.SLEEPING, "Firmware did not reach pullSignal");
            test.assertTrue(computer.uptime() >= 3, "No server ticks");
            test.assertTrue(idle.state() == Machine.State.STOPPED && idle.uptime() == 0, "Idle case started");
            var registries = test.getLevel().registryAccess();
            var image = computer.saveWithFullMetadata(registries);
            var restored = (ComputerCaseEntity) BlockEntity.loadStatic(computer.getBlockPos(),
                    computer.getBlockState(), image, registries);
            test.assertTrue(restored != null && restored.address().equals(computer.address()), "Lost case address");
            test.assertTrue(restored.uptime() == 0, "Serialized a live VM");
            test.useBlock(pos, player);
            test.assertBlockProperty(pos, LIT, false);
            test.assertTrue(computer.state() == Machine.State.STOPPED && computer.uptime() == 0, "Still powered");
            test.useBlock(pos, player);
            test.runAfterDelay(8, () -> {
                test.assertTrue(computer.state() == Machine.State.SLEEPING, "Restart failed");
                test.destroyBlock(pos);
                test.assertTrue(computer.isRemoved() && computer.state() == Machine.State.STOPPED, "Leaked machine");
                test.succeed();
            });
        });
    }
}
