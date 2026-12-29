package li.cil.oc.world.level.block.entity;

import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.inventory.DiskDriveMenu;
import li.cil.oc.world.inventory.TerminalMenu;
import li.cil.oc.world.level.block.CableBlock.Connection;
import li.cil.oc.world.level.block.CableBlock;
import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.world.level.block.ScreenBlock;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

import static net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock.FACE;
import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

public class ComputerCaseGameTest {
    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private static ComputerCaseEntity place(GameTestHelper test, BlockPos pos, String name) {
        var id = Identifier.parse("opencomputers:" + name);
        var block = BuiltInRegistries.BLOCK.getValue(id);
        test.assertTrue(block != Blocks.AIR, "Missing case block");
        test.assertTrue(block.asItem() != Items.AIR && block.asItem() == BuiltInRegistries.ITEM.getValue(id), "Missing case item");
        test.setBlock(pos, block);
        test.assertBlockProperty(pos, LIT, false);
        return test.getBlockEntity(pos, ComputerCaseEntity.class);
    }

    private static ItemStack item(String name) {
        return BuiltInRegistries.ITEM.getValue(Identifier.parse("opencomputers:" + name)).getDefaultInstance();
    }

    private static Player near(GameTestHelper test) {
        var p = test.makeMockPlayer(GameType.SURVIVAL);
        var pos = test.absolutePos(POS); p.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return p;
    }

    private static AbstractContainerMenu menu(ComputerCaseEntity pc, Player player) {
        return pc.createMenu(1, player.getInventory(), player);
    }

    static void equip(AbstractContainerMenu menu) {
        menu.getSlot(0).set(item("cpu_2"));
        menu.getSlot(1).set(item("ram_4"));
        menu.getSlot(2).set(item("ram_4"));
        menu.getSlot(3).set(item("graphics_card_2"));
        menu.getSlot(4).set(item("network_card"));
        menu.getSlot(6).set(item("hard_drive_1"));
        menu.getSlot(8).set(item("eeprom"));
        menu.getSlot(9).set(item("openos_disk"));
    }

    @GameTest
    public void interactBeforePlacing(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            var pc = place(test, POS, "computer_case");
            terminal(test, POS.above(), player, 2);
            keyboard(test, POS.above(2));
            test.setBlock(POS.east(), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:disk_drive")));
            keyboard(test, POS.east().above()); // Only the side of this keyboard touches a screen.
            pc.grid.flush();
            var targets = java.util.Map.of(POS, CaseMenu.class, POS.above(), TerminalMenu.class,
                    POS.above(2), TerminalMenu.class, POS.east().above(), TerminalMenu.class, POS.east(), DiskDriveMenu.class);
            var hand = InteractionHand.MAIN_HAND;
            for (var target : targets.entrySet()) {
                var pos = test.absolutePos(target.getKey());
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, -0.5), Direction.NORTH, pos, false);
                var stack = new ItemStack(Items.STONE);
                player.setItemInHand(hand, stack);
                player.setShiftKeyDown(false);
                player.gameMode.useItemOn(player, level, stack, hand, hit);
                test.assertTrue(target.getValue().isInstance(player.containerMenu) && level.isEmptyBlock(pos.north())
                        && stack.getCount() == 1, "Expected interaction before placement on " + level.getBlockState(pos));
                player.closeContainer();
                player.setShiftKeyDown(true);
                player.gameMode.useItemOn(player, level, stack, hand, hit);
                test.assertTrue(player.containerMenu == player.inventoryMenu && level.getBlockState(pos.north()).is(Blocks.STONE),
                        "Crouch placement failed on " + level.getBlockState(pos));
            }
            test.assertBlockProperty(POS, LIT, false);
            var drive = test.getBlockEntity(POS.east(), DiskDriveEntity.class);
            player.setShiftKeyDown(true);
            var pos = drive.getBlockPos();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0.5, 0, 0), Direction.EAST, pos, false);
            player.setItemInHand(hand, item("openos_disk"));
            player.gameMode.useItemOn(player, level, player.getMainHandItem(), hand, hit);
            test.assertTrue(drive.slot.getItem(0).is(item("openos_disk").getItem()) && player.getMainHandItem().isEmpty(),
                    "Crouch-click did not transfer the floppy into the drive");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void computerCase(GameTestHelper test) {
        var computer = place(test, POS, "computer_case");
        var visitor = test.makeMockPlayer(GameType.ADVENTURE);
        visitor.gameMode().updatePlayerAbilities(visitor.getAbilities());
        test.assertFalse(visitor.mayBuild(), "Adventure permissions missing");
        visitor.setShiftKeyDown(true);
        test.useBlock(POS, visitor);
        test.assertBlockProperty(POS, LIT, false);
        var player = near(test);
        player.setItemInHand(InteractionHand.MAIN_HAND, Items.STICK.getDefaultInstance());
        test.useBlock(POS, player);
        test.assertBlockProperty(POS, LIT, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.useBlock(POS, player);
        test.assertBlockProperty(POS, LIT, false);
        player.setShiftKeyDown(true);
        test.useBlock(POS, player);
        test.assertBlockProperty(POS, LIT, true);
        test.runAfterDelay(4, () -> {
            test.assertBlockProperty(POS, LIT, false);
            test.assertTrue(computer.error().contains("no CPU"), "Missing boot diagnostic");
            var tag = computer.getUpdateTag(test.getLevel().registryAccess());
            test.assertTrue(tag.getBooleanOr("fault", false), "Late viewers need the failed case light");
            test.assertTrue(tag.keySet().equals(java.util.Set.of("fault")), "Leaked case inventory or checkpoint");
            test.succeed();
        });
    }

    @GameTest
    public void componentAddressesMatchOriginalTooltips(GameTestHelper test) {
        var player = near(test);
        var context = net.minecraft.world.item.Item.TooltipContext.of(test.getLevel());
        var flag = net.minecraft.world.item.TooltipFlag.NORMAL;
        var link = item("linked_card");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,link,tag ->
                tag.store("oc_channel",net.minecraft.core.UUIDUtil.CODEC,UUID.fromString("abcdef12-3456-4789-9999-123456789abc")));
        test.assertTrue(link.getTooltipLines(context,player,flag).stream().anyMatch(line ->
                line.getString().contains("abcdef12-3456...")), "Linked card channel prefix");
        for (var name : java.util.List.of("hard_drive_1", "graphics_card_2", "linked_card", "network_card",
                "eeprom", "floppy_disk", "openos_disk", "redstone_card")) {
            var stack = item(name);
            int original = stack.getTooltipLines(context,player,flag).size();
            for (var value : java.util.List.of("bad", "12345678-1234-4567-8888-123456789abc")) {
                net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,stack,
                        tag -> tag.putString("oc_id", value));
                var lines = stack.getTooltipLines(context,player,flag);
                if (value.equals("bad")) test.assertTrue(lines.size() == original, "Invalid address displayed");
                else test.assertTrue(lines.size() == original + 1 && lines.stream().anyMatch(line ->
                        line.getString().equals("12345678-1234...") && net.minecraft.network.chat.TextColor
                                .fromLegacyFormat(net.minecraft.ChatFormatting.DARK_GRAY).equals(line.getStyle().getColor())),
                        "Missing dark gray address on " + name);
            }
        }
        test.succeed();
    }

    @GameTest
    public void cpuTooltipsShowArchitecture(GameTestHelper test) {
        var player = near(test);
        for (String id : new String[]{"cpu_1", "cpu_2", "cpu_3", "cpu_creative", "ram_4"}) {
            var lines = item(id).getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(test.getLevel()),
                    player, net.minecraft.world.item.TooltipFlag.NORMAL);
            boolean architecture = lines.stream().anyMatch(line -> line.getString().equals("Architecture: Lua 5.3"));
            int limit = switch (id) {
                case "cpu_1" -> 8;
                case "cpu_2" -> 12;
                case "cpu_3" -> 16;
                case "cpu_creative" -> 1024;
                default -> 0;
            };
            var limits = lines.stream().map(line -> line.getString()).filter(line -> line.startsWith("Max components")).toList();
            test.assertTrue(limits.equals(limit == 0 ? java.util.List.of() : java.util.List.of("Max components: " + limit)),
                    "Wrong component limit for " + id + ": " + lines);
            test.assertTrue(architecture == id.startsWith("cpu_"), "Wrong architecture tooltip for " + id + ": " + lines);
        }
        test.succeed();
    }

    @GameTest
    public void originalCaseLayout(GameTestHelper test) {
        var player = near(test);
        String[] cases = {"computer_case", "computer_case_2", "computer_case_3", "computer_case_creative"};
        int[][] positions = {{120,16}, {120,34}, {120,52}, {98,16}, {98,34}, {98,52},
                {142,16}, {142,34}, {48,34}, {142,52}, {8,84}};
        for (int tier = 1; tier <= cases.length; tier++) {
            var menu = menu(place(test, POS, cases[tier - 1]), player);
            for (int i = 0; i < positions.length; i++) {
                var slot = menu.getSlot(i);
                test.assertTrue(slot.x == positions[i][0] && slot.y == positions[i][1], "Misplaced slot " + i);
                int minimum = (i == 5 || i == 9) ? 3 : i == 7 ? 2 : 1;
                test.assertTrue(slot.isActive() == (tier >= minimum), "Slot " + i + " in case " + tier);
            }
            test.assertTrue(menu.getSlot(45).x == 152 && menu.getSlot(45).y == 142, "Misaligned hotbar");
        }
        test.succeed();
    }

    @GameTest
    public void restrictedSlotsAndRemoval(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_2");
        var player = near(test);
        var menu = menu(pc, player);
        test.assertTrue(menu.stillValid(player), "Menu unusable");
        test.assertTrue(menu.getSlot(0).mayPlace(item("cpu_2")), "Tier 2 CPU rejected");
        test.assertFalse(menu.getSlot(0).mayPlace(item("cpu_3")), "CPU tier bypass");
        test.assertFalse(menu.getSlot(0).mayPlace(item("ram_1")), "Wrong socket");
        test.assertFalse(menu.getSlot(1).mayPlace(item("ram_5")), "Memory tier bypass");
        test.assertFalse(menu.getSlot(4).mayPlace(item("graphics_card_2")), "Card tier bypass");
        test.assertFalse(menu.getSlot(7).mayPlace(item("hard_drive_2")), "Drive tier bypass");
        test.assertFalse(menu.getSlot(9).mayPlace(item("floppy_disk")), "Invisible floppy");
        menu.getSlot(10).set(item("cpu_2"));
        menu.quickMoveStack(player, 10);
        test.assertTrue(menu.getSlot(0).hasItem() && !menu.getSlot(10).hasItem(), "Quick move lost CPU");
        player.setPos(player.getX(), player.getY() + 40, player.getZ());
        test.assertFalse(menu.stillValid(player), "Remote access");
        test.assertFalse(menu.clickMenuButton(player, 0), "Remote power");
        test.destroyBlock(POS);
        test.assertItemEntityCountIs(item("cpu_2").getItem(), POS, 2, 1);
        test.succeed();
    }

    @GameTest
    public void reloadReplacesInventory(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var menu = menu(pc, near(test));
        var registries = test.getLevel().registryAccess();
        var empty = pc.saveWithFullMetadata(registries);
        equip(menu);
        pc.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, empty));
        for (int i = 0; i < 10; i++) test.assertFalse(menu.getSlot(i).hasItem(), "Stale slot " + i);
        test.succeed();
    }

    @GameTest(maxTicks = 50)
    public void serverBootAndRemoval(GameTestHelper test) {
        var computer = place(test, POS, "computer_case_3");
        var idle = place(test, POS.east(), "computer_case_creative");
        test.assertFalse(computer.address().equals(idle.address()), "Duplicate computer address");
        var player = near(test);
        var menu = menu(computer, player);
        equip(menu);
        test.assertTrue(menu.clickMenuButton(player, 0), "Power button");
        test.assertTrue(menu.getSlot(0).mayPickup(player), "Live CPU removal blocked");
        test.assertTrue(menu.getSlot(7).mayPlace(item("hard_drive_1")), "Live insertion blocked");
        test.runAfterDelay(8, () -> {
            test.assertTrue(computer.state() != Machine.State.STOPPED, "Boot failed " + computer.error());
            test.assertTrue(computer.uptime() >= 3, "No server ticks");
            test.assertTrue(idle.state() == Machine.State.STOPPED && idle.uptime() == 0, "Idle case started");
            var registries = test.getLevel().registryAccess();
            var image = computer.saveWithFullMetadata(registries);
            var restored = (ComputerCaseEntity) BlockEntity.loadStatic(computer.getBlockPos(),
                    computer.getBlockState(), image, registries);
            test.assertTrue(restored != null && restored.address().equals(computer.address()), "Lost case address");
            test.assertTrue(restored.uptime() == 0, "Started VM before the first server tick");
            for (int i = 0; i < 10; i++) test.assertTrue(ItemStack.matches(menu.getSlot(i).getItem(),
                    menu(restored, player).getSlot(i).getItem()), "Lost slot " + i);
            menu.clickMenuButton(player, 0);
            test.assertBlockProperty(POS, LIT, false);
            test.assertTrue(computer.state() == Machine.State.STOPPED && computer.uptime() == 0, "Still powered");
            menu.clickMenuButton(player, 0);
            test.runAfterDelay(8, () -> {
                test.assertTrue(computer.state() != Machine.State.STOPPED, "Restart failed");
                test.destroyBlock(POS);
                test.assertTrue(computer.isRemoved() && computer.state() == Machine.State.STOPPED, "Leaked machine");
                test.assertItemEntityCountIs(item("hard_drive_1").getItem(), POS, 2, 1);
                test.succeed();
            });
        });
    }

    private static String text(ComputerCaseEntity pc) {
        var screen = pc.screen();
        return screen == null ? pc.error() : text(screen);
    }

    private static String text(TextScreen screen) {
        var lines = new StringBuilder();
        for (int y = 1; y <= screen.viewportHeight(); y++) lines.append(screen.line(y).stripTrailing()).append('\n');
        return lines.toString().strip();
    }

    // These tests fast-forward game time. Wait for the worker instead of simulating server lag.
    private static void step(ComputerCaseEntity pc) {
        pc.awaitExecution();
        pc.clock = () -> pc.uptime() * 50_000_000L;
        pc.grid.flush();
        pc.tick();
        pc.awaitExecution();
    }

    private static void await(GameTestHelper test, ComputerCaseEntity pc, String expected, int ticks) {
        for (int i = 0; i < ticks && pc.powered(); i++) {
            step(pc);
            if (i % 10 == 9 && text(pc).contains(expected) && text(pc).endsWith("/home #")) return;
        }
        test.fail("Missing " + expected + " " + text(pc));
    }

    private static void command(AbstractContainerMenu menu, Player player, String input) {
        for (char c : (input + "\r").toCharArray()) menu.clickMenuButton(player, 256 + c);
    }

    private static AbstractContainerMenu terminal(GameTestHelper test, BlockPos pos, Player player, int tier) {
        test.setBlock(pos, BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_" + tier)));
        var entity = test.getLevel().getBlockEntity(test.absolutePos(pos));
        if (!(entity instanceof MenuProvider display)) throw new AssertionError("Screen has no terminal");
        return display.createMenu(2, player.getInventory(), player);
    }

    private static void keyboard(GameTestHelper test, BlockPos pos) {
        test.setBlock(pos, BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                .defaultBlockState().setValue(FACE, AttachFace.FLOOR));
    }

    @GameTest
    public void noIntermediateScreenEvents(GameTestHelper test) {
        var player = near(test);
        var panel = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        var grid = panel.grid;
        grid.update(test.getLevel()::isLoaded);
        var events = new java.util.ArrayList<String>();
        var observer = grid.network.addComputer(UUID.randomUUID(), (name, args) -> events.add(name));
        try {
            observer.connect(panel.port);
            events.clear();
            terminal(test, POS.east(), player, 2);
            terminal(test, POS.east(2), player, 2);
            test.assertTrue(events.isEmpty() && observer.device(panel.address()) != null,
                    "Unsettled origin was announced: " + events);
            grid.update(test.getLevel()::isLoaded);
            test.assertTrue(events.equals(java.util.List.of("component_removed", "component_added")),
                    "Expected a single origin swap: " + events);
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void screenReattachedWithinTick(GameTestHelper test) {
        var panel = ((TerminalMenu) terminal(test, POS, near(test), 2)).screen;
        var level = test.getLevel();
        panel.grid.update(level::isLoaded);
        var port = panel.port;
        level.removeBlockEntity(panel.getBlockPos());
        level.setBlockEntity(panel);
        panel.grid.update(level::isLoaded);
        test.assertTrue(port != null && panel.port == port && panel.grid.blocks.get(panel.getBlockPos()) == panel,
                "Reattached screen lost its port");
        test.succeed();
    }

    @GameTest
    public void pendingOriginCannotReceiveInput(GameTestHelper test) {
        var player = near(test);
        var panel = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        var origin = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
        panel.grid.flush();
        test.destroyBlock(POS.east());
        terminal(test, POS.east(), player, 2);
        test.assertTrue(!panel.touch(player, Vec3.atCenterOf(panel.getBlockPos()), false),
                "Touch went to an uncommitted replacement origin");
        panel.grid.flush();
        test.assertTrue(panel.touch(player, Vec3.atCenterOf(panel.getBlockPos()), false),
                "Touch did not recover after replacing " + origin.address());
        test.succeed();
    }

    @GameTest
    public void inactiveOriginCannotOverwriteNewWall(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(POS);
        var west = new BlockPos(base.getX() | 15, base.getY() + 20, base.getZ());
        var east = west.east();
        var state = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_2"))
                .defaultBlockState().setValue(FACING, Direction.SOUTH);
        level.setBlockAndUpdate(west, state);
        level.setBlockAndUpdate(east, state);
        try {
            var origin = (ScreenEntity) level.getBlockEntity(west);
            var relay = (ScreenEntity) level.getBlockEntity(east);
            origin.grid.flush();
            test.assertTrue(!relay.tile.origin(), "Expected one cross-chunk wall");
            origin.grid.update(pos -> !pos.equals(west));
            test.assertTrue(relay.tile.origin(), "Missing replacement origin");
            // The worker can finish after the two panels have stopped sharing a display.
            origin.display = new TextScreen(DisplayTier.TWO);
            origin.sync();
            var registries = level.registryAccess();
            test.assertTrue(relay.getUpdateTag(registries).getByteArray("display").orElseThrow().length == 0,
                    "Late frame overwrote a different wall");
            origin.grid.update(level::isLoaded);
            test.assertTrue(relay.getUpdateTag(registries).getByteArray("display").orElseThrow().length > 0,
                    "Lost the last frame when the wall rejoined");
        } finally {
            level.removeBlock(west, false);
            level.removeBlock(east, false);
        }
        test.succeed();
    }

    @GameTest
    public void stagedWallReload(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        var parts = menu(pc, player);
        equip(parts);
        parts.getSlot(0).set(item("cpu_1"));
        var base = POS.above();
        var state = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_2"))
                .defaultBlockState().setValue(FACING, Direction.SOUTH);
        var copies = new BlockEntity[20];
        for (int i = 0; i < 20; i++) {
            var pos = test.absolutePos(base.east(i / 5).above(i % 5));
            level.setBlockAndUpdate(pos, state);
            var panel = level.getBlockEntity(pos);
            copies[i] = BlockEntity.loadStatic(pos, state, panel.saveWithFullMetadata(level.registryAccess()), level.registryAccess());
        }
        var origin = test.getBlockEntity(base, ScreenEntity.class);
        var grid = origin.grid;
        grid.update(level::isLoaded);
        var events = new java.util.ArrayList<String>();
        var observer = grid.network.addComputer(UUID.randomUUID(), (event, args) -> events.add(event));
        try {
            observer.connect(origin.port);
            pc.toggle();
            await(test, pc, "OpenOS", 500);
            var original = origin.display;
            events.clear();
            // Model the chunk becoming unavailable while Minecraft still retains its block entities.
            var west = new java.util.HashSet<BlockPos>();
            var east = new java.util.HashSet<BlockPos>();
            for (int i = 0; i < copies.length; i++) (i < 5 ? west : east).add(copies[i].getBlockPos());
            grid.update(pos -> !east.contains(pos));
            test.assertTrue(origin.tile.width() == 1 && origin.tile.height() == 5
                    && !observer.canReach(test.getBlockEntity(base.east(), ScreenEntity.class).address()),
                    "Unavailable panels stayed on the network");
            grid.update(level::isLoaded);
            test.assertTrue(origin.tile.width() == 4 && origin.tile.height() == 5, "Failed to restore retained panels");

            for (int i = 5; i < 20; i++) level.removeBlockEntity(copies[i].getBlockPos());
            grid.update(level::isLoaded);
            test.assertTrue(events.isEmpty(), "Transient components while shrinking: " + events);
            for (int index : new int[]{18, 14, 16, 8, 9, 12, 19, 15, 13, 5, 7, 10, 11, 6, 17}) {
                level.setBlockEntity(copies[index]);
                if (index == 5) {
                    var current = pc.getBlockState();
                    current.getTicker(level, OCBlockEntityTypes.COMPUTER_CASE.get()).tick(level, pc.getBlockPos(), current, pc);
                }
                test.assertTrue(observer.components().size() == 1 && origin.tile.width() == 1,
                        "Published a partial wall");
            }
            grid.update(level::isLoaded);
            for (int i = 0; i < 24; i++) step(pc);
            test.assertTrue(events.isEmpty() && observer.components().size() == 1
                    && origin.tile.width() == 4 && origin.tile.height() == 5, "Fragmented wall: " + events);
            test.assertTrue(pc.powered() && original == pc.screen() && text(pc).contains("OpenOS"), "Lost CPU or origin frame");
            grid.update(pos -> !west.contains(pos));
            var second = (ScreenEntity) copies[5];
            test.assertTrue(observer.components().isEmpty() && second.tile.origin() && second.tile.width() == 3,
                    "Unavailable origin stayed visible");
            grid.update(level::isLoaded);
            test.assertTrue(original == origin.display && text(original).contains("OpenOS"), "Origin was cleared while absent");
        } finally {
            observer.remove();
            pc.toggle();
        }
        test.succeed();
    }

    @GameTest
    public void assemblyOrderSurvivesRebuildAndReload(GameTestHelper test) {
        var level = test.getLevel();
        var player = near(test);
        var bottom = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        var side = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
        bottom.grid.flush();
        var top = ((TerminalMenu) terminal(test, POS.above(), player, 2)).screen;
        bottom.grid.flush();
        test.assertTrue(side.tile.width() == 2 && top.tile.origin() && bottom.originPos().equals(side.getBlockPos()),
                "A later panel stole the corner of a horizontal display");
        bottom.grid.update(pos -> !pos.equals(side.getBlockPos()));
        test.assertTrue(bottom.tile.height() == 2, "Unavailable panel blocked temporary regrouping");
        bottom.grid.update(level::isLoaded);
        test.assertTrue(bottom.tile.width() == 2, "Temporary chunk split changed the original group");
        var copies = new java.util.ArrayList<BlockEntity>();
        for (var panel : java.util.List.of(top, bottom, side)) {
            var pos = panel.getBlockPos();
            copies.add(BlockEntity.loadStatic(pos, panel.getBlockState(),
                    panel.saveWithFullMetadata(level.registryAccess()), level.registryAccess()));
            level.removeBlockEntity(pos);
        }
        var restored = (ScreenEntity) copies.get(1);
        level.setBlockEntity(copies.get(0));
        level.setBlockEntity(restored);
        restored.grid.flush();
        test.assertTrue(restored.tile.height() == 2, "Missing panel reserved a phantom display");
        level.setBlockEntity(copies.get(2));
        restored.grid.flush();
        test.assertTrue(restored.tile.width() == 2, "Reload order changed the display");
        test.destroyBlock(POS.east());
        restored.grid.flush();
        test.assertTrue(restored.tile.height() == 2 && restored.tile.origin(), "Broken pair did not regroup");
        terminal(test, POS.east(), player, 2);
        restored.grid.flush();
        test.assertTrue(restored.tile.height() == 2, "Replacing the side stole the vertical display");
        test.succeed();
    }

    @GameTest
    public void sameTickAssemblyOrder(GameTestHelper test) {
        var player = near(test);
        var bottom = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        terminal(test, POS.east(), player, 2);
        terminal(test, POS.above(), player, 2);
        bottom.grid.flush();
        test.assertTrue(bottom.tile.width() == 2, "Same-tick placements lost their order");
        terminal(test, POS.east().above(), player, 2);
        bottom.grid.flush();
        test.assertTrue(bottom.tile.width() == 2 && bottom.tile.height() == 2, "Whole edges failed to join");
        test.succeed();
    }

    @GameTest
    public void mergedScreens(GameTestHelper test) throws Exception {
        var player = near(test);
        var left = (TerminalMenu) terminal(test, POS.east(2), player, 2);
        var changes = new java.util.ArrayList<String>();
        var observer = left.screen.grid.network.addComputer(UUID.randomUUID(), (event, args) -> {
            changes.add(event);
            return true;
        });
        var id = left.screen.address();
        try {
            left.screen.grid.flush();
            observer.connect(left.screen.port);
            changes.clear();
            var middle = (TerminalMenu) terminal(test, POS.east(), player, 2);
            var right = (TerminalMenu) terminal(test, POS, player, 2);
            left.screen.grid.flush();
            test.assertTrue(changes.isEmpty(), "Hidden panels announced themselves: " + changes);
            test.assertTrue(observer.device(middle.screen.address()) == null && observer.device(right.screen.address()) == null,
                    "Merged panels took extra component slots");
            test.assertTrue(java.util.Arrays.equals(observer.invoke(id, "getAspectRatio"), new Object[]{3, 1}), "Wrong origin");
            keyboard(test, POS.above());
            var key = test.getBlockEntity(POS.above(), WiredEntity.class).port.address().toString();
            test.assertTrue(left.screen.hasKeyboard() && observer.invoke(id, "getKeyboards")[0].equals(java.util.List.of(key)),
                    "Far panel did not share keyboard");
            changes.clear();
            test.assertTrue(middle.clickMenuButton(player, 321) && changes.equals(java.util.List.of("key_down", "key_up")),
                    "Non-origin input failed: " + changes);

            var level = test.getLevel();
            var pos = middle.screen.getBlockPos();
            var registries = level.registryAccess();
            var data = middle.screen.saveWithFullMetadata(registries);
            level.removeBlockEntity(pos);
            left.screen.grid.flush();
            test.assertTrue(observer.device(id) != null && !left.screen.hasKeyboard()
                    && java.util.Arrays.equals(observer.invoke(id, "getAspectRatio"), new Object[]{1, 1}), "Unloaded gap bridged");
            level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), data, registries));
            left.screen.grid.flush();
            test.assertTrue(left.screen.hasKeyboard() && observer.device(right.screen.address()) == null,
                    "Panel did not rejoin on reload");
            test.destroyBlock(POS.east());
            terminal(test, POS.east(), player, 1);
            left.screen.grid.flush();
            test.assertTrue(observer.device(right.screen.address()) != null && !left.screen.hasKeyboard()
                    && !left.clickMenuButton(player, 321), "Different tier bridged the displays");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void partialLoadKeepsTheFinalOriginsFrame(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var registries = level.registryAccess();
        var player = near(test);
        var bottom = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        var top = ((TerminalMenu) terminal(test, POS.above(), player, 2)).screen;
        var side = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
        var observer = bottom.grid.network.addComputer(UUID.randomUUID(), (event, args) -> true);
        try {
            bottom.grid.flush();
            observer.connect(bottom.port);
            bottom.display = (TextScreen) observer.device(bottom.address());
            observer.invoke(bottom.address(), "setTouchModeInverted", true);
            var copies = new java.util.ArrayList<BlockEntity>();
            for (var panel : java.util.List.of(bottom, side, top)) {
                copies.add(BlockEntity.loadStatic(panel.getBlockPos(), panel.getBlockState(),
                        panel.saveWithFullMetadata(registries), registries));
            }
            for (var panel : copies) level.removeBlockEntity(panel.getBlockPos());
            level.setBlockEntity(copies.get(0));
            level.setBlockEntity(copies.get(1));
            var restored = (ScreenEntity) copies.getFirst();
            test.assertTrue(restored.getUpdateTag(registries).getByteArray("display").orElseThrow().length == 0,
                    "Hidden frame leaked to clients");
            level.setBlockEntity(copies.get(2));
            restored.grid.flush();
            observer.connect(restored.port);
            test.assertTrue(restored.display != null && observer.invoke(restored.address(), "isTouchModeInverted")[0].equals(true),
                    "Temporary horizontal merge erased the vertical display");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void reloadWallOutOfOrder(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var player = near(test);
        var registries = level.registryAccess();
        var panels = new java.util.ArrayList<BlockEntity>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                var screen = ((TerminalMenu) terminal(test, POS.east(x).above(y), player, 2)).screen;
                panels.add(BlockEntity.loadStatic(screen.getBlockPos(), screen.getBlockState(),
                        screen.saveWithFullMetadata(registries), registries));
            }
        }
        for (var panel : panels) level.removeBlockEntity(panel.getBlockPos());
        // Four interlocking pairs arrive before the center. Chunk order must not freeze partial merges.
        for (int index : new int[]{3, 7, 8, 2, 5, 1, 0, 6, 4}) level.setBlockEntity(panels.get(index));
        var origin = (ScreenEntity) panels.get(6);
        var observer = origin.grid.network.addComputer(UUID.randomUUID(), (event, args) -> true);
        try {
            origin.grid.flush();
            observer.connect(origin.port);
            test.assertTrue(observer.components().size() == 1 && java.util.Arrays.equals(
                    observer.invoke(origin.address(), "getAspectRatio"), new Object[]{3, 3}),
                    "Reload order fragmented a full wall: " + observer.components());
            observer.invoke(origin.address(), "setTouchModeInverted", true);
            test.destroyBlock(POS.above(2));
            origin.grid.flush();
            test.assertTrue(observer.invoke(origin.address(), "isTouchModeInverted")[0].equals(false),
                    "Split wall retained inverted mode");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void wallPowerDuringAssembly(GameTestHelper test) throws Exception {
        var player = near(test);
        var origin = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
        terminal(test, POS, player, 2);
        test.setBlock(POS.above(), Blocks.REDSTONE_BLOCK);
        test.setBlock(POS.east().above(), Blocks.REDSTONE_BLOCK);
        origin.grid.flush();
        var observer = origin.grid.network.addComputer(UUID.randomUUID(), (name, args) -> true);
        try {
            observer.connect(origin.port);
            test.assertTrue(observer.invoke(origin.address(), "isOn")[0].equals(false),
                    "Power during assembly did not toggle the final wall exactly once");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void wallSignals(GameTestHelper test) throws Exception {
        var player = near(test);
        var level = test.getLevel();
        var left = ((TerminalMenu) terminal(test, POS.east(), player, 3)).screen;
        var right = ((TerminalMenu) terminal(test, POS, player, 3)).screen;
        var events = new java.util.ArrayList<java.util.List<Object>>();
        var observer = left.grid.network.addComputer(UUID.randomUUID(), (event, args) -> {
            if (event.equals("touch") || event.equals("walk")) events.add(java.util.List.of(args));
            return true;
        });
        try {
            left.grid.flush();
            observer.connect(left.port);
            var id = left.address();
            var pos = right.getBlockPos();
            var block = (ScreenBlock) right.getBlockState().getBlock();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0.5, 0, -0.5), Direction.NORTH, pos, false);
            var state = right.getBlockState();
            state.useWithoutItem(level, player, hit);
            test.assertTrue(events.size() == 1 && events.getFirst().equals(java.util.List.of(
                    id.toString(), 81, 26, 0, player.getName().getString())), "Touch missed the seam: " + events);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
            test.useBlock(POS, player, hit);
            test.assertTrue(events.size() == 2 && events.getLast().equals(events.getFirst()), "Held block prevented touch");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            observer.invoke(id, "setPrecise", true);
            var arrow = new net.minecraft.world.entity.projectile.arrow.Arrow(level, player, new ItemStack(Items.ARROW), null);
            state.onProjectileHit(level, state, hit, arrow);
            test.assertTrue(events.size() == 3 && events.getLast().get(1).equals(80.0), "Arrow missed the origin");
            state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos).add(-0.49, 0, -0.5),
                    Direction.NORTH, pos, false));
            test.assertTrue(events.size() == 3, "Bezel generated a touch");

            test.setBlock(POS.above(), Blocks.REDSTONE_BLOCK);
            test.assertTrue(observer.invoke(id, "isOn")[0].equals(false), "Remote redstone did not turn wall off");
            test.setBlock(POS.east().above(), Blocks.REDSTONE_BLOCK);
            test.destroyBlock(POS.above());
            test.assertTrue(observer.invoke(id, "isOn")[0].equals(false), "Overlapping pulse toggled twice");
            test.destroyBlock(POS.east().above());
            test.setBlock(POS.above(), Blocks.REDSTONE_BLOCK);
            test.assertTrue(observer.invoke(id, "isOn")[0].equals(true), "Next pulse did not turn wall on");
            test.destroyBlock(POS.above());

            var flat = state.setValue(ScreenBlock.PITCH, Direction.UP);
            level.setBlockAndUpdate(pos, flat);
            level.setBlockAndUpdate(left.getBlockPos(), flat);
            left.grid.flush();
            events.clear();
            block.stepOn(level, pos, flat, player);
            block.stepOn(level, pos, flat, player);
            block.stepOn(level, left.getBlockPos(), flat, player);
            test.assertTrue(events.size() == 2 && events.getFirst().equals(java.util.List.of(
                    id.toString(), 2, 1, player.getName().getString())) && events.getLast().get(1).equals(1),
                    "Wrong floor coordinates or repeated steps: " + events);
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void coloredPanels(GameTestHelper test) throws Exception {
        var player = near(test);
        var left = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
        var right = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
        var level = test.getLevel();
        var observer = left.grid.network.addComputer(UUID.randomUUID(), (event, args) -> true);
        try {
            left.grid.flush();
            observer.connect(left.port);
            var pos = right.getBlockPos();
            var state = right.getBlockState();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
            var red = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse("minecraft:red_dye")));
            state.useItemOn(red, level, player, InteractionHand.MAIN_HAND, hit);
            left.grid.flush();
            test.assertTrue(observer.device(right.address()) != null && red.getCount() == 1, "Dye did not split the wall");
            var data = right.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos, state, data, level.registryAccess()));
            left.grid.flush();
            test.assertTrue(observer.device(right.address()) != null, "Color lost on reload");
            state.useItemOn(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse("minecraft:yellow_dye"))), level, player, InteractionHand.MAIN_HAND, hit);
            left.grid.flush();
            test.assertTrue(observer.device(right.address()) == null, "Tier color did not rejoin the wall");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void rotatedWalls(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var pos = test.absolutePos(POS.east().south().above());
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_3"));
        for (var yaw : Direction.Plane.HORIZONTAL) {
            for (var pitch : ScreenBlock.PITCH.getPossibleValues()) {
                var state = block.defaultBlockState().setValue(FACING, yaw).setValue(ScreenBlock.PITCH, pitch);
                var right = pos.relative(yaw.getCounterClockWise());
                var up = pitch == Direction.UP ? yaw.getOpposite() : pitch == Direction.DOWN ? yaw : Direction.UP;
                var top = pos.relative(up);
                var corner = right.relative(up);
                for (var part : java.util.List.of(top, corner, right, pos)) level.setBlockAndUpdate(part, state);
                var origin = (ScreenEntity) level.getBlockEntity(pos);
                var observer = origin.grid.network.addComputer(UUID.randomUUID(), (event, args) -> true);
                try {
                    origin.grid.flush();
                    observer.connect(origin.port);
                    var id = origin.address();
                    test.assertTrue(observer.device(id) != null && java.util.Arrays.equals(observer.invoke(id, "getAspectRatio"),
                            new Object[]{2, 2}), "Wrong 2x2 origin " + state);
                    level.setBlockAndUpdate(corner, state.setValue(FACING, yaw.getClockWise()));
                    origin.grid.flush();
                    var other = (ScreenEntity) level.getBlockEntity(corner);
                    var shape = observer.invoke(id, "getAspectRatio");
                    test.assertTrue((int) shape[0] * (int) shape[1] == 2
                            && observer.device(other.address()) != null, "Rotated corner remained joined " + state);
                    level.setBlockAndUpdate(corner, state);
                    origin.grid.flush();
                    test.assertTrue(java.util.Arrays.equals(observer.invoke(id, "getAspectRatio"), new Object[]{2, 2}),
                            "Failed to rejoin " + state);
                } finally {
                    observer.remove();
                    for (var part : java.util.List.of(pos, right, top, corner)) level.removeBlock(part, false);
                }
            }
        }
        test.succeed();
    }

    @GameTest
    public void screenPlacement(GameTestHelper test) {
        var player = near(test);
        var level = test.getLevel();
        var pos = test.absolutePos(POS.above());
        var blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.EAST, pos, false);
        var wire = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:cable")).defaultBlockState();
        var keyboard = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard")).defaultBlockState();
        for (var side : Direction.values()) level.setBlockAndUpdate(pos.relative(side), wire);
        for (int tier = 1; tier <= 3; tier++) {
            var block = (ScreenBlock) BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_" + tier));
            var item = block.asItem().getDefaultInstance();
            for (var heading : Direction.Plane.HORIZONTAL) {
                player.setYRot(heading.toYRot());
                for (int angle : new int[]{0, 80, -80}) {
                    player.setXRot(angle);
                    var state = block.getStateForPlacement(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, item, hit));
                    var front = angle == 0 ? heading.getOpposite() : angle > 0 ? Direction.UP : Direction.DOWN;
                    test.assertTrue(state.getValue(FACING) == heading.getOpposite(), "Lost screen heading: " + state);
                    level.setBlockAndUpdate(pos, state);
                    var screen = (ScreenEntity) level.getBlockEntity(pos);
                    screen.grid.flush();
                    for (var side : Direction.values()) {
                        var cable = pos.relative(side);
                        var arm = CableBlock.side(side.getOpposite());
                        test.assertTrue(level.getBlockState(cable).getValue(arm) == (side != front ? Connection.DEVICE : Connection.NONE)
                                && screen.grid.cables.port(cable).canReach(screen.address()) == (side != front), "Bad cable on " + side + ": " + state);
                        var face = switch (side) {
                            case UP -> AttachFace.FLOOR;
                            case DOWN -> AttachFace.CEILING;
                            default -> AttachFace.WALL;
                        };
                        var mount = keyboard.setValue(FACE, face);
                        if (face == AttachFace.WALL) mount = mount.setValue(FACING, side);
                        test.assertTrue(mount.canSurvive(level, pos.relative(side)) == (side != front),
                                "Bad keyboard mount on " + side + ": " + state);
                    }
                    var rotated = state.rotate(Rotation.CLOCKWISE_90);
                    var turned = angle == 0 ? front.getClockWise() : front;
                    test.assertTrue(!CableBlock.connects(rotated, turned, wire)
                            && rotated.getValue(FACING) == heading.getOpposite().getClockWise(), "Bad rotation: " + rotated);
                    var saved = NbtUtils.writeBlockState(state);
                    test.assertTrue(NbtUtils.readBlockState(blocks, saved) == state, "Orientation lost on save");
                    if (angle == 0) {
                        saved.getCompound("properties").orElseThrow().remove("pitch");
                        test.assertTrue(NbtUtils.readBlockState(blocks, saved) == state, "Old screen changed orientation");
                    }
                }
            }
        }
        test.succeed();
    }

    @GameTest
    public void physicalInput(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        var parts = menu(pc, player);
        equip(parts);
        parts.clickMenuButton(player, 0);
        step(pc);
        test.assertTrue(pc.screen() == null, "Built-in screen still present");
        test.assertFalse(parts.clickMenuButton(player, 256 + 'a'), "Case accepted terminal input");
        parts.clickMenuButton(player, 0);
        var pos = POS.above();
        var terminal = terminal(test, pos, player, 1);
        var wall = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                .defaultBlockState().setValue(FACE, AttachFace.WALL).setValue(FACING, Direction.NORTH);
        test.assertFalse(wall.canSurvive(test.getLevel(), test.absolutePos(pos.north())), "Covered screen glass");
        parts.clickMenuButton(player, 0);
        step(pc);
        test.assertTrue(pc.screen().width() == 50 && pc.screen().depth() == 1, "Tier one limits");
        test.assertFalse(terminal.clickMenuButton(player, 321), "Missing keyboard accepted input");
        keyboard(test, pos.above());
        for (int i = 0; i < 5; i++) step(pc);
        test.assertTrue(terminal.clickMenuButton(player, 321), "Attached keyboard rejected input");
        // Old worlds have keyboard blocks but no keyboard block entities.
        test.getLevel().removeBlockEntity(test.absolutePos(pos.above()));
        test.assertTrue(terminal.clickMenuButton(player, 321), "Legacy keyboard rejected input");
        var key = test.getBlockEntity(pos.above(), WiredEntity.class);
        var oldId = UUID.nameUUIDFromBytes((((TerminalMenu) terminal).screen.address() + "/up")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        test.assertTrue(key.port.address().equals(oldId), "Legacy OpenOS cached a different keyboard address");
        test.assertFalse(terminal.clickMenuButton(player, 256 + 0xd800), "Accepted invalid Unicode");
        test.destroyBlock(pos.above());
        test.assertFalse(terminal.clickMenuButton(player, 321), "Removed keyboard accepted input");
        test.setBlock(pos.east(), wall.setValue(FACING, Direction.EAST));
        for (int i = 0; i < 5; i++) step(pc);
        test.assertTrue(terminal.clickMenuButton(player, 321), "Side keyboard rejected input");
        // A legacy wall keyboard belonged to its supporting screen, even with a screen above it.
        var upper = (TerminalMenu) terminal(test, pos.east().above(), player, 1);
        test.getLevel().removeBlockEntity(test.absolutePos(pos.east()));
        upper.screen.grid.flush();
        test.assertTrue(upper.clickMenuButton(player, 321), "Upper panel couldn't share wall keyboard");
        var wallId = UUID.nameUUIDFromBytes((((TerminalMenu) terminal).screen.address() + "/east")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        test.assertTrue(test.getBlockEntity(pos.east(), WiredEntity.class).port.address().equals(wallId),
                "Second panel changed the legacy keyboard address");
        test.destroyBlock(pos.east().above());
        player.setPos(player.getX(), player.getY() + 40, player.getZ());
        test.assertFalse(terminal.clickMenuButton(player, 321), "Remote key injection");
        test.destroyBlock(pos);
        test.assertBlockPresent(Blocks.AIR, pos.east());
        for (int i = 0; i < 5; i++) step(pc);
        test.assertTrue(pc.screen() == null && pc.powered(), "Removing screen stopped computer or leaked screen");
        parts.clickMenuButton(near(test), 0);
        test.succeed();
    }

    @GameTest
    public void saveDarkScreen(GameTestHelper test) throws Exception {
        var screen = ((TerminalMenu) terminal(test, POS, near(test), 1)).screen;
        screen.display = new TextScreen(DisplayTier.ONE);
        new Component<>(TextScreen.TYPE, screen.display)
                .invoke("turnOff", (name, args) -> false);
        var registries = test.getLevel().registryAccess();
        var copy = (ScreenEntity) BlockEntity.loadStatic(screen.getBlockPos(), screen.getBlockState(),
                screen.saveWithFullMetadata(registries), registries);
        test.assertTrue(copy.display != null && !copy.display.isOn(), "Lost powered-off screen buffer");
        test.assertTrue(copy.getUpdateTag(registries).getByteArray("display").orElseThrow().length == 0,
                "Powered-off buffer leaked to the client");
        test.succeed();
    }

    private static void cable(GameTestHelper test, BlockPos pos) {
        test.setBlock(pos, BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:cable")));
    }

    @GameTest
    public void cablesArePassiveBlocks(GameTestHelper test) {
        cable(test, POS);
        var pos = test.absolutePos(POS);
        test.assertFalse(test.getLevel().getBlockState(pos).hasBlockEntity(), "Cable still creates a block entity");
        test.assertTrue(test.getLevel().getBlockEntity(pos) == null, "Cable left a block entity");
        var legacy = new net.minecraft.nbt.CompoundTag();
        legacy.putString("id", "opencomputers:wire");
        test.assertTrue(BlockEntity.loadStatic(pos, test.getLevel().getBlockState(pos), legacy,
                test.getLevel().registryAccess()) == null, "Legacy cable resurrected a wire entity");
        test.succeed();
    }

    @GameTest
    public void cableDyesRespectPlayerAbilities(GameTestHelper test) {
        cable(test, POS);
        var player = near(test);
        player.getAbilities().mayBuild = false;
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DYE.red()));
        test.useBlock(POS, player);
        test.assertBlockPresent(OCBlocks.CABLES.lightGray().get(), POS);
        test.assertTrue(player.getMainHandItem().getCount() == 1, "Denied dye consumed");
        player.getAbilities().mayBuild = true;
        player.getAbilities().instabuild = true;
        for (var color : net.minecraft.world.item.DyeColor.values()) {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DYE.pick(color)));
            test.useBlock(POS, player);
            test.assertBlockPresent(OCBlocks.CABLES.pick(color).get(), POS);
            test.assertTrue(player.getMainHandItem().getCount() == 1, "Creative dye consumed");
        }
        test.succeed();
    }

    @GameTest
    public void restoreCableConnectors(GameTestHelper test) {
        var level = test.getLevel();
        var pc = place(test, POS, "computer_case_3");
        var wire = test.absolutePos(POS.east());
        var key = POS.east(2);
        test.setBlock(key.below(), Blocks.STONE);
        keyboard(test, key);
        var old = NbtUtils.writeBlockState(OCBlocks.CABLES.red().get().defaultBlockState());
        var sides = old.getCompound("properties").orElseThrow();
        sides.putString("west", "true");
        sides.putString("east", "true");
        var state = NbtUtils.readBlockState(level.registryAccess().lookupOrThrow(Registries.BLOCK), old);
        level.setBlock(wire, state, 2);
        pc.grid.cables.load(level.getChunkAt(wire));
        pc.grid.flush();
        var restored = NbtUtils.writeBlockState(level.getBlockState(wire)).getCompound("properties").orElseThrow();
        test.assertTrue(restored.getStringOr("west", "").equals("device"), "Legacy case plug missing");
        test.assertTrue(restored.getStringOr("east", "").equals("false"), "Stale keyboard arm");
        test.succeed();
    }

    @GameTest
    public void coloredCableRouting(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        var screen = ((TerminalMenu) terminal(test, POS.east(3), player, 2)).screen;
        var left = POS.east();
        var right = POS.east(2);
        cable(test, left);
        cable(test, right);
        var grid = pc.grid;
        var events = new java.util.ArrayList<String>();
        var observer = grid.network.addComputer(UUID.randomUUID(), (event, args) -> events.add(event));
        try {
            grid.flush();
            observer.connect(pc.port);
            test.assertTrue(observer.components().containsKey(screen.address()), "Missing initial path");
            events.clear();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DYE.red(), 2));
            test.useBlock(left, player);
            test.assertTrue(player.getMainHandItem().getCount() == 1, "Dye must recolor one cable");
            test.useBlock(left, player);
            test.assertTrue(player.getMainHandItem().getCount() == 1, "Identical dye consumed");
            grid.flush();
            test.assertTrue(events.isEmpty() && observer.components().containsKey(screen.address()), "Universal cable interrupted route");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DYE.blue()));
            test.useBlock(right, player);
            grid.flush();
            test.assertTrue(events.equals(java.util.List.of("component_removed")) && observer.components().isEmpty(), "Color isolation failed");
            test.assertBlockProperty(left, CableBlock.side(Direction.EAST), Connection.NONE);
            test.assertBlockProperty(right, CableBlock.side(Direction.WEST), Connection.NONE);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DYE.red()));
            test.useBlock(right, player);
            grid.flush();
            test.assertTrue(events.equals(java.util.List.of("component_removed", "component_added")), "Recolor did not reconnect");
            test.assertBlockProperty(left, CableBlock.side(Direction.EAST), Connection.CABLE);
            test.assertBlockProperty(right, CableBlock.side(Direction.WEST), Connection.CABLE);
            test.getLevel().destroyBlock(test.absolutePos(right), true);
            test.assertItemEntityCountIs(item("red_cable").getItem(), right, 2, 1);
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void cableChunkBoundaries(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(POS);
        var start = new BlockPos(base.getX() | 15, base.getY() + 65, base.getZ() & ~15);
        var middle = level.getChunkAt(start.east());
        var cables = CableNetwork.get(level);
        var red = OCBlocks.CABLES.red().get().defaultBlockState();
        var blue = OCBlocks.CABLES.blue().get().defaultBlockState();
        var far = start.east(17);
        var fill = BlockPos.betweenClosed(start.east(), start.east(16).south(15).above(3));
        try {
            level.setBlockAndUpdate(start, red);
            level.setBlockAndUpdate(far, red);
            for (var pos : fill) level.setBlock(pos, red, 2);
            level.setBlockAndUpdate(far.east(), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:disk_drive")).defaultBlockState());
            var endpoint = (DiskDriveEntity) level.getBlockEntity(far.east());
            var grid = endpoint.grid;
            grid.flush();
            var first = cables.port(start);
            var last = cables.port(far);
            var address = endpoint.port.address();
            var group = cables.port(start.east());
            test.assertTrue(first != group && group != last && first.canReach(address), "Missing chunk boundary link");
            for (var pos : fill) test.assertTrue(cables.port(pos) == group && level.getBlockEntity(pos) == null,
                    "Expected a single node for all 1024 cables");
            grid.flush();
            test.assertTrue(cables.port(start.east()) == group, "Idle grid rebuilt cables");
            cables.available(middle.getPos(), false);
            grid.flush();
            test.assertTrue(cables.port(start.east()) == null && !first.canReach(address), "Unavailable chunk carried traffic");
            cables.available(middle.getPos(), true);
            grid.flush();
            test.assertTrue(first.canReach(address), "Reactivated chunk did not reconnect");
            level.setBlock(start.east(), blue, 2);
            grid.flush();
            test.assertTrue(!first.canReach(address) && cables.port(far) == last, "Different colors linked across chunks");
            level.setBlock(start.east(), OCBlocks.CABLES.lightGray().get().defaultBlockState(), 2);
            grid.flush();
            test.assertTrue(first.canReach(address), "Universal cable did not bridge colors");
            cables.unload(middle.getPos());
            grid.flush();
            test.assertFalse(first.canReach(address), "Unloaded chunk still conducts");
            cables.load(middle);
            grid.flush();
            test.assertTrue(first.canReach(address) && cables.port(start) == first, "Reload missed existing endpoints");
        } finally {
            level.removeBlock(far.east(), false);
            for (var pos : fill) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            level.removeBlock(start, false);
            level.removeBlock(far, false);
        }
        test.succeed();
    }

    @GameTest
    public void removedCableCannotPublishANewDevice(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        cable(test, POS.east());
        pc.grid.flush();
        var events = new java.util.ArrayList<String>();
        var observer = pc.grid.network.addComputer(UUID.randomUUID(), (name, args) -> events.add(name));
        try {
            observer.connect(pc.port);
            test.destroyBlock(POS.east());
            driveMenu(test, POS.east(2), near(test));
            pc.grid.flush();
            test.assertTrue(events.isEmpty() && observer.components().isEmpty(), "Removed cable announced drive " + events);
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void replaceAdjacentCablesInOneTick(GameTestHelper test) {
        cable(test, POS);
        cable(test, POS.east());
        var level = test.getLevel();
        var pos = test.absolutePos(POS);
        var grid = LevelComputers.grid(level);
        grid.flush();
        var player = near(test);
        driveMenu(test, POS, player);
        driveMenu(test, POS.east(), player);
        var first = (DiskDriveEntity) level.getBlockEntity(pos);
        var second = (DiskDriveEntity) level.getBlockEntity(pos.east());
        grid.flush();
        test.assertTrue(first.port.canReach(second.port.address()), "Stale cable hid adjacent replacement devices");
        test.succeed();
    }

    @GameTest
    public void silentCableEdits(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var screen = ((TerminalMenu) terminal(test, POS.east(2), near(test), 2)).screen;
        var middle = test.absolutePos(POS.east());
        var level = test.getLevel();
        cable(test, POS.east());
        pc.grid.flush();
        test.assertTrue(pc.port.canReach(screen.address()), "Cable disconnected");
        var cable = level.getBlockState(middle);
        level.setBlock(middle, Blocks.AIR.defaultBlockState(), 2);
        pc.grid.flush();
        test.assertFalse(pc.port.canReach(screen.address()), "Silent block update left a ghost route");
        level.setBlock(middle, cable, net.minecraft.world.level.block.Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        pc.grid.flush();
        test.assertTrue(pc.port.canReach(screen.address()), "Missed silent insertion");
        test.succeed();
    }

    @GameTest
    public void cableLoopAndComponentLimit(GameTestHelper test) {
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        var parts = menu(pc, player);
        equip(parts);
        parts.getSlot(0).set(item("cpu_1"));
        cable(test, POS.east());
        cable(test, POS.south());
        cable(test, POS.south().east());
        // GPU, modem and EEPROM plus five independent screens of alternating tiers. Disk, floppy and tmp total 3/4.
        for (int x = 2; x <= 6; x++) terminal(test, POS.east(x), player, 2 - x % 2);
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        test.destroyBlock(POS.east());
        for (int i = 0; i < 8; i++) step(pc);
        test.assertTrue(pc.screen() == null, "Disconnected panel still visible");
        cable(test, POS.south().east(2));
        for (int i = 0; i < 12; i++) step(pc);
        test.assertTrue(pc.screen() != null, "Missing indirect connection");
        cable(test, POS.east());
        test.destroyBlock(POS.south());
        for (int i = 0; i < 8; i++) step(pc);
        test.assertTrue(pc.screen() != null, "Cutting one loop path broke discovery");
        terminal(test, POS.east(7), player, 1);
        for (int i = 0; i < 8; i++) step(pc);
        test.assertTrue(!pc.powered() && pc.error().equals("too many components"), "Live CPU limit: " + pc.error());
        pc.toggle();
        step(pc);
        test.assertTrue(!pc.powered() && pc.error().equals("too many components"), "Cold CPU limit");
        parts.getSlot(0).set(item("cpu_2"));
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void raidSurvivesTwoMissingDisksAndChunkReload(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        cable(test, POS.east());
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:raid"));
        test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "RAID controller missing");
        test.setBlock(POS.east(2), block);
        var pos = test.absolutePos(POS.east(2));
        var entity = level.getBlockEntity(pos);
        var menu = ((MenuProvider)entity).createMenu(1, player.getInventory(), player);
        for (int i = 0; i < 6; i++) {
            var disk = item("hard_drive_1");
            test.assertTrue(menu.getSlot(i).mayPlace(disk) && !menu.getSlot(i).mayPlace(item("eeprom")), "Wrong bay filter");
            menu.getSlot(i).set(disk);
            var id = disk.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY)
                    .copyTag().getStringOr("oc_id", "");
            var folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers/disks");
            test.assertTrue(Files.isRegularFile(folder.resolve(UUID.fromString(id) + ".ocdisk")), "Missing member image");
        }
        pc.grid.flush();
        var probe = pc.grid.network.addComputer(UUID.randomUUID(), (name,args) -> true);
        probe.connect(pc.port);
        var raid = probe.components().entrySet().stream().filter(e -> e.getValue().equals("raid")).findFirst().orElseThrow().getKey();
        var drive = UUID.fromString((String)probe.invoke(raid,"create",6)[0]);
        probe.invoke(drive, "writeByte", 1, 97);
        menu.getSlot(0).set(ItemStack.EMPTY);
        menu.getSlot(1).set(ItemStack.EMPTY);
        test.assertTrue("degraded".equals(probe.invoke(raid,"getStatus")[0]),"Expected degraded");
        probe.invoke(drive, "writeByte", 2, 98);
        menu.getSlot(0).set(item("hard_drive_1"));
        probe.invoke(raid, "rebuild", 1);
        tickDevice(entity);
        var saved = entity.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        var restored = BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
        level.setBlockEntity(restored);
        pc.grid.flush();
        test.assertTrue(probe.canReach(raid) && probe.canReach(drive), "Lost RAID addresses");
        test.assertTrue((double)probe.invoke(raid,"getRebuildProgress")[0] > 0, "Lost rebuild cursor");
        for (int i = 0; i < 500; i++) tickDevice(restored);
        test.assertTrue("degraded".equals(probe.invoke(raid,"getStatus")[0]),"Rebuild did not finish");
        test.assertTrue(probe.invoke(drive,"readByte",1)[0].equals(97) &&
                probe.invoke(drive,"readByte",2)[0].equals(98), "Lost RAID data");
        test.destroyBlock(POS.east(2));
        pc.grid.flush();
        test.assertFalse(probe.canReach(raid) || probe.canReach(drive), "Leaked RAID");
        probe.remove();
        test.succeed();
    }

    @GameTest
    public void relayIsolatesCablesAndRestoresPendingPackets(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var player = near(test);
        var a = place(test, POS, "computer_case_3");
        var b = place(test, POS.east(4), "computer_case_3");
        var pos = test.absolutePos(POS.east(2));
        cable(test, POS.east());
        cable(test, POS.east(3));
        test.setBlock(POS.east(2), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:relay")));
        var entity = level.getBlockEntity(pos);
        test.assertTrue(entity instanceof MenuProvider, "No relay inventory");
        var inventory = ((MenuProvider)entity).createMenu(1,player.getInventory(),player);
        for (int i=0;i<4;i++) {
            var upgrade = item(new String[]{"cpu_2","ram_4","hard_drive_3","wireless_network_card_1"}[i]);
            test.assertTrue(inventory.getSlot(i).mayPlace(upgrade) && !inventory.getSlot(i).mayPlace(item("eeprom")), "Wrong relay slot");
            inventory.getSlot(i).set(upgrade);
        }
        a.grid.flush();
        var graph = a.grid.network;
        var events = new java.util.ArrayList<String>();
        var left = graph.addComputer(UUID.randomUUID(),(name,args) -> true);
        var right = graph.addComputer(UUID.randomUUID(),(name,args) -> {
            if (name.equals("modem_message")) events.add((String)args[4]);
            return true;
        });
        left.connect(a.port);
        right.connect(b.port);
        var first = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        var second = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        for (var n : java.util.List.of(first,second))
            li.cil.oc.core.device.Modem.attach(n,li.cil.oc.core.device.Modem.Kind.WIRED,null,null);
        left.connect(first);
        right.connect(second);
        test.assertFalse(left.canReach(right.address()), "Relay joined component networks");
        var relay = left.components().entrySet().stream().filter(e -> e.getValue().equals("relay")).findFirst().orElseThrow().getKey();
        test.assertTrue(left.invoke(relay,"getStrength")[0].equals(16.0),"Radio not installed");
        right.invoke(second.address(),"open",42);
        left.invoke(first.address(),"broadcast",42,"queued");
        var saved = entity.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        var restored = BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
        level.setBlockEntity(restored);
        a.grid.flush();
        test.assertTrue(left.canReach(relay),"Lost relay address");
        tickDevice(restored);
        a.grid.update(level::isLoaded);
        test.assertTrue(events.isEmpty(),"Forwarded too soon");
        tickDevice(restored);
        a.grid.update(level::isLoaded);
        test.assertTrue(events.equals(java.util.List.of("queued")),"Lost or duplicated pending packet");
        test.assertTrue(((RelayEntity)restored).isActive(),"Relay did not flash");
        test.destroyBlock(POS.east(2));
        a.grid.flush();
        test.assertFalse(left.canReach(relay),"Stale relay");
        left.remove();
        right.remove();
        first.remove();
        second.remove();
        test.succeed();
    }

    private static <T extends BlockEntity> void tickDevice(T entity) {
        var level = entity.getLevel();
        var state = entity.getBlockState();
        var ticker = state.getTicker(level,entity.getType());
        ((net.minecraft.world.level.block.entity.BlockEntityTicker<T>)ticker).tick(level,entity.getBlockPos(),state,entity);
    }

    @GameTest
    public void remoteRedstoneSignalsWakeAcrossCableAndPersist(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var a = place(test,POS,"computer_case_3");
        var pos = test.absolutePos(POS.east(2));
        cable(test,POS.east());
        test.setBlock(POS.east(2),BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:redstone_io")));
        a.grid.flush();
        var events = new java.util.ArrayList<String>();
        var pc = a.grid.network.addComputer(UUID.randomUUID(),(name,args) -> {
            if (name.equals("redstone_changed")) events.add(args[1] + "/" + args[2] + "/" + args[3]);
            return true;
        });
        pc.connect(a.port);
        test.assertTrue(pc.components().containsValue("redstone"),"Missing redstone I/O");
        var id = pc.components().keySet().iterator().next();
        pc.invoke(id,"setOutput",3,9);
        test.assertTrue(level.getSignal(pos,Direction.NORTH) == 9 && level.getSignal(pos,Direction.SOUTH) == 0,"Wrong output face");
        pc.invoke(id,"setWakeThreshold",10);
        var saved = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess()));
        test.assertTrue(pc.invoke(id,"getOutput",3)[0].equals(9),"Lost redstone output");
        test.setBlock(POS.east(2).above(),Blocks.REDSTONE_BLOCK);
        test.assertTrue(events.contains("1/0/15"),"Missing rising edge " + events);
        test.assertTrue(a.powered(),"Remote wake failed");
        a.toggle();
        pc.remove();
        test.succeed();
    }

    @GameTest
    public void redstoneCardUsesCaseOrientationAndStopsOnRemoval(GameTestHelper test) {
        var level = test.getLevel();
        var player = near(test);
        var pc = place(test,POS,"computer_case_3");
        var display = terminal(test,POS.above(),player,2);
        keyboard(test,POS.above(2));
        equip(menu(pc,player));
        test.assertTrue(CaseSocket.CARD2.accepts(item("redstone_card"),3),"Missing redstone card");
        pc.parts.setItem(4,item("redstone_card"));
        pc.toggle();
        await(test,pc,"OpenOS",400);
        command(display,player,"rs front 7");
        await(test,pc,"out: 7",120);
        command(display,player,"lua");
        for(int i=0;i<80;i++) step(pc);
        command(display,player,"r=component.redstone; r.setOutput({[3]=12}); r.setWakeThreshold(10)");
        for(int i=0;i<100;i++) step(pc);
        var dir = pc.getBlockState().getValue(FACING).getOpposite();
        test.assertTrue(level.getSignal(pc.getBlockPos(),dir)==12,"Wrong front " + text(pc));
        pc.parts.removeItem(4,1);
        test.assertTrue(level.getSignal(pc.getBlockPos(),dir)==0,"Output remained high after unplug");
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void linkedCardsDeliverAndWakeWithoutCables(GameTestHelper test) {
        var player = near(test);
        var a = place(test, POS, "computer_case_3");
        var b = place(test, POS.east(3), "computer_case_3");
        var first = terminal(test, POS.above(), player, 2);
        var second = terminal(test, POS.east(3).above(), player, 2);
        keyboard(test, POS.above(2));
        keyboard(test, POS.east(3).above(2));
        var card = item("linked_card");
        var channel = UUID.randomUUID();
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,card,
                tag -> tag.store("oc_channel",net.minecraft.core.UUIDUtil.CODEC,channel));
        for (var pc : java.util.List.of(a,b)) {
            equip(menu(pc,player));
            pc.parts.setItem(3,card.copy());
            pc.parts.setItem(4,item("graphics_card_2"));
            pc.toggle();
            await(test,pc,"OpenOS",400);
        }
        command(first,player,"lua");
        command(second,player,"lua");
        for(int i=0;i<80;i++) {step(a); step(b);}
        command(second,player,"t=component.tunnel; t.setWakeMessage('up'); print(t.getChannel())");
        for(int i=0;i<80;i++) step(b);
        test.assertTrue(text(b).contains(channel.toString()),"Channel was not read from card " + text(b));
        command(second,player,"=select(6,require('event').pull(8,'modem_message'))");
        for(int i=0;i<30;i++) step(b);
        command(first,player,"component.tunnel.send('linked')");
        for(int i=0;i<80;i++) step(a);
        for(int i=0;i<80;i++) step(b);
        test.assertTrue(text(b).contains("\n\"linked\""),"Tunnel packet missing " + text(b));
        b.toggle();
        b = reload(test,b);
        command(first,player,"component.tunnel.send('up')");
        for(int i=0;i<80;i++) step(a);
        test.assertTrue(b.powered(),"Tunnel failed to wake a stopped case");
        b.toggle();
        a.toggle();
        test.succeed();
    }

    @GameTest
    public void wirelessComputers(GameTestHelper test) {
        var player = near(test);
        var a = place(test, POS, "computer_case_3");
        var b = place(test, POS.east(3), "computer_case_3");
        var first = terminal(test, POS.above(), player, 2);
        var second = terminal(test, POS.east(3).above(), player, 2);
        keyboard(test, POS.above(2));
        keyboard(test, POS.east(3).above(2));
        var low = item("wireless_network_card_1");
        var high = item("wireless_network_card_2");
        test.assertTrue(CaseSocket.CARD2.accepts(low, 1) && !CaseSocket.CARD2.accepts(high, 1)
                && CaseSocket.CARD2.accepts(high, 3), "Wireless card tiers");
        equip(menu(a, player));
        equip(menu(b, player));
        a.parts.setItem(4, low);
        b.parts.setItem(4, high);
        a.toggle();
        b.toggle();
        await(test, a, "OpenOS", 400);
        await(test, b, "OpenOS", 400);
        command(first, player, "lua");
        command(second, player, "lua");
        for (int i = 0; i < 80; i++) { step(a); step(b); }
        command(first, player, "m=component.modem; m.setStrength(3)");
        command(second, player, "m=component.modem; m.open(42); m.setStrength(37); m.setWakeMessage('rise')");
        for (int i = 0; i < 100; i++) { step(a); step(b); }
        b = reload(test, b);
        command(second, player, "=m.getStrength(),m.isOpen(42),m.getWakeMessage()");
        for (int i = 0; i < 100; i++) step(b);
        test.assertTrue(text(b).replaceAll("\\s+", " ").contains("37.0 true \"rise\" false"), "Lost radio state: " + text(b));
        command(second, player, "=select(6,require('event').pull(8,'modem_message'))");
        for (int i = 0; i < 30; i++) step(b);
        test.setBlock(POS.east(), Blocks.OBSIDIAN);
        command(first, player, "m.broadcast(42,'blocked')");
        for (int i = 0; i < 80; i++) step(a);
        test.destroyBlock(POS.east());
        command(first, player, "m.broadcast(42,'radio')");
        for (int i = 0; i < 80; i++) step(a);
        for (int i = 0; i < 80; i++) step(b);
        test.assertTrue(text(b).contains("\n\"radio\""), "Radio delivery: " + text(b));
        b.toggle();
        b = reload(test, b);
        var card = b.parts.removeItem(4, 1);
        command(first, player, "m.broadcast(99,'rise')");
        for (int i = 0; i < 80; i++) step(a);
        test.assertFalse(b.powered(), "Removed radio woke the case");
        b.parts.setItem(4, card);
        command(first, player, "m.broadcast(99,'rise')");
        for (int i = 0; i < 80; i++) step(a);
        test.assertTrue(b.powered(), "Wireless wake failed");
        await(test, b, "OpenOS", 400);
        b.toggle();
        a.toggle();
        test.succeed();
    }

    @GameTest
    public void wiredComputers(GameTestHelper test) {
        var player = near(test);
        var a = place(test, POS, "computer_case_3");
        var b = place(test, POS.east(2), "computer_case_3");
        equip(menu(a, player));
        equip(menu(b, player));
        var first = (TerminalMenu) terminal(test, POS.above(), player, 2);
        var second = (TerminalMenu) terminal(test, POS.above().east(2), player, 2);
        keyboard(test, POS.above(2));
        keyboard(test, POS.above(2).east(2));
        a.toggle();
        b.toggle();
        await(test, a, "OpenOS", 400);
        await(test, b, "OpenOS", 400);
        command(first, player, "lua");
        command(second, player, "lua");
        for (int i = 0; i < 80; i++) { step(a); step(b); }
        cable(test, POS.east());
        for (int i = 0; i < 30; i++) { step(a); step(b); }
        command(second, player, "component.modem.open(42)");
        for (int i = 0; i < 40; i++) step(b);
        command(second, player, "=select(6,require('event').pull(4,'modem_message'))");
        for (int i = 0; i < 30; i++) step(b);
        command(first, player, "component.modem.broadcast(42,'across')");
        for (int i = 0; i < 80; i++) step(a);
        for (int i = 0; i < 80; i++) step(b);
        test.assertTrue(text(second.screen.display).contains("\n\"across\""), "No modem delivery: " + text(second.screen.display));
        command(first, player, "n=0; for _ in component.list('gpu') do n=n+1 end; print(n)");
        for (int i = 0; i < 80; i++) step(a);
        test.assertTrue(text(first.screen.display).contains("\n1\n"), "Remote hardware leaked: " + text(first.screen.display));
        var level = test.getLevel();
        var pos = a.getBlockPos();
        var saved = a.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        command(second, player, "=12345+6");
        for (int i = 0; i < 80; i++) step(b);
        test.assertTrue(text(second.screen.display).contains("12351"), "Remaining computer lost its terminal");
        a = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess());
        level.setBlockEntity(a);
        step(a);
        test.assertTrue(text(second.screen.display).contains("12351"), "A stale checkpoint rolled back another computer's screen");
        command(first, player, "component.modem.setWakeMessage('wake',true)");
        for (int i = 0; i < 80; i++) step(a);
        a.toggle();
        test.assertTrue(b.powered() && text(second.screen.display).contains("across"), "Closing peer blanked an independent terminal");
        command(second, player, "component.modem.broadcast(7,'wake',1)");
        for (int i = 0; i < 80; i++) step(b);
        test.assertTrue(a.powered(), "Wired wake failed");
        a.toggle();
        b.toggle();
        test.succeed();
    }

    @GameTest
    public void reconnectScreen(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        equip(menu(pc, player));
        var pos = POS.above(2);
        cable(test, POS.above());
        var terminal = (TerminalMenu) terminal(test, pos, player, 2);
        keyboard(test, pos.above());
        pc.toggle();
        await(test, pc, "OpenOS", 400);
        var level = test.getLevel();
        var registries = level.registryAccess();
        var data = terminal.screen.saveWithFullMetadata(registries);
        terminal.screen.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, data));
        command(terminal, player, "echo retained");
        await(test, pc, "\nretained\n", 100);
        var before = text(pc);

        // Cut the network without breaking the screen.
        test.destroyBlock(POS.above());
        for (int i = 0; i < 10; i++) step(pc);
        test.assertTrue(pc.screen() == null && !terminal.clickMenuButton(player, 321), "Detached screen accepted input");
        var frame = terminal.screen.getUpdateTag(test.getLevel().registryAccess()).getByteArray("display").orElseThrow();
        var detached = CaseFrame.decode(frame);
        test.assertTrue(detached != null && text(detached).equals(before), "Disconnect erased the visible frame");
        cable(test, POS.above());
        for (int i = 0; i < 40; i++) step(pc);
        test.assertTrue(text(pc).equals(before), "Reconnecting the same screen erased the terminal");
        command(terminal, player, "echo resumed");
        await(test, pc, "\nresumed\n", 100);
        test.assertTrue(text(pc).contains("\nretained\n"), "New output overwrote the old terminal");

        // The screen's chunk can reload while the computer is still running.
        test.destroyBlock(POS.above());
        for (int i = 0; i < 10; i++) step(pc);
        var absolute = terminal.screen.getBlockPos();
        var saved = terminal.screen.saveWithFullMetadata(registries);
        level.removeBlockEntity(absolute);
        var panel = (ScreenEntity) BlockEntity.loadStatic(absolute, level.getBlockState(absolute), saved, registries);
        level.setBlockEntity(panel);
        panel.grid.flush();
        var restored = CaseFrame.decode(panel.getUpdateTag(registries).getByteArray("display").orElseThrow());
        test.assertTrue(restored != null && text(restored).contains("\nresumed\n"), "Detached screen lost its saved frame");
        cable(test, POS.above());
        for (int i = 0; i < 40; i++) step(pc);
        test.assertTrue(text(pc).contains("\nresumed\n"), "Reattach erased the reloaded screen");

        test.destroyBlock(pos);
        for (int i = 0; i < 10; i++) step(pc);
        terminal(test, pos, player, 2);
        for (int i = 0; i < 40; i++) step(pc);
        test.assertTrue(pc.screen() != null && text(pc).isBlank(), "Replacement inherited the old terminal");
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void keyboardOnlyJoinsThroughAScreen(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        keyboard(test, POS.above());
        pc.grid.flush();
        var key = test.getBlockEntity(POS.above(), WiredEntity.class);
        test.assertFalse(pc.port.canReach(key.port.address()), "Keyboard connected directly to case");
        cable(test, POS.above().east());
        pc.grid.flush();
        var wire = test.absolutePos(POS.above().east());
        test.assertFalse(pc.grid.cables.port(wire).canReach(key.port.address()), "Cable connected to standalone keyboard");
        var display = ((TerminalMenu) terminal(test, POS.above().west(), near(test), 2)).screen;
        pc.grid.flush();
        test.assertTrue(display.hasKeyboard() && display.port.canReach(key.port.address()), "Missing adjacent keyboard");
        test.assertFalse(pc.port.canReach(key.port.address()), "Keyboard bridged the case and screen");
        test.destroyBlock(POS.above().west());
        pc.grid.flush();
        test.assertFalse(pc.port.canReach(key.port.address()), "Detached keyboard remained connected");
        test.succeed();
    }

    @GameTest
    public void sharedKeyboardNeedsADirectConnection(GameTestHelper test) throws Exception {
        var player = near(test);
        var key = POS.east().above();
        var base = (TerminalMenu) terminal(test, key.below(), player, 2);
        var side = (TerminalMenu) terminal(test, key.east(), player, 2);
        var rear = (TerminalMenu) terminal(test, key.south(), player, 2);
        cable(test, key.west());
        var remote = (TerminalMenu) terminal(test, key.west(2), player, 2);
        cable(test, key.below().south());
        test.setBlock(key, BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                .defaultBlockState().setValue(FACE, AttachFace.FLOOR).setValue(FACING, Direction.NORTH));
        var keyboard = test.getBlockEntity(key, WiredEntity.class).port.address().toString();
        var input = new java.util.ArrayList<String>();
        var observer = base.screen.grid.network.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("key_down") || name.equals("key_up")) input.add(name + ":" + args[0]);
            return true;
        });
        try {
            base.screen.grid.flush();
            observer.connect(base.screen.port);
            test.assertTrue(base.screen.hasKeyboard() && side.screen.hasKeyboard(), "Only one adjacent screen found the keyboard");
            for (var menu : java.util.List.of(base, side)) {
                var keys = observer.invoke(menu.screen.address(), "getKeyboards")[0];
                test.assertTrue(keys.equals(java.util.List.of(keyboard)), "Missing shared keyboard: " + keys);
                input.clear();
                test.assertTrue(menu.clickMenuButton(player, 321), "Adjacent screen rejected input");
                test.assertTrue(input.equals(java.util.List.of("key_down:" + keyboard, "key_up:" + keyboard)),
                        "Unexpected keyboard events: " + input);
            }
            test.assertFalse(observer.components().containsKey(remote.screen.address()), "Cable joined through keyboard");
            test.assertBlockProperty(key.west(), CableBlock.side(Direction.EAST), Connection.NONE);
            // Give the remote terminal a real path to the network via the base screen.
            cable(test, key.west().below());
            base.screen.grid.flush();
            for (var menu : java.util.List.of(rear, remote)) {
                var keys = observer.invoke(menu.screen.address(), "getKeyboards")[0];
                test.assertTrue(keys.equals(java.util.List.of()) && !menu.screen.hasKeyboard(), "Indirect keyboard attached");
                test.assertFalse(menu.clickMenuButton(player, 321), "Indirect keyboard accepted input");
            }
            var second = key.east().above();
            keyboard(test, second);
            var other = test.getBlockEntity(second, WiredEntity.class).port.address().toString();
            input.clear();
            test.assertTrue(side.clickMenuButton(player, 321), "Two keyboards rejected input");
            test.assertTrue(input.equals(java.util.List.of("key_down:" + keyboard, "key_down:" + other,
                    "key_up:" + keyboard, "key_up:" + other)), "Expected one event per adjacent keyboard: " + input);
            test.destroyBlock(second);
            test.destroyBlock(key);
            test.assertFalse(base.screen.hasKeyboard() || side.screen.hasKeyboard(), "Removed keyboard remained attached");
            test.assertFalse(side.clickMenuButton(player, 321), "Removed keyboard accepted input");
        } finally {
            observer.remove();
        }
        test.succeed();
    }

    @GameTest
    public void separateScreens(GameTestHelper test) {
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        var parts = menu(pc, player);
        equip(parts);
        var primary = (TerminalMenu) terminal(test, POS.above(), player, 2);
        var extra = (TerminalMenu) terminal(test, POS.east(), player, 1);
        var registries = test.getLevel().registryAccess();
        var saved = primary.screen.saveWithFullMetadata(registries);
        var restored = (ScreenEntity) BlockEntity.loadStatic(primary.screen.getBlockPos(),
                primary.screen.getBlockState(), saved, registries);
        test.assertTrue(restored != null && restored.address().equals(primary.screen.address()), "Lost screen address");
        // A structure copy carries the original block entity data.
        extra.screen.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
        test.setBlock(POS.north(), Blocks.STONE);
        test.setBlock(POS.north().above(), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                .defaultBlockState().setValue(FACE, AttachFace.FLOOR).setValue(FACING, Direction.SOUTH));
        parts.clickMenuButton(player, 0);
        step(pc);
        test.assertTrue(pc.powered() && !primary.screen.address().equals(extra.screen.address()),
                "Cloned screen broke machine: " + pc.error());
        test.assertTrue(primary.screen.display.width() == 80 && extra.screen.display.width() == 50, "Shared display");
        test.assertTrue(primary.clickMenuButton(player, 321), "Front keyboard rejected");
        test.assertFalse(extra.clickMenuButton(player, 321), "Keyboard leaked to another screen");
        place(test, POS.above(2), "computer_case");
        test.assertTrue(primary.clickMenuButton(player, 321), "Adjacent unpowered case stole keyboard");
        for (int i = 0; i < 5; i++) step(pc);
        test.assertTrue(primary.screen.display != null && extra.screen.display != null, "Adjacent case disconnected a screen");
        test.destroyBlock(POS.above(2));
        for (int i = 0; i < 5; i++) step(pc);
        test.assertTrue(primary.clickMenuButton(player, 321), "Screen did not reconnect");
        parts.clickMenuButton(player, 0);
        test.assertTrue(primary.screen.display == null && extra.screen.display == null, "Shutdown left stale output");
        test.succeed();
    }

    @GameTest
    public void idleTerminalWakesBetweenServerTicks(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var inactive = new ComputerCaseEntity(pc.getBlockPos().offset(100000, 0, 0), pc.getBlockState());
        inactive.setLevel(test.getLevel());
        test.assertTrue(inactive.paused(), "Worker runs outside ticking chunks");
        test.assertFalse(pc.paused(), "Loaded case cannot run");
        var player = near(test);
        equip(menu(pc, player));
        var terminal = (TerminalMenu) terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        for (int i = 0; i < 10; i++) step(pc);
        long tick = pc.uptime();
        test.assertTrue(terminal.clickMenuButton(player, 256 + 'z'), "Key rejected");
        test.assertTrue(text(pc).endsWith("/home # z"), "No output between ticks: " + text(pc));
        test.assertTrue(pc.uptime() == tick, "Input created an extra tick");
        var packet = terminal.screen.getUpdateTag(test.getLevel().registryAccess());
        test.assertTrue(java.util.Arrays.equals(CaseFrame.encode(pc.screen()), packet.getByteArray("display").orElseThrow()),
                "Worker result not published");
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void concurrentOpenOSTerminals(GameTestHelper test) {
        record Station(ComputerCaseEntity pc, Player player, TerminalMenu terminal, String token) {}
        var stations = new java.util.ArrayList<Station>();
        for (int i = 0; i < 64; i++) {
            // Keep each station on an independent network.
            var pos = new BlockPos(i % 4 * 2, 1 + i / 16 * 4, i / 4 % 4 * 2);
            var pc = place(test, pos, "computer_case_3");
            var player = test.makeMockPlayer(GameType.SURVIVAL);
            var at = test.absolutePos(pos);
            player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            equip(menu(pc, player));
            var display = (TerminalMenu) terminal(test, pos.above(), player, 2);
            keyboard(test, pos.above(2));
            pc.clock = () -> pc.uptime() * 50_000_000L;
            stations.add(new Station(pc, player, display, "station" + i));
            pc.toggle();
        }
        stations.getFirst().pc.grid.flush();
        // GameTest fast-forwards time. Queue the entire batch before waiting on any worker.
        int sentAt = 0;
        for (int tick = 1; tick <= 500; tick++) {
            for (var station : stations) station.pc.tick();
            for (var station : stations) {
                station.pc.awaitExecution();
                test.assertTrue(station.pc.powered(), station.token + " stopped " + station.pc.error());
            }
            if (tick % 5 != 0) continue;
            boolean ready = true;
            for (var station : stations) {
                var tag = station.terminal.screen.getUpdateTag(test.getLevel().registryAccess());
                var screen = CaseFrame.decode(tag.getByteArray("display").orElseThrow());
                String expected = sentAt == 0 ? "/home #" : "\n" + station.token + "\n/home #";
                if (screen == null || !text(screen).endsWith(expected)) {
                    if (tick == 500) test.fail(station.token + " stalled " + text(station.pc));
                    ready = false;
                    break;
                }
            }
            if (!ready) continue;
            if (sentAt == 0) {
                sentAt = tick;
                for (var station : stations) command(station.terminal, station.player, "echo " + station.token);
            } else {
                OpenComputers.LOGGER.info("64 OpenOS terminals ready at tick {}, all echoed in {} ticks",
                        sentAt, tick - sentAt);
                for (var station : stations) station.pc.toggle();
                test.succeed();
                return;
            }
        }
        test.fail("Concurrent terminals never finished");
    }

    @GameTest
    public void terminalLatency(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        var parts = menu(pc, player);
        equip(parts);
        parts.getSlot(0).set(item("cpu_3"));
        parts.getSlot(1).set(item("ram_6"));
        parts.getSlot(2).set(item("ram_6"));
        parts.getSlot(3).set(item("graphics_card_3"));
        var terminal = (TerminalMenu) terminal(test, POS.above(), player, 3);
        keyboard(test, POS.above(2));
        parts.clickMenuButton(player, 0);
        for (int i = 0; i < 500 && !text(pc).endsWith("/home #"); i++) step(pc);
        test.assertTrue(text(pc).endsWith("/home #"), "No shell: " + text(pc));
        long boot = pc.uptime();
        for (int i = 0; i < 10; i++) step(pc);
        String input = "echo abcdefghij";
        for (char key : input.toCharArray()) test.assertTrue(terminal.clickMenuButton(player, 256 + key), "Key rejected");
        long start = pc.uptime();
        while (pc.uptime() - start < 80 && pc.powered() && !text(pc).contains(input)) step(pc);
        long typing = pc.uptime() - start;
        var packet = terminal.screen.getUpdateTag(test.getLevel().registryAccess());
        test.assertTrue(java.util.Arrays.equals(CaseFrame.encode(pc.screen()), packet.getByteArray("display").orElseThrow()),
                "Screen update lagged behind the machine");
        terminal.clickMenuButton(player, 269);
        start = pc.uptime();
        while (pc.uptime() - start < 100 && pc.powered() && !text(pc).endsWith("/home #")) step(pc);
        OpenComputers.LOGGER.info("OpenOS ticks: boot {}, typing {}, echo {}", boot, typing, pc.uptime() - start);
        test.assertTrue(text(pc).contains("\nabcdefghij\n/home #"), "Lost input: " + text(pc));
        test.assertTrue(typing <= 8, "Queued input took " + typing + " ticks");
        parts.clickMenuButton(player, 0);
        test.succeed();
    }

    private static ComputerCaseEntity reload(GameTestHelper test, ComputerCaseEntity pc) {
        var level = test.getLevel();
        var registries = level.registryAccess();
        var saved = pc.saveWithFullMetadata(registries);
        var pos = pc.getBlockPos();
        level.removeBlockEntity(pos);
        var restored = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, registries);
        level.setBlockEntity(restored);
        step(restored);
        return restored;
    }

    @GameTest
    public void suspendedNetworkAndReloadDelay(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        equip(menu(pc, player));
        cable(test, POS.east());
        var terminal = (TerminalMenu) terminal(test, POS.east(2), player, 2);
        keyboard(test, POS.east(2).above());
        for (int i = 3; i <= 8; i++) terminal(test, POS.east(i), player, 2 - i % 2);
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        command(terminal, player, "echo suspended");
        await(test, pc, "\nsuspended\n", 100);
        var level = test.getLevel();
        var registries = level.registryAccess();
        var pos = pc.getBlockPos();
        var saved = pc.saveWithFullMetadata(registries);
        long ticks = pc.uptime();
        var graph = pc.componentNetwork();
        level.removeBlockEntity(pos);
        test.assertTrue(terminal.screen.display != null && text(terminal.screen.display).contains("suspended"),
                "Suspending the case erased a loaded screen");
        test.assertTrue(!graph.contains(pc.address()) && !terminal.clickMenuButton(player, 321),
                "Unloaded computer remained reachable");
        var resumed = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, registries);
        level.setBlockEntity(resumed);
        step(resumed);
        test.assertTrue(resumed.uptime() == ticks + 1 && text(resumed).contains("suspended"), "Lost checkpoint");
        test.assertTrue(terminal.clickMenuButton(player, 256 + 'e'), "Reloaded network ignored input");
        for (int i = 0; i < 4; i++) step(resumed);
        test.assertTrue(text(resumed).endsWith("/home #"), "Guest ran before the network settled: " + text(resumed));
        command(terminal, player, "cho awake");
        await(test, resumed, "\nawake\n", 100);

        // Unload only the intervening cable, retaining its block state and both endpoints.
        var middle = pos.east();
        var chunk = level.getChunkAt(middle);
        resumed.grid.cables.unload(chunk.getPos());
        step(resumed);
        test.assertTrue(resumed.screen() == null && !terminal.clickMenuButton(player, 321), "Unloaded wire carried input");
        resumed.grid.cables.load(chunk);
        step(resumed);
        test.assertTrue(text(resumed).contains("suspended"), "Loaded wire lost the screen");

        // The case can resume before the cable's chunk.
        for (int i = 0; i < 80; i++) step(resumed);
        saved = resumed.saveWithFullMetadata(registries);
        level.removeBlockEntity(pos);
        resumed.grid.cables.unload(chunk.getPos());
        resumed = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, registries);
        level.setBlockEntity(resumed);
        step(resumed);
        test.assertTrue(resumed.screen() == null, "Unloaded wire still visible");
        // An autosave while the wire is missing must preserve the GPU's binding too.
        resumed = reload(test, resumed);
        resumed.grid.cables.load(chunk);
        for (int i = 0; i < 15; i++) step(resumed);
        command(terminal, player, "echo late");
        await(test, resumed, "\nlate\n", 150);
        resumed.toggle();
        test.succeed();
    }

    @GameTest
    public void copiedBlockCannotReplaceRunningCheckpoint(GameTestHelper test) throws IOException {
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        var menu = menu(pc, player);
        equip(menu);
        menu.getSlot(6).set(ItemStack.EMPTY); // No disk lock to protect the original.
        pc.toggle();
        step(pc);
        var registries = test.getLevel().registryAccess();
        var tag = pc.saveWithFullMetadata(registries);
        var copy = place(test, POS.east(), "computer_case_3");
        copy.toggle();
        copy.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, tag));
        step(copy);
        test.assertFalse(copy.powered(), "A copied case has control of the original checkpoint");
        test.assertTrue(pc.load(pc.address(), "lua").isPresent(), "Original lost its checkpoint");
        pc.toggle();
        test.assertTrue(pc.load(pc.address(), "lua").isEmpty(), "Stale state after shutdown");
        test.succeed();
    }

    @GameTest
    public void damagedCheckpoint(GameTestHelper test) throws IOException {
        var pc = place(test, POS, "computer_case_3");
        equip(menu(pc, near(test)));
        pc.toggle();
        step(pc);
        var registries = test.getLevel().registryAccess();
        var tag = pc.saveWithFullMetadata(registries);
        test.assertTrue(tag.contains("checkpoint"), "Missing server checkpoint");
        var file = test.getLevel().getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers")
                .resolve(tag.read("checkpoint", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() + ".ocstate");
        Files.write(file, new byte[]{1, 2});
        var level = test.getLevel();
        var pos = pc.getBlockPos();
        level.removeBlockEntity(pos);
        var restored = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), tag, registries);
        level.setBlockEntity(restored);
        step(restored);
        test.assertTrue(!restored.powered() && !restored.error().isBlank(), "Silent cold boot after damage");
        test.assertTrue(restored.error().contains("checkpoint"), restored.error());
        test.assertTrue(Files.size(file) == 2, "Damaged checkpoint overwritten");
        restored.toggle();
        step(restored);
        test.assertTrue(restored.uptime() == 1, "Could not start manually after damage");
        restored.toggle();
        test.succeed();
    }

    @GameTest
    public void guestShutdownInvalidatesCheckpointBeforeTheFollowingTick(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        equip(menu(pc, player));
        var terminal = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        var registries = test.getLevel().registryAccess();
        test.assertTrue(pc.saveWithFullMetadata(registries).contains("checkpoint"), "No running checkpoint");
        command(terminal, player, "shutdown");
        for (int i = 0; i < 200 && pc.state() != Machine.State.STOPPED; i++) step(pc);
        test.assertTrue(pc.state() == Machine.State.STOPPED, "Guest did not stop");
        test.assertFalse(pc.saveWithFullMetadata(registries).contains("checkpoint"), "Stale live checkpoint");
        test.assertFalse(pc.powered(), "Guest shutdown still lit");
        test.succeed();
    }

    @GameTest
    public void resumeOpenOS(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        var parts = menu(pc, player);
        equip(parts);
        var terminal = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        parts.clickMenuButton(player, 0);
        await(test, pc, "OpenOS", 500);
        command(terminal, player, "echo retained > /tmp/session");
        await(test, pc, "echo retained", 200);
        command(terminal, player, "lua");
        for (int i = 0; i < 100; i++) step(pc);
        command(terminal, player, "a=42; f=assert(io.open('/tmp/session')); component.modem.open(333)");
        for (int i = 0; i < 100; i++) step(pc);
        String before = text(pc);
        test.assertTrue(before.endsWith("lua>"), before);
        long elapsed = pc.uptime();
        pc = reload(test, pc);
        test.assertTrue(pc.uptime() == elapsed + 1, "Case rebooted instead of resuming: " + pc.error());
        test.assertTrue(text(pc).contains("/tmp/session"), "Lost display");
        command(terminal, player, "=a+1,f:read(),component.modem.isOpen(333)");
        for (int i = 0; i < 100; i++) step(pc);
        test.assertTrue(text(pc).replaceAll("\\s+", " ").endsWith("43 \"retained\" true lua>"), text(pc));
        pc.toggle();
        pc.toggle();
        step(pc);
        test.assertTrue(pc.uptime() == 1 && !text(pc).contains("lua>"), "Manual power cycle resumed stale VM");
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void finiteCasePower(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var unlimited = OCConfig.UNLIMITED_POWER.get();
        int supply = OCConfig.ENERGY_PER_TICK.get();
        try {
            OCConfig.UNLIMITED_POWER.set(false);
            OCConfig.ENERGY_PER_TICK.set(0);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            equip(menu(pc, near(test)));
            pc.toggle();
            step(pc);
            test.assertTrue(!pc.powered() && pc.error().equals("not enough energy"), "Empty case started " + pc.error());
            OCConfig.ENERGY_PER_TICK.set(5);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            pc.tick();
            OCConfig.ENERGY_PER_TICK.set(0);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            pc.toggle();
            step(pc);
            test.assertTrue(pc.powered(), "Could not start after charging " + pc.error());
            for (int i = 0; i < 40 && pc.powered(); i++) step(pc);
            test.assertTrue(!pc.powered() && pc.error().endsWith("not enough energy"), "Did not run out " + pc.error());
        } finally {
            OCConfig.UNLIMITED_POWER.set(unlimited);
            OCConfig.ENERGY_PER_TICK.set(supply);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void liveHardware(GameTestHelper test) {
        var pc = place(test, POS, "computer_case_3");
        var player = near(test);
        var parts = menu(pc, player);
        equip(parts);
        var terminal = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        pc.toggle();
        await(test, pc, "OpenOS", 500);
        command(terminal, player, "echo retained > /tmp/session");
        await(test, pc, "echo retained", 200);
        long elapsed = pc.uptime();
        var disk = parts.getSlot(6).remove(1);
        parts.getSlot(7).set(disk);
        parts.getSlot(6).set(item("hard_drive_2"));
        parts.getSlot(4).remove(1);
        parts.getSlot(2).remove(1);
        var chip = parts.getSlot(8).remove(1);
        test.assertTrue(chip.get(DataComponents.CUSTOM_DATA).copyTag().contains("oc_chip"), "Lost EEPROM");
        pc = reload(test, pc);
        test.assertTrue(pc.uptime() == elapsed + 1, "Restarted on edit " + pc.error());
        parts = menu(pc, player);
        parts.getSlot(8).set(chip);
        command(terminal, player, "cat /tmp/session");
        await(test, pc, "retained\n/home #", 250);
        command(terminal, player, "fdisk drives");
        await(test, pc, "2097152", 250);
        var monitor = test.getBlockEntity(POS.above(), ScreenEntity.class);
        parts.getSlot(1).remove(1);
        test.assertTrue(monitor.display != null && text(monitor.display).contains("Unrecoverable Error"),
                "Case cleanup discarded the crash screen");
        test.assertTrue(monitor.display.cell(1,1).background() == 0x0000ff, "Expected blue crash screen");
        test.assertTrue(!pc.powered() && pc.error().equals("no RAM"), "Last RAM removed " + pc.error());
        parts.getSlot(1).set(item("ram_4"));
        pc.toggle();
        step(pc);
        test.assertTrue(pc.powered(), pc.error());
        test.assertFalse(parts.quickMoveStack(player, 0).isEmpty(), "Cannot remove CPU");
        test.assertTrue(monitor.display == null, "Normal CPU stop retained crash screen");
        test.assertTrue(!pc.powered() && pc.error().isEmpty(), "CPU removal failed");
        pc.toggle();
        step(pc);
        test.assertTrue(pc.error().equals("no CPU"), pc.error());
        test.succeed();
    }

    private static AbstractContainerMenu driveMenu(GameTestHelper test, BlockPos pos, Player player) {
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:disk_drive"));
        test.assertTrue(block != Blocks.AIR, "External drive missing");
        test.setBlock(pos, block);
        return ((MenuProvider) test.getLevel().getBlockEntity(test.absolutePos(pos)))
                .createMenu(1, player.getInventory(), player);
    }

    @GameTest
    public void externalInstaller(GameTestHelper test) {
        var player = near(test);
        var pc = place(test, POS, "computer_case");
        var parts = menu(pc, player);
        parts.getSlot(0).set(item("cpu_1"));
        parts.getSlot(1).set(item("ram_2"));
        parts.getSlot(2).set(item("ram_2"));
        parts.getSlot(3).set(item("graphics_card_1"));
        parts.getSlot(6).set(item("hard_drive_1"));
        parts.getSlot(8).set(item("eeprom"));
        var display = terminal(test, POS.above(), player, 1);
        keyboard(test, POS.above(2));
        cable(test, POS.east());
        var drive = driveMenu(test, POS.east(2), player);
        test.assertTrue(!drive.getSlot(0).mayPlace(item("hard_drive_1")) &&
                drive.getSlot(0).mayPlace(item("openos_disk")), "Wrong drive filter");
        drive.getSlot(1).set(item("openos_disk"));
        drive.quickMoveStack(player, 1);
        test.assertTrue(drive.getSlot(0).hasItem(), "Shift insert failed");
        pc.toggle();
        await(test, pc, "OpenOS", 1100);
        command(display, player, "install");
        await(test, pc, "Installation complete!", 6500);
        pc.toggle();
        drive.quickMoveStack(player, 0);
        test.assertFalse(drive.getSlot(0).hasItem(), "Shift removal failed");
        pc.toggle();
        await(test, pc, "OpenOS", 1100);
        test.assertFalse(text(pc).contains("/home is temporary"), "Failed to install to internal HDD");
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void resumeRaidFile(GameTestHelper test) throws Exception {
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        equip(menu(pc, player));
        var display = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        test.setBlock(POS.east(), OCBlocks.RAID.get());
        var raid = test.getBlockEntity(POS.east(), RaidEntity.class);
        var menu = raid.createMenu(1, player.getInventory(), player);
        menu.getSlot(0).set(item("hard_drive_1"));
        menu.getSlot(1).set(item("hard_drive_1"));
        test.assertTrue(menu.clickMenuButton(player, 2), "Cannot create mirror");
        var probe = pc.grid.network.addComputer(UUID.randomUUID(), (name,args) -> true);
        probe.connect(raid.port);
        var storage = probe.components().entrySet().stream().filter(e -> e.getValue().equals("storage")).findFirst().orElseThrow().getKey();
        var volume = (String)probe.invoke(storage, "format", 1, 2047, "mirror")[0];
        probe.remove();
        pc.toggle();
        await(test, pc, "OpenOS", 600);
        command(display, player, "lua");
        for (int i = 0; i < 100; i++) step(pc);
        command(display, player, "fs=component.proxy('" + volume + "')");
        for (int i = 0; i < 100; i++) step(pc);
        command(display, player, "h=assert(fs.open('note','w'));fs.write(h,'test')");
        for (int i = 0; i < 100; i++) step(pc);
        command(display, player, "=fs.seek(h,'cur',0)");
        for (int i = 0; i < 100; i++) step(pc);
        test.assertTrue(text(pc).endsWith("4\nlua>"), "Cannot use RAID file " + text(pc));
        pc = reload(test, pc);
        command(display, player, "=fs.seek(h,'cur',0)");
        for (int i = 0; i < 100; i++) step(pc);
        test.assertTrue(text(pc).endsWith("4\nlua>"), "RAID descriptor lost on resume " + text(pc));
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void resumeExternalFile(GameTestHelper test) {
        var player = near(test);
        var pc = place(test, POS, "computer_case_3");
        var parts = menu(pc, player);
        equip(parts);
        var display = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        var drive = driveMenu(test, POS.east(), player);
        drive.getSlot(0).set(parts.getSlot(9).remove(1));
        pc.toggle();
        await(test, pc, "OpenOS", 600);
        command(display, player, "lua");
        for (int i = 0; i < 100; i++) step(pc);
        command(display, player, "d=component.disk_drive; fs=component.proxy(d.media())");
        for (int i = 0; i < 100; i++) step(pc);
        command(display, player, "h=assert(fs.open('init.lua')); first=fs.read(h,4)");
        for (int i = 0; i < 100; i++) step(pc);
        pc = reload(test, pc);
        command(display, player, "=fs.seek(h,'cur',0)");
        for (int i = 0; i < 100; i++) step(pc);
        test.assertTrue(text(pc).endsWith("4\nlua>"), "External descriptor lost on resume " + text(pc));
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void lockedExternalFloppyRemainsRecoverable(GameTestHelper test) throws Exception {
        var player = near(test);
        var first = driveMenu(test, POS, player).getSlot(0);
        var second = driveMenu(test, POS.east(), player).getSlot(0);
        first.set(item("floppy_disk"));
        second.set(first.getItem().copy());
        var drive = test.getBlockEntity(POS.east(), DiskDriveEntity.class);
        var pc = drive.grid.network.addComputer(UUID.randomUUID(), (name, args) -> true);
        try {
            pc.connect(drive.port);
            var id = drive.port.address();
            test.assertTrue(pc.invoke(id, "media")[0] == null, "Mounted a locked image twice");
            var mount = drive.mount;
            var disk = second.getItem();
            second.setByPlayer(ItemStack.EMPTY);
            test.assertTrue(!disk.isEmpty() && !mount.equals(drive.mount), "Failed mount ignored physical ejection");
            first.remove(1);
            second.set(disk);
            test.assertTrue(pc.invoke(id, "media")[0] != null, "Drive could not retry after unlock");
            test.destroyBlock(POS.east());
            test.assertItemEntityCountIs(item("floppy_disk").getItem(), POS.east(), 2, 1);
            test.assertTrue(pc.components().isEmpty(), "Broken drive leaked a component");
        } finally {
            pc.remove();
        }
        test.succeed();
    }

    @GameTest
    public void externalDiskSwap(GameTestHelper test) throws Exception {
        var player = near(test);
        var drive = driveMenu(test, POS, player);
        var block = test.getBlockEntity(POS, WiredEntity.class);
        var level = test.getLevel();
        var pos = block.getBlockPos();
        var state = block.getBlockState();
        var pc = block.grid.network.addComputer(UUID.randomUUID(), (ev, args) -> true);
        try {
            pc.connect(block.port);
            var id = block.port.address();
            test.assertTrue((boolean) pc.invoke(id, "isEmpty")[0], "Drive should start empty");
            drive.getSlot(0).set(item("floppy_disk"));
            var disk = UUID.fromString((String) pc.invoke(id, "media")[0]);
            var handle = pc.invoke(disk, "open", "note", "w")[0];
            pc.invoke(disk, "write", handle, "kept");
            test.assertTrue(state.getAnalogOutputSignal(level, pos, Direction.NORTH) == 15, "Comparator off");
            var tag = block.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            test.assertTrue(pc.components().isEmpty(), "Unloaded drive still visible");
            var copy = (WiredEntity) BlockEntity.loadStatic(pos, state, tag, level.registryAccess());
            level.setBlockEntity(copy);
            pc.connect(copy.port);
            test.assertTrue(disk.toString().equals(pc.invoke(id, "media")[0]), "Media identity lost");
            test.assertTrue(pc.invoke(disk, "write", handle, "bad")[0] == null, "Old handle survived");
            var reader = pc.invoke(disk, "open", "note")[0];
            test.assertTrue(new String((byte[]) pc.invoke(disk, "read", reader, 4)[0]).equals("kept"), "Lost data");
            test.assertTrue((boolean) pc.invoke(id, "eject", 0.5)[0] && !pc.components().containsKey(disk)
                    && state.getAnalogOutputSignal(level, pos, Direction.NORTH) == 0, "Eject failed");
            test.assertItemEntityCountIs(item("floppy_disk").getItem(), POS, 2, 1);
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, item("openos_disk"));
            player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false)));
            test.assertTrue(!(boolean) pc.invoke(id, "isEmpty")[0] && player.getMainHandItem().isEmpty(), "Sneak insert failed");
            test.useBlock(POS, player);
            test.assertTrue((boolean) pc.invoke(id, "isEmpty")[0], "Sneak eject failed");
            test.assertItemEntityCountIs(item("openos_disk").getItem(), POS, 2, 1);
        } finally {
            pc.remove();
        }
        test.succeed();
    }

    @GameTest
    public void diskTransfer(GameTestHelper test) {
        var player = near(test);
        var source = place(test, POS, "computer_case_3");
        var dest = place(test, POS.east(), "computer_case_2");
        var from = menu(source, player);
        var to = menu(dest, player);
        var terminal = terminal(test, POS.above(), player, 3);
        keyboard(test, POS.above(2));
        terminal(test, POS.east().above(), player, 2);
        keyboard(test, POS.east().above(2));
        equip(from);
        from.clickMenuButton(player, 0);
        await(test, source, "1024k RAM", 500);
        test.assertTrue(source.screen().width() == 80 && source.screen().depth() == 4, "GPU limits");
        command(terminal, player, "install");
        await(test, source, "Installation complete!", 3000);
        from.clickMenuButton(player, 0);
        var installed = from.getSlot(6).remove(1);
        from.clickMenuButton(player, 0);
        await(test, source, "/home is temporary", 500);
        from.clickMenuButton(player, 0);
        from.getSlot(6).set(installed);
        from.clickMenuButton(player, 0);
        await(test, source, "OpenOS", 500);
        test.assertFalse(text(source).contains("/home is temporary"), "Reinserted HDD lost priority to installer");
        from.clickMenuButton(player, 0);
        from.getSlot(9).set(item("floppy_disk"));
        from.getSlot(7).set(item("hard_drive_2"));
        from.clickMenuButton(player, 0);
        await(test, source, "OpenOS", 500);
        command(terminal, player, "mount Floppy /data");
        await(test, source, "mount Floppy", 300);
        command(terminal, player, "echo retained > /data/note");
        await(test, source, "echo retained", 300);

        // A damaged second HDD must not prevent the floppy from being saved.
        var diskId = from.getSlot(7).getItem().get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("oc_id", "");
        var folder = test.getLevel().getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers");
        try {
            Files.write(folder.resolve("disks").resolve(UUID.fromString(diskId) + ".ocdisk"), new byte[]{1, 2});
        } catch (IOException e) { throw new AssertionError(e); }
        from.clickMenuButton(player, 0);
        test.assertFalse(source.error().isEmpty(), "Disk failure not reported");
        from.getSlot(7).remove(1);
        from.clickMenuButton(player, 0);
        await(test, source, "OpenOS", 500);
        command(terminal, player, "mount Floppy /data");
        await(test, source, "mount Floppy", 300);
        long elapsed = source.uptime();
        source = reload(test, source);
        test.assertTrue(source.uptime() == elapsed + 1, "HDD session lost: " + source.error());
        from = menu(source, player);
        command(terminal, player, "cat /data/note");
        await(test, source, "retained", 300);
        from.clickMenuButton(player, 0);
        for (int i = 0; i < 9; i++) if (from.getSlot(i).hasItem()) to.getSlot(i).set(from.getSlot(i).remove(1));
        to.clickMenuButton(player, 0);
        await(test, dest, "OpenOS", 500);
        test.assertFalse(text(dest).contains("/home is temporary"), "Booted installer");
        // Changing hardware outside the UI rejects the checkpoint after the HDD volume was mounted.
        var level = test.getLevel();
        var pos = dest.getBlockPos();
        var saved = dest.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        dest = (ComputerCaseEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess());
        level.setBlockEntity(dest);
        dest.parts.setItem(0, item("cpu_1"));
        step(dest);
        test.assertTrue(!dest.powered() && dest.error().contains("checkpoint"), "Mismatched CPU accepted");
        dest.parts.setItem(0, item("cpu_2"));
        dest.toggle();
        await(test, dest, "OpenOS", 500);
        dest.toggle();
        test.succeed();
    }

    @GameTest
    public void hardDriveWearFollowsTheItemFromCaseToRaid(GameTestHelper test) throws Exception {
        var previous = OCConfig.driveHealth();
        try {
            OCConfig.DURABILITY_ENABLED.set(true);
            OCConfig.DURABILITY.set(2);
            OCConfig.READ_WEAR_CHANCE.set(0.0);
            OCConfig.WRITE_WEAR_CHANCE.set(1.0);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            var player = near(test);
            var pc = place(test, POS, "computer_case_3");
            var parts = menu(pc, player);
            equip(parts);
            var display = terminal(test, POS.above(), player, 2);
            keyboard(test, POS.above(2));
            pc.toggle();
            await(test, pc, "OpenOS", 600);
            command(display,player,"lua");
            for (int i = 0; i < 80; i++) step(pc);
            command(display,player,"d=component.drive; d.writeByte(1, 17)");
            for (int i = 0; i < 80; i++) step(pc);
            command(display,player,"=d.getSmart().durability");
            for (int i = 0; i < 80; i++) step(pc);
            test.assertTrue(text(pc).endsWith("1\nlua>"), "Wrong SMART counter " + text(pc));
            pc.toggle();
            var disk = parts.getSlot(6).remove(1);
            test.setBlock(POS.east(), OCBlocks.RAID.get());
            var raid = test.getBlockEntity(POS.east(), RaidEntity.class);
            raid.inventory().setItem(0, disk);
            test.assertTrue(raid.controller().disks().getFirst().get("health").equals(50.0), "Disk lost health");
            raid.inventory().setItem(0,item("hard_drive_1"));
            raid.inventory().setItem(1,item("hard_drive_1"));
            raid.controller().create("1", java.util.List.of(1,2));
            raid.controller().write(0,java.nio.ByteBuffer.wrap(new byte[512]));
            test.assertTrue(raid.controller().disks().getFirst().get("health").equals(50.0), "RAID ignored wear settings");
            var report = Analyzer.inspect(test.getLevel(), raid.getBlockPos(), Direction.NORTH);
            var message = report.message().getString();
            test.assertTrue(report.address().equals(raid.port.address()) && message.contains(raid.controller().status())
                    && message.contains("50.0%"), "Analyzer missing RAID status or bay health: " + message);
        } finally {
            OCConfig.DURABILITY_ENABLED.set(previous.enabled());
            OCConfig.DURABILITY.set(previous.durability());
            OCConfig.READ_WEAR_CHANCE.set(previous.readChance());
            OCConfig.WRITE_WEAR_CHANCE.set(previous.writeChance());
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void screnchRegroupsScreens(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            var corner = ((TerminalMenu) terminal(test, POS, player, 2)).screen;
            var panel = ((TerminalMenu) terminal(test, POS.east(), player, 2)).screen;
            terminal(test, POS.above(), player, 2);
            panel.grid.flush();
            var pos = panel.getBlockPos();
            var address = panel.address();
            var hand = InteractionHand.MAIN_HAND;
            var tool = item("wrench");
            test.assertTrue(!tool.isEmpty() && tool.getMaxStackSize() == 1, "Missing Scrench");
            player.setItemInHand(hand, tool);
            java.util.function.Consumer<Direction> rotate = face -> {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(face.getUnitVec3().scale(.5)), face, pos, false);
                player.gameMode.useItemOn(player, level, tool, hand, hit);
                panel.grid.flush();
            };
            player.getAbilities().mayBuild = false;
            rotate.accept(Direction.UP);
            test.assertTrue(panel.tile.width() == 2 && ScreenBlock.front(panel.getBlockState()) == Direction.NORTH,
                    "Scrench bypassed build permissions");
            player.getAbilities().mayBuild = true;
            rotate.accept(Direction.UP);
            test.assertTrue(ScreenBlock.front(panel.getBlockState()) == Direction.EAST && corner.tile.height() == 2
                    && player.containerMenu == player.inventoryMenu, "Scrench did not rotate and release the corner");
            player.setShiftKeyDown(true);
            rotate.accept(Direction.DOWN);
            test.assertTrue(ScreenBlock.front(panel.getBlockState()) == Direction.NORTH && panel.tile.width() == 1
                    && corner.tile.height() == 2, "Restoring orientation stole the new pair");
            rotate.accept(Direction.EAST);
            test.assertTrue(ScreenBlock.front(panel.getBlockState()) == Direction.DOWN, "Side rotation failed");
            rotate.accept(Direction.UP);
            test.assertTrue(ScreenBlock.front(panel.getBlockState()) == Direction.DOWN
                    && panel.getBlockState().getValue(FACING) == Direction.EAST, "Ceiling yaw did not rotate");
            test.assertTrue(panel.address().equals(address) && level.getBlockEntity(pos) == panel
                    && player.getMainHandItem().getCount() == 1, "Scrench replaced the panel or consumed the tool");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void sharedPowerAndDistribution(GameTestHelper test) {
        var level = test.getLevel();
        boolean old = OCConfig.UNLIMITED_POWER.get();
        try {
            OCConfig.UNLIMITED_POWER.set(false);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            var pc = place(test, POS, "computer_case_3");
            equip(menu(pc, near(test)));
            test.setBlock(POS.east(), OCBlocks.CABLES.lightGray().get());
            var cap = POS.east(2);
            for (var pos : java.util.List.of(cap, cap.above()))
                test.setBlock(pos, BuiltInRegistries.BLOCK.getValue(OpenComputers.id("capacitor")));
            test.setBlock(cap.south(), BuiltInRegistries.BLOCK.getValue(OpenComputers.id("power_distributor")));
            test.setBlock(cap.south(2), BuiltInRegistries.BLOCK.getValue(OpenComputers.id("power_converter")));
            pc.grid.update(level::isLoaded);
            test.assertTrue(pc.port.buffer() != null, "Case has no network storage");
            var source = test.getBlockEntity(cap.south(2), WiredEntity.class);
            var first = test.getBlockEntity(cap, WiredEntity.class);
            test.assertTrue(first.port.buffer().capacity() == 2400 && pc.port.buffer().totalCapacity() == 5800,
                    "Missing capacitor adjacency bonus or distributor face buffer");
            test.assertTrue(!source.port.connected().contains(pc.port), "Distributor exposed components");
            source.port.buffer().charge(100);
            for (int i = 0; i < 10; i++) pc.grid.update(level::isLoaded);
            double before = pc.port.buffer().totalStored();
            test.assertTrue(before > 50 && before < 100, "Distributor failed to balance power");
            pc.toggle();
            step(pc);
            test.assertTrue(pc.powered(), "Computer could not boot on network power " + pc.error());
            pc.toggle();
            test.destroyBlock(POS.east());
            pc.grid.update(level::isLoaded);
            test.assertTrue(pc.port.buffer().totalCapacity() == 500, "Broken cable still transfers power");
            var abs = first.getBlockPos();
            var data = first.saveWithFullMetadata(level.registryAccess());
            var charge = first.port.buffer().stored();
            level.removeBlockEntity(abs);
            var copy = (WiredEntity) BlockEntity.loadStatic(abs, level.getBlockState(abs), data, level.registryAccess());
            level.setBlockEntity(copy);
            pc.grid.update(level::isLoaded);
            test.assertTrue(charge > 0 && copy.port.buffer().stored() == charge, "Capacitor lost power across reload");
        } finally {
            OCConfig.UNLIMITED_POWER.set(old);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void fabricPowerTransactions(GameTestHelper test) {
        var level = test.getLevel();
        boolean old = OCConfig.UNLIMITED_POWER.get();
        try {
            OCConfig.UNLIMITED_POWER.set(false);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            var pc = place(test, POS, "computer_case");
            var api = team.reborn.energy.api.EnergyStorage.SIDED;
            test.setBlock(POS.above(2), OCBlocks.RACK.get());
            var rack = test.getBlockEntity(POS.above(2), RackEntity.class);
            rack.inventory().setItem(0, item("server_1"));
            var input = api.find(level, rack.getBlockPos(), Direction.EAST);
            test.assertTrue(input != null && api.find(level, rack.getBlockPos(), Direction.NORTH) == null, "Rack power input");
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(input.insert(500, tx) == 500, "Rack transfer");
                tx.commit();
            }
            rack.tickPower();
            test.assertTrue(rack.blade(0).port.buffer().stored() > 0, "Rack did not distribute energy");
            var pos = pc.getBlockPos();
            var storage = api.find(level, pos, Direction.UP);
            test.assertTrue(storage != null && storage.getCapacity() == 5000, "Missing Fabric Energy input");
            test.assertTrue(api.find(level, pos, Direction.NORTH) == null, "Case front accepts power");
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(storage.insert(500, tx) == 50 && storage.getAmount() == 50, "Tier 1 rate");
            }
            test.assertTrue(storage.getAmount() == 0, "Simulated charge persisted");
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(storage.insert(30, tx) == 30, "Aborted transfer consumed throughput");
                try (var child = tx.openNested()) {
                    test.assertTrue(storage.insert(20, child) == 20, "Nested insert failed");
                }
                var other = api.find(level, pos, Direction.EAST);
                test.assertTrue(other.insert(80, tx) == 20 && storage.extract(50, tx) == 0, "Shared rate or extraction");
                tx.commit();
            }
            test.assertTrue(pc.port.buffer().stored() == 5, "Wrong energy conversion");
            test.setBlock(POS.east(2), OCBlocks.RELAY.get());
            var relay = api.find(level, pos.east(2), Direction.WEST);
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(relay != null && relay.insert(300, tx) == 100, "Relay missing its 10 OC input");
                tx.commit();
            }
            test.assertTrue(relay.getAmount() == 100, "Relay was precharged or did not accept energy");
            test.setBlock(POS.south(2), OCBlocks.CONVERTER.get());
            var converter = api.find(level, pos.south(2), Direction.WEST);
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(converter.getCapacity() == 10000 && converter.insert(Long.MAX_VALUE, tx) == 5000,
                        "Wrong converter capacity or input rate");
                tx.commit();
            }
            test.assertTrue(converter.getAmount() == 5000, "Converter did not commit charge");
            test.destroyBlock(POS);
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(storage.insert(1, tx) == 0, "Stale handler accepted energy");
            }
        } finally {
            OCConfig.UNLIMITED_POWER.set(old);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void analyzerReadsOriginAndCaseWithoutOpeningMenus(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            var computer = place(test, POS, "computer_case_3");
            var panel = ((TerminalMenu) terminal(test, POS.above(), player, 2)).screen;
            var origin = ((TerminalMenu) terminal(test, POS.above().east(), player, 2)).screen;
            computer.grid.flush();
            var hand = InteractionHand.MAIN_HAND;
            var tool = item("analyzer");
            player.setItemInHand(hand, tool);
            var hit = new BlockHitResult(Vec3.atCenterOf(panel.getBlockPos()), Direction.NORTH, panel.getBlockPos(), false);
            player.gameMode.useItemOn(player, level, tool, hand, hit);
            test.assertTrue(player.containerMenu == player.inventoryMenu && tool.getCount() == 1,
                    "Analyzer opened screen instead of inspecting it");
            var pos = computer.getBlockPos();
            player.gameMode.useItemOn(player, level, tool, hand,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false));
            test.assertTrue(player.containerMenu == player.inventoryMenu, "Analyzer opened the case");
            var report = Analyzer.inspect(level, panel.getBlockPos(), Direction.NORTH);
            test.assertTrue(origin.address().equals(report.address()) && report.message().getString().contains("2 × 1")
                    && report.message().getString().contains(origin.address().toString()), "Wrong screen origin or dimensions");
            computer.toggle();
            step(computer);
            var failed = Analyzer.inspect(level, computer.getBlockPos(), Direction.EAST);
            test.assertTrue(computer.address().equals(failed.address()) && !computer.error().isBlank()
                    && failed.message().getString().contains(computer.error()), "Missing last error");
            equip(menu(computer, player));
            computer.toggle();
            step(computer);
            var running = Analyzer.inspect(level, computer.getBlockPos(), Direction.EAST).message().getString();
            test.assertTrue(running.contains("/12") && running.contains("100.0%") && running.contains("Network"),
                    "Missing component limit, drive health or power: " + running);
            computer.toggle();
            test.assertTrue(Analyzer.inspect(level, test.absolutePos(POS.south(2)), Direction.NORTH) == null,
                    "Analyzer captured unrelated interactions");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void capacitorChargeSurvivesPartialChunkUnload(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.CAPACITOR.get());
        test.setBlock(POS.east(), OCBlocks.CAPACITOR.get());
        var a = test.getBlockEntity(POS, PowerEntity.class);
        var b = test.getBlockEntity(POS.east(), PowerEntity.class);
        a.grid.flush();
        a.port.buffer().charge(4800);
        a.grid.update(pos -> !pos.equals(b.getBlockPos()));
        test.assertTrue(a.port.buffer().totalStored() == 2400, "Lost charge on temporary loss of adjacency bonus");
        a.grid.update(test.getLevel()::isLoaded);
        test.assertTrue(a.port.buffer().totalStored() == 4800, "Rejoining banks changed the charge");
        test.succeed();
    }

    @GameTest
    public void freePowerDoesNotDrainExternalGenerators(GameTestHelper test) {
        var level = test.getLevel();
        boolean old = OCConfig.UNLIMITED_POWER.get();
        try {
            OCConfig.UNLIMITED_POWER.set(true);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            test.setBlock(POS, OCBlocks.CONVERTER.get());
            var converter = team.reborn.energy.api.EnergyStorage.SIDED.find(level, test.absolutePos(POS), Direction.UP);
            try (var tx = net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
                test.assertTrue(converter == null || converter.insert(1, tx) == 0,
                        "Unlimited power consumed external energy");
            }
        } finally {
            OCConfig.UNLIMITED_POWER.set(old);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void relayTopsUpFractionalRadioCostOnce(GameTestHelper test) {
        test.setBlock(POS.east(), OCBlocks.RELAY.get());
        test.setBlock(POS, OCBlocks.CAPACITOR.get());
        test.setBlock(POS.east(2), OCBlocks.CAPACITOR.get());
        var relay = test.getBlockEntity(POS.east(), RelayEntity.class);
        relay.grid.flush();
        var left = test.getBlockEntity(POS, PowerEntity.class).battery();
        var right = test.getBlockEntity(POS.east(2), PowerEntity.class).battery();
        left.charge(1);
        right.charge(1);
        relay.battery().configure(600, 599.9, false);
        relay.tick();
        test.assertTrue(relay.battery().stored() == 600 && Math.abs(left.stored() + right.stored() - 1.9) < 1e-10,
                "Relay should draw exactly one tenth from its isolated sides");
        test.succeed();
    }

    @GameTest
    public void rackServers(GameTestHelper test) {
        var player = near(test);
        var level = test.getLevel();
        var rackBlock = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:rack"));
        test.assertTrue(rackBlock != Blocks.AIR, "Missing server rack");
        test.setBlock(POS, rackBlock);
        var rack = test.getBlockEntity(POS, RackEntity.class);
        var menu = rack.createMenu(1, player.getInventory(), player);
        test.assertTrue(menu.getType() == li.cil.oc.world.inventory.OCMenuTypes.RACK.get(), "Incorrect rack menu type");
        test.assertFalse(menu.getSlot(0).mayPlace(item("cpu_2")), "Rack accepted loose hardware");
        for (int i = 0; i < 4; i++) {
            var stack = item("server_" + (i == 3 ? "creative" : i + 1));
            test.assertTrue(menu.getSlot(i).mayPlace(stack), "Missing blade " + i);
            menu.getSlot(i).set(stack);
        }
        var first = rack.blade(0);
        var second = rack.blade(1);
        var parts = menu(first, player);
        test.assertFalse(parts.getSlot(0).mayPlace(item("cpu_3")), "Tier 1 server accepted T3 CPU");
        test.assertFalse(parts.getSlot(9).mayPlace(item("openos_disk")), "Internal floppy in a blade");
        test.assertTrue(parts.getSlot(CaseSocket.BUS1.ordinal()).mayPlace(item("component_bus_2")), "No bus socket");
        test.assertFalse(parts.getSlot(CaseSocket.BUS2.ordinal()).mayPlace(item("component_bus_1")), "Extra bus");
        test.assertTrue(menu(rack.blade(2),player).getSlot(CaseSocket.HDD4.ordinal()).mayPlace(item("hard_drive_3")), "Fourth HDD");
        var display = terminal(test, POS.above(), player, 2);
        keyboard(test, POS.above(2));
        var external = driveMenu(test, POS.above().east(), player);
        external.getSlot(0).set(item("openos_disk"));
        test.assertTrue(menu.clickMenuButton(player, 4), "Cannot switch first blade from back to top");
        test.assertFalse(menu.clickMenuButton(player, 99), "Invalid button accepted");
        rack.grid.flush();
        var screen = test.getBlockEntity(POS.above(), ScreenEntity.class);
        test.assertTrue(first.port.connected().contains(screen.port), "No top bus");
        test.assertFalse(second.port.connected().contains(screen.port), "Sides were bridged");
        for (var pc : java.util.List.of(first, second)) {
            var board = menu(pc,player);
            board.getSlot(0).set(item("cpu_2"));
            board.getSlot(1).set(item("ram_4"));
            board.getSlot(3).set(item("graphics_card_2"));
            board.getSlot(6).set(item("hard_drive_2"));
            board.getSlot(8).set(item("eeprom"));
            board.getSlot(CaseSocket.BUS1.ordinal()).set(item("component_bus_2"));
            test.assertTrue(board.clickMenuButton(player,0), "Cannot power blade");
        }
        test.assertFalse(menu.getSlot(0).mayPickup(player), "Running blade ejected");
        step(second);
        test.assertTrue(second.powered(), "Second server failed " + second.error());
        await(test,first,"OpenOS",650);
        command(display,player,"echo rack-ok");
        await(test,first,"\nrack-ok",180);
        var address = first.address();
        var uptime = first.uptime();
        var saved = rack.saveWithFullMetadata(level.registryAccess());
        var pos = rack.getBlockPos();
        level.removeBlockEntity(pos);
        test.assertFalse(parts.stillValid(player), "Old blade menu survived unload");
        rack = (RackEntity) BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
        level.setBlockEntity(rack);
        first = rack.blade(0);
        step(first);
        test.assertTrue(first.address().equals(address) && first.uptime() > uptime, "Lost checkpoint " + first.error());
        test.assertTrue(first.port.connected().contains(screen.port), "Lost bus mapping");
        first.toggle();
        test.assertTrue(rack.blade(1).powered(), "Shutdown leaked to neighbor");
        var updated = rack.createMenu(2,player.getInventory(),player);
        var stale = menu(first,player);
        test.assertTrue(updated.getSlot(0).mayPickup(player), "Stopped blade locked");
        var blade = updated.getSlot(0).remove(1);
        test.assertFalse(stale.stillValid(player) || stale.clickMenuButton(player,0), "Removed blade still controllable");
        updated.getSlot(0).set(blade);
        first = rack.blade(0);
        test.assertTrue(first.address().equals(address) && first.parts.getItem(6).has(DataComponents.CUSTOM_DATA),
                "Portable blade lost disk or identity");
        player.setPos(100000, 100000, 100000);
        test.assertFalse(updated.clickMenuButton(player,0), "Remote rack control");
        test.succeed();
    }

    @GameTest
    public void rackPowerAndRemoval(GameTestHelper test) {
        var player = near(test);
        test.setBlock(POS, OCBlocks.RACK.get());
        var rack = test.getBlockEntity(POS, RackEntity.class);
        var menu = rack.createMenu(1, player.getInventory(), player);
        menu.getSlot(0).set(item("server_2"));
        rack.setRemoved();
        rack.clearRemoved();
        var blade = rack.blade(0);
        test.assertTrue(!blade.isRemoved() && rack.grid.blocks.get(rack.getBlockPos()) == rack,
                "Reactivated rack lost ownership of its blade");
        var parts = menu(blade,player);
        parts.getSlot(3).set(item("redstone_card"));
        parts.getSlot(6).set(item("hard_drive_2"));
        for (int i = 0; i < 5; i++) rack.cycle(0);
        test.assertFalse(blade.port.connected().contains(rack.port(Direction.UP)), "Isolated bus leaked");
        blade.port.buffer().configure(500,0,false);
        rack.port(Direction.DOWN).buffer().charge(50);
        rack.tickPower();
        test.assertTrue(blade.port.buffer().stored() > 0, "Isolated blade lost rack power");
        menu.getSlot(1).set(item("server_1"));
        test.setBlock(POS.south(), OCBlocks.REDSTONE_IO.get());
        test.getBlockEntity(POS.south(), RedstoneEntity.class).wake();
        test.assertTrue(rack.blade(1).powered() && !blade.powered(), "External redstone wake ignored bus routing");
        rack.blade(1).toggle();
        menu.getSlot(1).remove(1);
        blade.redstone.restore(15 << 12, 0);
        var pos = rack.getBlockPos();
        test.assertTrue(test.getLevel().getSignal(pos, Direction.SOUTH) == 15, "Missing blade redstone");
        test.assertTrue(menu.clickMenuButton(player,0), "Rack power toggle");
        test.assertTrue(rack.getUpdateTag(test.getLevel().registryAccess()).getIntOr("lights",0) == 2, "Blade power light");
        step(blade);
        test.assertTrue(!blade.powered() && !blade.error().isEmpty(), "Missing CPU did not stop");
        test.assertTrue(rack.lights() == 3, "Missing fault light");
        test.assertTrue(!rack.getUpdateTag(test.getLevel().registryAccess()).contains("Items"), "Private inventory leaked");
        test.assertTrue(test.getLevel().getSignal(pos,Direction.SOUTH) == 0, "Stale redstone");
        blade.toggle();
        test.getLevel().removeBlock(pos,false);
        test.assertTrue(blade.isRemoved() && blade.port == null, "Blade survived rack removal");
        test.assertItemEntityCountIs(item("server_2").getItem(), POS, 2, 1);
        var dropped = test.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos).inflate(2)).stream()
                .map(net.minecraft.world.entity.item.ItemEntity::getItem).filter(RackEntity::accepts).findFirst().orElseThrow();
        test.setBlock(POS, OCBlocks.RACK.get());
        var rebuilt = test.getBlockEntity(POS, RackEntity.class);
        rebuilt.inventory().setItem(0,dropped.copy());
        test.assertTrue(rebuilt.blade(0).parts.getItem(6).is(item("hard_drive_2").getItem()), "Lost HDD on drop");
        test.succeed();
    }

    @GameTest
    public void rackPortableServer(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        var level = test.getLevel();
        try {
            var blade = item("server_1");
            player.setItemInHand(InteractionHand.MAIN_HAND, blade);
            blade.use(level, player, InteractionHand.MAIN_HAND);
            var board = player.containerMenu;
            test.assertTrue(board instanceof CaseMenu menu && menu.blade && menu.tier == 1, "Cannot edit held blade");
            test.assertFalse(board.clickMenuButton(player,0), "Powered a held blade");
            board.getSlot(0).set(item("cpu_2"));
            board.clicked(0, player.getInventory().getSelectedSlot(), net.minecraft.world.inventory.ContainerInput.SWAP, player);
            test.assertTrue(player.getMainHandItem() == blade && board.getSlot(0).hasItem(), "Swapped blade into itself");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            test.assertFalse(board.stillValid(player), "Stale held blade menu");
            player.closeContainer();
            test.setBlock(POS, OCBlocks.RACK.get());
            var rack = test.getBlockEntity(POS, RackEntity.class);
            rack.inventory().setItem(0,blade);
            test.assertTrue(rack.blade(0).parts.getItem(0).is(item("cpu_2").getItem()), "Lost CPU during insertion");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void testRackPackets(GameTestHelper test) throws Exception {
        var player = near(test);
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.RACK.get());
        var rack = test.getBlockEntity(POS, RackEntity.class);
        var menu = rack.createMenu(1, player.getInventory(), player);
        var graph = rack.grid.network;
        var events = new java.util.ArrayList<String>();
        var left = graph.addComputer(UUID.randomUUID(), (name,args) -> true);
        var right = graph.addComputer(UUID.randomUUID(), (name,args) -> {
            if (name.equals("modem_message")) events.add((String) args[4]);
            return true;
        });
        var first = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        var second = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        for (var n : java.util.List.of(first, second))
            li.cil.oc.core.device.Modem.attach(n, li.cil.oc.core.device.Modem.Kind.WIRED, null, null);
        left.connect(first);
        right.connect(second);
        left.connect(rack.port(Direction.DOWN));
        right.connect(rack.port(Direction.UP));
        right.invoke(second.address(),"open",42);
        left.invoke(first.address(),"broadcast",42,"blocked");
        test.assertTrue(menu.clickMenuButton(player,12), "Rack has no relay switch");
        test.assertFalse(left.canReach(right.address()) || left.components().containsValue("relay"), "Leaked hardware");
        left.invoke(first.address(),"broadcast",42,"queued");
        var saved = rack.saveWithFullMetadata(level.registryAccess());
        var pos = rack.getBlockPos();
        level.removeBlockEntity(pos);
        rack = (RackEntity) BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
        level.setBlockEntity(rack);
        left.connect(rack.port(Direction.DOWN));
        right.connect(rack.port(Direction.UP));
        for (int i = 0; i < 4; i++) rack.scheduleTick();
        test.assertTrue(events.isEmpty(), "Forwarded while disabled or too soon");
        rack.scheduleTick();
        test.assertTrue(events.equals(java.util.List.of("queued")), "Queue lost on reload");
        menu = rack.createMenu(2, player.getInventory(), player);
        test.assertTrue(menu.clickMenuButton(player,12), "Failed to disable relay");
        test.assertFalse(menu.clickMenuButton(player,13), "Patched an empty bay");
        menu.getSlot(0).set(item("server_3"));
        var blade = rack.blade(0);
        var board = menu(blade,player);
        var card = item("network_card");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,card, tag -> {
            tag.putString("oc_id",UUID.randomUUID().toString());
            tag.putString("oc_wake","boot");
        });
        board.getSlot(3).set(card);
        test.assertTrue(menu.clickMenuButton(player,13) && menu.clickMenuButton(player,13), "Cannot patch card to top");
        test.assertFalse(right.canReach(blade.address()), "Card exposed blade");
        left.invoke(first.address(),"broadcast",42,"boot");
        test.assertFalse(blade.powered(), "Wrong side woke blade");
        right.invoke(second.address(),"broadcast",42,"boot");
        test.assertTrue(blade.powered(), "Patched card did not wake blade");
        blade.toggle();
        menu.getSlot(0).set(ItemStack.EMPTY);
        right.invoke(second.address(),"broadcast",42,"boot");
        test.assertFalse(blade.powered(), "Removed blade woke");
        left.remove();
        right.remove();
        first.remove();
        second.remove();
        test.succeed();
    }

    @GameTest
    public void testRackDrive(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        var level = test.getLevel();
        try {
            test.setBlock(POS, OCBlocks.RACK.get());
            var rack = test.getBlockEntity(POS, RackEntity.class);
            var pos = rack.getBlockPos();
            player.setPos(pos.getX(), pos.getY(), pos.getZ());
            var menu = rack.createMenu(1, player.getInventory(), player);
            var drive = item("rack_disk_drive");
            test.assertTrue(menu.getSlot(2).mayPlace(drive), "Missing rack disk drive");
            menu.getSlot(2).set(drive);
            test.assertFalse(menu.clickMenuButton(player,2), "Drive has power switch");
            test.assertTrue(menu.clickMenuButton(player,10), "Cannot edit drive");
            var disk = player.containerMenu;
            test.assertTrue(disk instanceof DiskDriveMenu && disk.stillValid(player), "Wrong drive menu");
            disk.getSlot(0).set(item("floppy_disk"));
            var media = disk.getSlot(0).getItem().get(DataComponents.CUSTOM_DATA);
            int inserted = rack.getUpdateTag(level.registryAccess()).getIntOr("lights",0);
            test.assertTrue((inserted >> 22 & 7) == 1, "Rack front lost its floppy");
            var reader = rack.grid.network.addComputer(UUID.randomUUID(), (name, args) -> true);
            reader.connect(rack.port(Direction.SOUTH));
            var devices = reader.components();
            test.assertTrue(media != null && devices.containsValue("filesystem") && devices.containsValue("disk_drive"),
                    "Missing mounted floppy " + devices);
            rack.cycle(2);
            test.assertFalse(reader.components().containsValue("filesystem"), "Drive ignored route");
            reader.connect(rack.port(Direction.UP));
            test.assertTrue(reader.components().equals(devices), "Drive changed identity");
            var saved = rack.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            test.assertFalse(disk.stillValid(player), "Stale disk menu");
            rack = (RackEntity) BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
            level.setBlockEntity(rack);
            reader.connect(rack.port(Direction.UP));
            test.assertTrue(reader.components().equals(devices), "Lost drive on load");
            menu = rack.createMenu(2, player.getInventory(), player);
            menu.clickMenuButton(player,10);
            disk = player.containerMenu;
            var packed = rack.inventory().removeItem(2,1);
            test.assertFalse(disk.stillValid(player) || reader.components().containsValue("filesystem"), "Leaked drive");
            rack.inventory().setItem(2,packed);
            test.assertTrue(reader.components().equals(devices), "Lost media after moving drive");
            var state = rack.getBlockState();
            state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos).add(0,-0.1,-0.5), Direction.NORTH, pos, false));
            test.assertTrue(player.containerMenu instanceof DiskDriveMenu
                    && media.equals(player.containerMenu.getSlot(0).getItem().get(DataComponents.CUSTOM_DATA)), "Front panel");
            player.containerMenu.getSlot(0).set(ItemStack.EMPTY);
            test.assertFalse(reader.components().containsValue("filesystem"), "Stale media");
            test.assertTrue((rack.lights() >> 22 & 7) == 0, "Ejected disk still visible");
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND,item("openos_disk"));
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0,-0.1,-0.5),Direction.NORTH,pos,false);
            player.getMainHandItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
            test.assertTrue(player.getMainHandItem().isEmpty() && (rack.lights() >> 22 & 7) == 2,
                    "Crouch-insert did not show installer");
            state.useWithoutItem(level,player,hit);
            test.assertTrue(rack.drive(2).inventory().isEmpty() && (rack.lights() >> 22 & 7) == 0,
                    "Crouch-eject left media");
            reader.remove();
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void testRackRemote(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        var level = test.getLevel();
        var hand = InteractionHand.MAIN_HAND;
        try {
            test.setBlock(POS, OCBlocks.RACK.get());
            var rack = test.getBlockEntity(POS, RackEntity.class);
            var pos = rack.getBlockPos();
            var center = Vec3.atCenterOf(pos);
            player.setPos(center);
            var menu = rack.createMenu(1, player.getInventory(), player);
            var terminal = item("terminal_server");
            test.assertTrue(menu.getSlot(1).mayPlace(terminal), "Missing terminal server");
            menu.getSlot(0).set(item("server_3"));
            menu.getSlot(1).set(terminal);
            menu.getSlot(2).set(item("rack_disk_drive"));
            var first = item("remote_terminal");
            test.assertFalse(first.isEmpty() || menu.getSlot(3).mayPlace(first), "Remote is not rack hardware");
            player.setItemInHand(hand, first);
            first.use(level,player,hand);
            test.assertFalse(player.containerMenu instanceof TerminalMenu, "Unbound access");
            var hit = new BlockHitResult(center.add(0,0.1,-0.5), Direction.NORTH, pos, false);
            var state = rack.getBlockState();
            state.useWithoutItem(level,player,hit);
            player.setPos(center.add(100,0,0));
            first.use(level,player,hand);
            var display = player.containerMenu;
            test.assertTrue(display instanceof TerminalMenu && display.stillValid(player), "No remote access");
            player.setPos(center.add(401,0,0));
            test.assertFalse(display.stillValid(player), "Out of range");
            player.setPos(center);
            player.setItemInHand(hand,ItemStack.EMPTY);
            test.assertFalse(display.stillValid(player), "Dropped key");
            player.setItemInHand(hand,first);
            menu.clickMenuButton(player,10);
            player.containerMenu.getSlot(0).set(item("openos_disk"));
            player.closeContainer();
            first.use(level,player,hand);
            var pc = rack.blade(0);
            var board = menu(pc,player);
            board.getSlot(0).set(item("cpu_3"));
            board.getSlot(1).set(item("ram_6"));
            board.getSlot(3).set(item("graphics_card_3"));
            board.getSlot(8).set(item("eeprom"));
            pc.toggle();
            await(test,pc,"OpenOS",650);
            test.assertTrue(pc.screen().viewportWidth() == 160 && pc.screen().viewportHeight() == 50, "Not a tier 3 display");
            command(player.containerMenu,player,"echo remote-ok");
            await(test,pc,"\nremote-ok",180);
            var saved = rack.saveWithFullMetadata(level.registryAccess());
            test.assertTrue(rack.getUpdateTag(level.registryAccess()).keySet().equals(java.util.Set.of("lights")), "Private data leaked");
            level.removeBlockEntity(pos);
            test.assertFalse(player.containerMenu.stillValid(player), "Unloaded rack");
            player.closeContainer();
            rack = (RackEntity) BlockEntity.loadStatic(pos,state,saved,level.registryAccess());
            level.setBlockEntity(rack);
            pc = rack.blade(0);
            first.use(level,player,hand);
            step(pc);
            test.assertTrue(player.containerMenu instanceof TerminalMenu && text(pc).contains("remote-ok"), "Terminal lost on resume");
            command(player.containerMenu,player,"echo resumed-ok");
            await(test,pc,"\nresumed-ok",180);
            pc.toggle();
            player.closeContainer();
            var packed = rack.inventory().removeItem(1,1);
            rack.inventory().setItem(1, packed);
            first.use(level,player,hand);
            test.assertTrue(player.containerMenu instanceof TerminalMenu, "Lost pairing after remount");
            var session = player.containerMenu;
            for (int i = 0; i < 4; i++) {
                player.setItemInHand(hand,item("remote_terminal"));
                state.useWithoutItem(level,player,hit);
                player.setItemInHand(hand,first);
                test.assertTrue(session.stillValid(player) == (i < 3), "Wrong eviction at " + i);
            }
            test.assertFalse(session.clickMenuButton(player,256 + 'x'), "Revoked key accepted");
            player.closeContainer();
            first.use(level,player,hand);
            test.assertFalse(player.containerMenu instanceof TerminalMenu, "Revoked key reopened");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    static void equipBroadcaster(ServerBlade blade) throws Exception {
        var chip = new li.cil.oc.core.device.Eeprom();
        var program = """
                local modem = component.list("modem")()
                while true do
                  component.invoke(modem,"broadcast",42,"tick")
                  computer.pullSignal(0)
                end
                """;
        new Component<>(li.cil.oc.core.device.Eeprom.TYPE,chip).invoke("set",(name,args) -> true,program.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] firmware = chip.snapshot();
        var parts = blade.inventory();
        parts.setItem(0,item("cpu_3"));
        parts.setItem(1,item("ram_6"));
        parts.setItem(3,item("network_card"));
        var eeprom = item("eeprom");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,eeprom,tag -> {
            tag.putString("oc_id",UUID.randomUUID().toString());
            tag.putByteArray("oc_chip",firmware);
        });
        parts.setItem(8,eeprom);
    }

    @GameTest
    public void testRackParallelBoot(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        var player = near(test);
        test.setBlock(POS, OCBlocks.RACK.get());
        var rack = test.getBlockEntity(POS,RackEntity.class);
        var menu = rack.createMenu(1,player.getInventory(),player);
        var graph = rack.grid.network;
        var messages = new java.util.HashSet<String>();
        var listener = graph.addComputer(UUID.randomUUID(), (name,args) -> {
            if (name.equals("modem_message")) messages.add((String)args[1]);
            return true;
        });
        var receiver = graph.addNode(li.cil.oc.core.network.Visibility.NETWORK);
        li.cil.oc.core.device.Modem.attach(receiver,li.cil.oc.core.device.Modem.Kind.WIRED,null,null);
        listener.connect(receiver);
        listener.connect(rack.port(Direction.UP));
        listener.invoke(receiver.address(),"open",42);
        for (int i = 0; i < 4; i++) {
            menu.getSlot(i).set(item("server_3"));
            var blade = rack.blade(i);
            equipBroadcaster(blade);
            blade.cyclePatch(0);
            blade.cyclePatch(0);
            blade.toggle();
        }
        for (int round = 0; round < 3; round++) {
            messages.clear();
            for (int tick = 0; tick < 50 && messages.size() < 4; tick++) {
                for (int i = 0; i < 4; i++) rack.blade(i).tick();
                for (int i = 0; i < 4; i++) {
                    var blade = rack.blade(i);
                    blade.awaitExecution();
                    test.assertTrue(blade.powered(), "Blade " + i + " stopped " + blade.error());
                }
            }
            test.assertTrue(messages.size() == 4 && listener.components().size() == 1,
                    "Missing independent modem traffic after " + round + " reloads: " + messages);
            rack.scheduleTick();
            test.assertTrue(rack.getUpdateTag(level.registryAccess()).getIntOr("network",0) == 15,
                    "Missing modem activity on the patched blades");
            if (round == 2) break;
            var pos = rack.getBlockPos();
            var saved = rack.saveWithFullMetadata(level.registryAccess());
            test.assertFalse(saved.contains("network"), "Network light persisted in the rack");
            level.removeBlockEntity(pos);
            test.assertTrue(listener.connected().size() == 2, "Leaked packet endpoint");
            rack = (RackEntity) BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
            level.setBlockEntity(rack);
            listener.connect(rack.port(Direction.UP));
        }
        for (int i = 0; i < 3; i++) rack.blade(i).toggle();
        for (int tick = 1; tick <= 6; tick++) {
            rack.scheduleTick();
            int mask = rack.getUpdateTag(level.registryAccess()).getIntOr("network",0);
            test.assertTrue(mask == (tick < 6 ? 8 : 0), "Wrong network light at tick " + tick + ": " + mask);
        }
        rack.blade(3).toggle();
        listener.remove();
        receiver.remove();
        test.succeed();
    }

    @GameTest
    public void testRackRim(GameTestHelper test) {
        var block = OCBlocks.RACK.get().defaultBlockState();
        var pos = test.absolutePos(POS);
        for (var front : Direction.Plane.HORIZONTAL) {
            var state = block.setValue(FACING, front);
            var center = Vec3.atCenterOf(pos).add(front.getUnitVec3().scale(0.5));
            for (int i = 0; i < 4; i++) {
                var row = center.add(0, (4.5 - i * 3) / 16, 0);
                for (double x : new double[]{-7.5, -6.5, 6.5, 7.5}) {
                    var hit = row.add(front.getClockWise().getUnitVec3().scale(x / 16));
                    int bay = li.cil.oc.world.level.block.RackBlock.bay(state, pos, front, hit);
                    test.assertTrue(bay == (Math.abs(x) < 7 ? i : -1), "Rack frame targets a blade on " + front);
                }
            }
        }
        test.succeed();
    }

    @GameTest
    public void testRackDrawers(GameTestHelper test) {
        var level = test.getLevel();
        var a = test.makeMockServerPlayerInLevel();
        var b = test.makeMockServerPlayerInLevel();
        try {
            test.setBlock(POS, OCBlocks.RACK.get());
            var rack = test.getBlockEntity(POS, RackEntity.class);
            var pos = rack.getBlockPos();
            a.setPos(Vec3.atCenterOf(pos));
            b.setPos(Vec3.atCenterOf(pos));
            rack.inventory().setItem(0,item("server_2"));
            rack.inventory().setItem(3,item("server_1"));
            var address = rack.blade(0).address();
            var bus = rack.blade(0).port;
            java.util.function.IntSupplier open = () -> {
                rack.scheduleTick();
                return rack.getUpdateTag(level.registryAccess()).getIntOr("open",0);
            };
            var menu = rack.createMenu(1,a.getInventory(),a);
            test.assertTrue(open.getAsInt() == 0, "Rack menu opened the drawers");
            test.assertTrue(menu.clickMenuButton(a,8) && a.containerMenu instanceof CaseMenu, "Cannot edit blade");
            test.assertTrue(open.getAsInt() == 1, "Edited blade did not slide out");
            rack.open(0,b);
            a.closeContainer();
            test.assertTrue(open.getAsInt() == 1, "Closed while another player was editing");
            rack.open(3,a);
            test.assertTrue(open.getAsInt() == 9, "Independent bays");
            test.assertFalse(rack.saveWithFullMetadata(level.registryAccess()).contains("open"), "Saved transient editors");
            b.closeContainer();
            test.assertTrue(open.getAsInt() == 8 && rack.blade(0).port == bus && rack.blade(0).address().equals(address),
                    "Closing a drawer remounted hardware or closed another bay");
            var blade = rack.inventory().removeItem(3,1);
            rack.inventory().setItem(3,blade);
            test.assertTrue(open.getAsInt() == 0, "Reinstalled blade inherited a stale editor");
            rack.open(0,b);
            b.setPos(Vec3.atCenterOf(pos).add(20,0,0));
            test.assertTrue(open.getAsInt() == 0, "Departed player left drawer open");
        } finally {
            level.getServer().getPlayerList().remove(a);
            level.getServer().getPlayerList().remove(b);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotEquipmentRecovery(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.ASSEMBLER.get());
        var machine = test.getBlockEntity(POS, WorkshopEntity.class);
        int i = 0;
        for (var name : java.util.List.of("cpu_1", "ram_6", "ram_6", "graphics_card_3",
                "wireless_network_card_2", "graphics_card_2", "hard_drive_3", "hard_drive_2", "eeprom",
                "openos_disk", "computer_case_3", "screen_1", "keyboard")) machine.slots.setItem(i++, item(name));
        test.assertFalse(machine.command(0), "Ignored CPU complexity limit");
        machine.slots.removeItem(9, 1);
        test.assertTrue(machine.command(0), "Could not build at the complexity limit");
        for (i = 0; i < 5000; i++) machine.tick();
        var robot = machine.slots.removeItem(13, 1);
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var chassis = test.getBlockEntity(POS, RobotEntity.class);
        chassis.applyComponentsFromItemStack(robot);
        chassis.computer().inventory().setItem(9, item("openos_disk"));
        var level = test.getLevel();
        var pos = test.absolutePos(POS);
        level.destroyBlock(pos, true);
        var drop = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos)).getFirst().getItem();
        test.setBlock(POS, OCBlocks.DISASSEMBLER.get());
        machine = test.getBlockEntity(POS, WorkshopEntity.class);
        machine.slots.setItem(13, drop.copy());
        test.assertTrue(machine.command(0), "Adding a floppy made the robot unrecoverable");
        test.succeed();
    }

    @GameTest
    public void testDisassemblerRouting(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.DISASSEMBLER.get());
        var machine = test.getBlockEntity(POS, WorkshopEntity.class);
        var player = near(test);
        var menu = machine.createMenu(1, player.getInventory(), player);
        test.assertTrue(menu.slots.size() == 37 && menu.getSlot(0).mayPlace(item("robot")), "Missing single robot input");
        test.setBlock(POS.east(), OCBlocks.ASSEMBLER.get());
        var builder = test.getBlockEntity(POS.east(), WorkshopEntity.class);
        test.setBlock(POS.above(), Blocks.CHEST);
        var chest = (net.minecraft.world.Container)test.getLevel().getBlockEntity(test.absolutePos(POS.above()));
        builder.slots.setItem(10, item("computer_case"));
        menu.getSlot(1).set(new ItemStack(OCBlocks.ROBOT.get(), 2));
        menu.quickMoveStack(player, 1);
        test.assertTrue(menu.getSlot(1).getItem().getCount() == 1 && menu.getSlot(0).hasItem(), "Shift-click lost a robot");
        for (int i = 0; i < 79; i++) machine.tick();
        test.assertTrue(menu.getSlot(0).hasItem() && chest.isEmpty(), "Returned parts too early");
        machine.tick();
        test.assertTrue(!menu.getSlot(0).hasItem() && chest.countItem(item("computer_case_3").getItem()) == 1,
                "Did not release the case after 80 powered ticks");
        var level = test.getLevel();
        var pos = machine.getBlockPos();
        var saved = machine.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
        machine = test.getBlockEntity(POS, WorkshopEntity.class);
        for (int i = 0; i < 160; i++) machine.tick();
        test.assertTrue(machine.slots.isEmpty() && builder.slots.getItem(10).is(item("computer_case").getItem())
                && chest.countItem(item("computer_case_3").getItem()) == 1, "Plain chassis not recovered or replaced a case");
        test.assertTrue(builder.slots.getItem(11).is(item("screen_1").getItem())
                && builder.slots.getItem(12).is(item("keyboard").getItem()), "Assembler did not receive built-in hardware");
        test.succeed();
    }

    @GameTest
    public void testComponentSalvage(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.DISASSEMBLER.get());
        var machine = test.getBlockEntity(POS, WorkshopEntity.class);
        var input = WorkshopEntity.DEVICE;
        var disk = item("hard_drive_1");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, disk,
                tag -> tag.putString("oc_id", UUID.randomUUID().toString()));
        for (var rejected : new ItemStack[]{disk, item("cable"), item("disassembler"), new ItemStack(Items.CRAFTING_TABLE)}) {
            machine.slots.setItem(input, rejected);
            test.assertFalse(machine.command(0), "Unsafe recipe or stored data accepted");
            test.assertTrue(machine.slots.getItem(input) == rejected, "Rejected item changed");
        }
        machine.slots.setItem(input, item("ram_1"));
        test.setBlock(POS.east(), Blocks.CHEST);
        var chest = (net.minecraft.world.Container)test.getLevel().getBlockEntity(test.absolutePos(POS.east()));
        for (int i = 1; i < 320; i++) machine.tick();
        test.assertTrue(machine.running() && !chest.isEmpty(), "Expected automatic, progressive salvage");
        machine.tick();
        test.assertTrue(!machine.running() && machine.slots.getItem(input).isEmpty(), "Failed to salvage");
        test.assertTrue(chest.countItem(item("microchip_1").getItem()) == 2 &&
                chest.countItem(Items.IRON_NUGGET) == 1 &&
                chest.countItem(item("printed_circuit_board").getItem()) == 1, "Wrong recovered ingredients");
        for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, new ItemStack(Items.STONE, 64));
        machine.slots.setItem(input, item("ram_1"));
        for (int i = 0; i < 320; i++) machine.tick();
        var drops = test.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(test.absolutePos(POS.above())));
        test.assertTrue(drops.stream().mapToInt(e -> e.getItem().getCount()).sum() == 4
                && chest.countItem(Items.STONE) == 27 * 64, "Overflow lost items or overwrote a full chest");
        test.succeed();
    }

    @GameTest
    public void testCreativeRobotAssembly(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.ASSEMBLER.get());
        var machine = test.getBlockEntity(POS, WorkshopEntity.class);
        machine.battery().configure(100, 0, false);
        var player = test.makeMockPlayer(GameType.CREATIVE);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        var menu = machine.createMenu(1, player.getInventory(), player);
        menu.getSlot(10).set(item("computer_case_3"));
        menu.getSlot(11).set(item("screen_1"));
        menu.getSlot(12).set(item("keyboard"));
        menu.getSlot(0).set(item("cpu_3"));
        menu.getSlot(1).set(item("ram_6"));
        menu.getSlot(14).set(item("crafting_upgrade"));
        test.assertFalse(menu.clickMenuButton(player, 0), "Creative bypassed missing EEPROM");
        menu.getSlot(8).set(item("eeprom"));
        test.assertTrue(menu.clickMenuButton(player, 0), "Creative start rejected");
        var robot = menu.getSlot(13).getItem();
        test.assertTrue(!machine.running() && robot.is(OCBlocks.ROBOT.get().asItem()),
                "Creative assembly did not produce a robot immediately");
        var parts = robot.get(DataComponents.CONTAINER).itemCopies().toList();
        test.assertTrue(parts.get(13).is(item("crafting_upgrade").getItem()) && !menu.getSlot(14).hasItem()
                && !menu.getSlot(0).hasItem(), "Creative assembly lost or duplicated parts");
        test.assertFalse(menu.clickMenuButton(player, 0), "Duplicate start overwrote the output");
        test.assertTrue(menu.getSlot(13).getItem() == robot && machine.battery().stored() == 0, "Output or power changed");
        var output = menu.getSlot(13).remove(1);
        test.setBlock(POS, OCBlocks.DISASSEMBLER.get());
        var reverse = test.getBlockEntity(POS, WorkshopEntity.class);
        var recycler = reverse.createMenu(2, player.getInventory(), player);
        test.setBlock(POS.east(), OCBlocks.ASSEMBLER.get());
        recycler.getSlot(0).setByPlayer(output);
        reverse.tick();
        test.assertTrue(!reverse.running() && reverse.slots.isEmpty()
                && test.getBlockEntity(POS.east(), WorkshopEntity.class).slots.getItem(14).is(item("crafting_upgrade").getItem()),
                "Creative disassembly did not immediately return upgrades");
        test.succeed();
    }

    @GameTest
    public void testRobotAssembly(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(POS);
        var player = near(test);
        var placer = test.makeMockServerPlayerInLevel();
        try {
            placer.setPos(Vec3.atCenterOf(pos).add(0,0,2));
            String diskId = UUID.randomUUID().toString();
            var robot = ItemStack.EMPTY;
            for (String name : new String[]{"assembler", "disassembler"}) {
                var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id(name));
                test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing " + name);
                test.setBlock(POS, block);
                var entity = test.getBlockEntity(POS, WorkshopEntity.class);
                var menu = entity.createMenu(1, player.getInventory(), player);
                test.assertFalse(menu.clickMenuButton(player, 0), "Started empty");
                if (robot.isEmpty()) {
                    menu.getSlot(10).set(item("computer_case"));
                    test.assertFalse(menu.getSlot(0).mayPlace(item("cpu_3")), "Tier bypass");
                    menu.getSlot(0).set(item("cpu_1"));
                    menu.getSlot(1).set(item("ram_1"));
                    menu.getSlot(8).set(item("eeprom"));
                    var disk = item("hard_drive_1");
                    net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, disk,
                            tag -> tag.putString("oc_id", diskId));
                    menu.getSlot(6).set(disk);
                    menu.getSlot(11).set(item("screen_1"));
                    menu.getSlot(12).set(item("keyboard"));
                    test.assertTrue(menu.clickMenuButton(player, 0), "Cannot start " + name);
                } else {
                    test.setBlock(POS.east(), OCBlocks.ASSEMBLER.get());
                    menu.getSlot(0).set(robot);
                    entity.battery().configure(100, 0, false);
                    entity.tick();
                    test.assertTrue(entity.running(), "Robot disassembly did not start");
                    test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), robot),
                            "Unpowered Disassembler dismantled the robot");
                }
                test.assertFalse(menu.clickMenuButton(player, 0), "Duplicate start");
                test.assertFalse(menu.getSlot(0).mayPickup(player), "Unlocked during work");
                entity.battery().configure(100, 0, false);
                entity.tick();
                test.assertTrue(entity.stalled(), "Worked without power");
                if (robot.isEmpty()) test.assertTrue(menu.clickMenuButton(player, 1) && menu.clickMenuButton(player, 0), "Cannot cancel and restart");
                else test.assertFalse(menu.clickMenuButton(player, 1), "Cancelled a partially disassembled robot");
                entity.battery().configure(100, 100, false);
                entity.tick();
                test.assertTrue(entity.battery().stored() == (robot.isEmpty() ? 50 : 75), "Incorrect work cost");
                var saved = entity.saveWithFullMetadata(level.registryAccess());
                level.removeBlockEntity(pos);
                level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
                entity = test.getBlockEntity(POS, WorkshopEntity.class);
                test.assertTrue(entity.running() && !menu.stillValid(player), "Failed to restore job");
                menu = entity.createMenu(2, player.getInventory(), player);
                var ticker = entity.getBlockState().getTicker(level, OCBlockEntityTypes.WORKSHOP.get());
                for (int tick = 0; tick < 7000 && entity.running(); tick++) ticker.tick(level, pos, entity.getBlockState(), entity);
                if (robot.isEmpty()) {
                    robot = menu.getSlot(13).remove(1);
                    test.assertTrue(robot.is(item("robot").getItem()) && !menu.getSlot(0).hasItem(), "Assembly failed");
                    level.removeBlock(pos, false);
                    test.setBlock(POS.below(), Blocks.STONE);
                    placer.setItemInHand(InteractionHand.MAIN_HAND, robot);
                    robot.useOn(new UseOnContext(placer, InteractionHand.MAIN_HAND, new BlockHitResult(
                            Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false)));
                    var pc = test.getBlockEntity(POS, RobotEntity.class).computer();
                    test.assertTrue(pc.tier() == 1 && pc.inventory().getItem(0).is(item("cpu_1").getItem()), "Lost assembled hardware");
                    pc.power().configure(20000, 7654, false);
                    var data = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
                    level.removeBlockEntity(pos);
                    level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), data, level.registryAccess()));
                    level.destroyBlock(pos, true);
                    var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(pos)).stream().map(net.minecraft.world.entity.item.ItemEntity::getItem).toList();
                    test.assertTrue(drops.size() == 1 && drops.getFirst().has(DataComponents.CONTAINER), "Duplicate or missing robot drop");
                    robot = drops.getFirst().copy();
                    test.assertTrue(robot.get(DataComponents.CUSTOM_DATA).copyTag().getDoubleOr("oc_energy", 0) == 7654,
                            "Mining recharged the battery");
                } else {
                    var returned = test.getBlockEntity(POS.east(), WorkshopEntity.class).slots;
                    test.assertTrue(diskId.equals(returned.getItem(6).get(DataComponents.CUSTOM_DATA).copyTag()
                            .getStringOr("oc_id", "")), "Lost disk identity");
                    test.assertTrue(!menu.getSlot(0).hasItem() && returned.getItem(0).is(item("cpu_1").getItem())
                            && returned.getItem(10).is(item("computer_case").getItem()), "Missing recovered parts");
                }
            }
        } finally {
            level.getServer().getPlayerList().remove(placer);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotPlacement(GameTestHelper test) {
        var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id("robot"));
        test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing robot chassis");
        test.setBlock(POS, block);
        var pos = test.absolutePos(POS);
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setPos(Vec3.atCenterOf(pos).add(0,0,2));
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, item("wrench"));
            block.defaultBlockState().useWithoutItem(level, player, new BlockHitResult(
                    Vec3.atCenterOf(pos),Direction.SOUTH,pos,false));
            test.assertTrue(player.containerMenu instanceof CaseMenu, "Robot has no hardware menu");
            var menu = player.containerMenu;
            menu.getSlot(0).set(item("cpu_3"));
            test.assertTrue(menu.stillValid(player), "Cannot edit the robot");
            test.assertTrue(((RobotEntity)level.getBlockEntity(pos)).terminal().tier()
                    == li.cil.oc.core.device.DisplayTier.ONE, "Robot needs a Tier 1 display");
            player.closeContainer();
            var saved = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess()));
            block.defaultBlockState().useWithoutItem(level, player, new BlockHitResult(
                    Vec3.atCenterOf(pos),Direction.SOUTH,pos,false));
            test.assertTrue(player.containerMenu.getSlot(0).getItem().is(item("cpu_3").getItem()), "Lost CPU");
            level.removeBlock(pos,false);
            test.assertFalse(player.containerMenu.stillValid(player), "Removed robot menu still active");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotJourney(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var origin = test.absolutePos(POS);
        var pc = test.getBlockEntity(POS, RobotEntity.class).computer();
        equip(menu(pc,near(test)));
        String code = """
                local r = component.proxy(component.list("robot")())
                assert(r.move(1))
                assert(r.turn(true))
                assert(r.move(0))
                r.setLightColor(0x33aaff)
                while true do assert(computer.pullSignal() ~= "screen_resized", "unexpected resize") end
                """;
        firmware(pc, code);
        pc.toggle();
        // An old robot saved between switching on and the first tick has no guest to migrate.
        var cold = level.getBlockEntity(origin).saveWithFullMetadata(level.registryAccess());
        cold.getCompound("computer").orElseThrow().remove("screenTier");
        level.removeBlockEntity(origin);
        level.setBlockEntity(BlockEntity.loadStatic(origin, level.getBlockState(origin), cold, level.registryAccess()));
        pc = ((RobotEntity)level.getBlockEntity(origin)).computer();
        step(pc);
        var session = pc.session();
        test.assertTrue(pc.screen() != null && pc.screen().depth() == 1 && pc.screen().width() == 50
                && pc.screen().height() == 16, "Expected a 50x16 monochrome screen at boot");
        test.assertTrue(session != null && session.machine.node().components().containsValue("robot"),
                "Robot controller unavailable " + pc.error());
        var id = pc.address();
        for (int i=0; i<50 && pc.getBlockPos().equals(origin); i++) step(pc);
        var dest = origin.above();
        test.assertTrue(level.isEmptyBlock(origin) && level.getBlockEntity(dest) instanceof RobotEntity next
                && next.computer() == pc && pc.session() == session && pc.getBlockPos().equals(dest),
                "Movement lost the running machine " + pc.error());
        var saved = level.getBlockEntity(dest).saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(dest);
        level.setBlockEntity(BlockEntity.loadStatic(dest,level.getBlockState(dest),saved,level.registryAccess()));
        var loaded = ((RobotEntity)level.getBlockEntity(dest)).computer();
        for (int i=0; i<70 && loaded.powered(); i++) step(loaded);
        test.assertTrue(loaded.address().equals(id) && loaded.powered() && loaded.getBlockPos().equals(origin)
                && level.isEmptyBlock(dest) && level.getBlockEntity(origin) instanceof RobotEntity,
                "Move repeated or robot rebooted on restore " + loaded.error());
        var node = loaded.session().machine.node();
        var key = node.components().entrySet().stream().filter(e -> e.getValue().equals("robot")).findFirst().orElseThrow().getKey();
        var robot = (li.cil.oc.core.device.Robot)node.device(key);
        test.assertTrue(robot.lightColor()==0x33aaff && robot.facing()==li.cil.oc.core.device.Robot.Direction.EAST,
                "Lost rotation or firmware state");
        loaded.toggle();
        test.succeed();
    }

    @GameTest
    public void testRobotConsole(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pc = test.getBlockEntity(POS, RobotEntity.class).computer();
        var level = test.getLevel();
        var origin = pc.getBlockPos();
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setPos(Vec3.atCenterOf(origin).add(0, 0, 2));
            var hardware = menu(pc, player);
            equip(hardware);
            hardware.getSlot(0).set(item("cpu_3"));
            hardware.getSlot(3).set(item("graphics_card_3"));
            level.getBlockState(origin).useWithoutItem(level, player,
                    new BlockHitResult(Vec3.atCenterOf(origin), Direction.SOUTH, origin, false));
            var terminal = player.containerMenu;
            test.assertTrue(terminal instanceof li.cil.oc.world.inventory.TerminalMenu, "Missing robot terminal");
            test.assertTrue(terminal.slots.size() == 67 && terminal.getSlot(30).getItem().is(item("openos_disk").getItem()),
                    "Missing combined cargo, equipment and player inventory");
            test.assertTrue(terminal.clickMenuButton(player, 0) && pc.powered(), "Robot start button failed");
            await(test, pc, "OpenOS", 600);
            test.assertTrue(pc.screen().width() == 50 && pc.screen().height() == 16 && pc.screen().depth() == 1,
                    "Built-in screen exceeded Tier 1");
            command(terminal, player, "lua");
            for (int i = 0; i < 80; i++) step(pc);
            level.setBlockAndUpdate(origin.north(), Blocks.STONE.defaultBlockState());
            command(terminal, player, "robot.forward()");
            for (int i = 0; i < 120; i++) step(pc);
            String blocked = text(pc);
            test.assertTrue(pc.getBlockPos().equals(origin) && blocked.contains("nil") && blocked.contains("\"solid\"")
                    && blocked.indexOf("solid") == blocked.lastIndexOf("solid") && blocked.endsWith("lua>"),
                    "Blocked move failed to return once to Lua " + blocked);
            // Recall the blocked move and type the next command before the pause expires.
            terminal.clickMenuButton(player, 200);
            command(terminal, player, "");
            command(terminal, player, "6*7");
            for (int i = 0; i < 80; i++) step(pc);
            test.assertTrue(text(pc).endsWith("\"solid\"\nlua> 6*7\n42\nlua>"), "Lua lost keyboard input " + text(pc));
            command(terminal, player, "require('robot').up()");
            for (int i = 0; i < 120 && pc.getBlockPos().equals(origin); i++) step(pc);
            test.assertTrue(pc.getBlockPos().equals(origin.above()) && terminal.stillValid(player),
                    "OpenOS robot command failed " + text(pc));
            test.assertTrue(terminal.clickMenuButton(player, 0) && !pc.powered() && terminal.stillValid(player),
                    "Robot controls unavailable after shutdown");
            player.setPos(Vec3.atCenterOf(origin).add(0, 0, 30));
            test.assertFalse(terminal.stillValid(player) || terminal.clickMenuButton(player, 0) || pc.powered(),
                    "Out-of-range player can control the robot");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotLegacyViewport(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        var start = POS.south();
        test.setBlock(start, OCBlocks.ROBOT.get());
        var chassis = test.getBlockEntity(start, RobotEntity.class);
        var pos = chassis.getBlockPos();
        try {
            player.setPos(Vec3.atCenterOf(pos).add(0, 0, 2));
            var pc = chassis.computer();
            var parts = menu(pc, player);
            equip(parts);
            parts.getSlot(0).set(item("cpu_3"));
            parts.getSlot(3).set(item("graphics_card_3"));
            pc.toggle();
            await(test, pc, "OpenOS", 600);
            var menu = chassis.terminal().createMenu(1, player.getInventory(), player);
            command(menu, player, "lua");
            for (int i = 0; i < 80; i++) step(pc);
            // A session saved before the Tier 1 change can still cache the old 160x50 viewport.
            command(menu, player, "tty.setViewport(160,50,0,0,1,14)");
            for (int i = 0; i < 80; i++) step(pc);
            var saved = chassis.saveWithFullMetadata(level.registryAccess());
            saved.getCompound("computer").orElseThrow().remove("screenTier");
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
            chassis = (RobotEntity)level.getBlockEntity(pos);
            pc = chassis.computer();
            for (int i = 0; i < 40; i++) step(pc);
            menu = chassis.terminal().createMenu(2, player.getInventory(), player);
            level.setBlockAndUpdate(pos.north(2), Blocks.STONE.defaultBlockState());
            command(menu, player, "robot.forward()");
            for (int i = 0; i < 80; i++) step(pc);
            test.assertTrue(pc.getBlockPos().equals(pos.north()) && text(pc).contains("true"), "First move " + text(pc));
            command(menu, player, "robot.forward()");
            for (int i = 0; i < 100; i++) step(pc);
            command(menu, player, "6*7");
            for (int i = 0; i < 80; i++) step(pc);
            test.assertTrue(pc.getBlockPos().equals(pos.north()) && text(pc).endsWith("\"solid\"\nlua> 6*7\n42\nlua>"),
                    "Stale robot viewport " + text(pc));
            var migrated = level.getBlockEntity(pc.getBlockPos()).saveWithFullMetadata(level.registryAccess());
            test.assertTrue(migrated.getCompound("computer").orElseThrow().getIntOr("screenTier", 0) == 1,
                    "Migrated robot would send another resize on every reload");
            pc.toggle();
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    static void firmware(ComputerCaseEntity pc, String code) throws Exception {
        var chip = new li.cil.oc.core.device.Eeprom();
        new Component<>(li.cil.oc.core.device.Eeprom.TYPE, chip).invoke("set", (n,a) -> true, code);
        byte[] bytes = chip.snapshot();
        var eeprom = item("eeprom");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, eeprom, tag -> {
            tag.putString("oc_id", UUID.randomUUID().toString());
            tag.putByteArray("oc_chip", bytes);
        });
        pc.inventory().setItem(8,eeprom);
    }

    @GameTest
    public void testRobotMining(GameTestHelper test) throws Exception {
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var chassis = test.getBlockEntity(POS, RobotEntity.class);
        var pc = (RobotComputer)chassis.computer();
        equip(menu(pc, near(test)));
        var pick = new ItemStack(Items.IRON_PICKAXE);
        pc.cargo.setItem(27, pick);
        var level = test.getLevel();
        var target = pc.getBlockPos().above();
        firmware(pc, """
                local r = component.proxy(component.list("robot")())
                r.setLightColor(0x111111)
                local ok = r.swing(1)
                r.setLightColor(ok and 0x123456 or 0x654321)
                while true do computer.pullSignal() end
                """);
        for (int pass = 0; pass < 5; pass++) {
            level.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
            pc.swingEnd = 0;
            pc.toggle();
            for (int tick = 0; tick < 80 && pc.swingEnd == 0; tick++) step(pc);
            test.assertTrue(pc.swingEnd > 0 && level.getBlockState(target).is(Blocks.STONE),
                    "First swing removed stone before the mining animation");
            int damage = pick.getDamageValue();
            if (pass == 0) {
                // A grounded iron pick contributes 6 / (1.5 * 30) per tick.
                for (int tick = 2; tick <= 7; tick++) {
                    step(pc);
                    test.assertTrue(level.getBlockState(target).is(Blocks.STONE) && !pick.isDamaged()
                            && pc.cargo.countItem(Items.COBBLESTONE) == 0, "Broke early on tick " + tick);
                }
                step(pc);
                test.assertTrue(level.isEmptyBlock(target) && pick.getDamageValue() == 1
                        && pc.cargo.countItem(Items.COBBLESTONE) == 1, "Wrong mining time, cost or drops");
            } else if (pass == 1) level.setBlockAndUpdate(target, Blocks.DIRT.defaultBlockState());
            else if (pass == 2) pc.cargo.setItem(27, ItemStack.EMPTY);
            else if (pass == 3) pc.toggle();
            else {
                var pos = pc.getBlockPos();
                var saved = chassis.saveWithFullMetadata(level.registryAccess());
                level.removeBlockEntity(pos);
                level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
                pc = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
                pick = pc.cargo.getItem(27);
            }
            for (int i = 0; i < 30; i++) step(pc);
            if (pass > 0) test.assertTrue(level.getBlockState(target).is(pass == 1 ? Blocks.DIRT : Blocks.STONE)
                    && pick.getDamageValue() == damage && pc.cargo.countItem(Items.COBBLESTONE) == 1,
                    "Interrupted swing changed the world or the tool");
            if (pass != 3) {
                test.assertTrue(pc.robot.lightColor() == (pass == 0 ? 0x123456 : 0x654321), "Wrong Lua mining result " + pc.error());
                pc.toggle();
            }
            pc.cargo.setItem(27, pick);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotCargo(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pos = test.absolutePos(POS);
        var pc = test.getBlockEntity(POS, RobotEntity.class).computer();
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setPos(Vec3.atCenterOf(pos).add(0, 0, 2));
            level.getBlockState(pos).useWithoutItem(level, player,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false));
            var cargo = player.containerMenu;
            test.assertTrue(cargo instanceof li.cil.oc.world.inventory.TerminalMenu && cargo.slots.size() == 67, "No robot cargo");
            cargo.getSlot(0).set(new ItemStack(Items.STONE, 3));
            cargo.getSlot(27).set(new ItemStack(Items.IRON_PICKAXE));
            equip(menu(pc, player));
            firmware(pc, """
                    local r = component.proxy(component.list("robot")())
                    assert(r.transferTo(3, 1))
                    assert(r.count() == 2 and r.count(3) == 1)
                    assert(r.place(1))
                    assert(not r.move(1))
                    assert(not r.place(1))
                    assert(r.inventorySize() == 27 and r.swing(1))
                    assert(r.move(1))
                    while true do computer.pullSignal() end
                    """);
            pc.toggle();
            boolean placed = false, swung = false;
            for (int i = 0; i < 150 && pc.getBlockPos().equals(pos); i++) {
                step(pc);
                placed |= level.getBlockState(pos.above()).is(Blocks.STONE);
                if (cargo.getSlot(27).getItem().isDamaged() && pc.getBlockPos().equals(pos)) {
                    var chassis = (RobotEntity)level.getBlockEntity(pos);
                    var update = chassis.getUpdateTag(level.registryAccess());
                    swung |= update.getLongOr("swing", 0) > level.getGameTime()
                            && update.getStringOr("tool", "").equals("minecraft:iron_pickaxe")
                            && chassis.swing(4) == 45 && chassis.swing(8) == 0;
                }
            }
            test.assertTrue(((RobotComputer)pc).cargo.countItem(Items.COBBLESTONE) == 1, "Missing mined cobblestone");
            test.assertTrue(swung, "Mining did not animate the equipped tool");
            test.assertTrue(placed && pc.getBlockPos().equals(pos.above()) && cargo.stillValid(player)
                    && cargo.getSlot(0).getItem().getCount() == 1 && cargo.getSlot(27).getItem().isDamaged()
                    && cargo.getSlot(2).getItem().is(Items.STONE), "Failed robot work " + pc.error());
            pc.toggle();
            var dest = pc.getBlockPos();
            var saved = level.getBlockEntity(dest).saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(dest);
            level.setBlockEntity(BlockEntity.loadStatic(dest, level.getBlockState(dest), saved, level.registryAccess()));
            test.assertFalse(cargo.stillValid(player), "Stale cargo menu");
            player.closeContainer();
            level.getBlockState(dest).useWithoutItem(level, player,
                    new BlockHitResult(Vec3.atCenterOf(dest), Direction.SOUTH, dest, false));
            test.assertTrue(player.containerMenu.getSlot(27).getItem().isDamaged(), "Lost cargo on reload");
            var chassis = (RobotEntity)level.getBlockEntity(dest);
            step(chassis.computer());
            test.assertTrue(chassis.tool() == Items.IRON_PICKAXE && chassis.swing(0) == 0, "Wrong tool after reload");
            player.containerMenu.getSlot(27).set(ItemStack.EMPTY);
            step(chassis.computer());
            test.assertFalse(chassis.getUpdateTag(level.registryAccess()).contains("tool"), "Removed tool still visible");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotRedstone(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pc = test.getBlockEntity(POS, RobotEntity.class).computer();
        var pos = pc.getBlockPos();
        level.setBlockAndUpdate(pos.above().east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        equip(menu(pc, near(test)));
        pc.parts.setItem(4, item("redstone_card"));
        firmware(pc, """
                local r = component.proxy(component.list("robot")())
                local rs = component.proxy(component.list("redstone")())
                rs.setOutput(3, 10)
                assert(r.move(1))
                assert(r.turn(true))
                assert(rs.getInput(3) == 15)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 80; i++) step(pc);
        test.assertTrue(pc.powered() && level.getSignal(pos.above(), Direction.WEST) == 10
                && level.getSignal(pos.above(), Direction.SOUTH) == 0
                && level.getSignal(pos, Direction.SOUTH) == 0, "Stale mobile redstone " + pc.error());
        pc.toggle();
        test.assertTrue(level.getSignal(pos.above(), Direction.WEST) == 0, "Output latched on shutdown");
        test.succeed();
    }

    @GameTest
    public void testRobotActivationAndObstacles(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS.south(2), OCBlocks.ROBOT.get());
        var pc = test.getBlockEntity(POS.south(2), RobotEntity.class).computer();
        var pos = pc.getBlockPos();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.above(), Blocks.CHEST.defaultBlockState());
        var chest = (net.minecraft.world.Container) level.getBlockEntity(pos.above());
        chest.setItem(0, new ItemStack(Items.DIAMOND));
        level.setBlockAndUpdate(pos.north(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.north(), Blocks.LEVER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        equip(menu(pc, near(test)));
        firmware(pc, """
                local r = component.proxy(component.list("robot")())
                assert(r.detect(1))
                assert(not r.move(1))
                assert(not r.use(1))
                assert(not r.swing(0))
                assert(not r.swing(1))
                assert(r.use(3))
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 100; i++) step(pc);
        test.assertTrue(pc.powered() && pc.getBlockPos().equals(pos) && level.getBlockEntity(pos.above()) == chest
                && chest.getItem(0).is(Items.DIAMOND) && level.getSignal(pos.north(), Direction.NORTH) == 15,
                "Wrong activation or damaged inventory " + pc.error());
        pc.toggle();
        test.succeed();
    }

    private static RobotComputer upgraded(GameTestHelper test, String... upgrades) {
        test.setBlock(POS, OCBlocks.ASSEMBLER.get());
        var assembler = test.getBlockEntity(POS, WorkshopEntity.class);
        var viewer = near(test);
        var menu = assembler.createMenu(1, viewer.getInventory(), viewer);
        menu.getSlot(10).set(item("computer_case_3"));
        menu.getSlot(11).set(item("screen_1"));
        menu.getSlot(12).set(item("keyboard"));
        menu.getSlot(0).set(item("cpu_3"));
        menu.getSlot(1).set(item("ram_4"));
        menu.getSlot(8).set(item("eeprom"));
        for (int i = 0; i < upgrades.length; i++) {
            var part = item(upgrades[i]);
            test.assertTrue(!part.isEmpty() && menu.getSlot(14 + i).mayPlace(part), "Missing upgrade " + upgrades[i]);
            menu.getSlot(14 + i).set(part);
        }
        test.assertTrue(assembler.command(0), "Upgrades rejected");
        for (int i = 0; i < 7500 && assembler.running(); i++) assembler.tick();
        var robot = assembler.slots.removeItem(13, 1);
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var chassis = test.getBlockEntity(POS, RobotEntity.class);
        chassis.applyComponentsFromItemStack(robot);
        test.assertTrue(chassis.assembled(), "Missing frame");
        return (RobotComputer)chassis.computer();
    }

    @GameTest
    public void geoscanOverRadio(GameTestHelper test) {
        var robot = upgraded(test,"geolyzer");
        var player = near(test);
        equip(menu(robot,player));
        robot.parts.setItem(4,item("wireless_network_card_1"));
        var sender = robot.terminal.createMenu(1,player.getInventory(),player);
        var base = POS.east(3);
        var pc = place(test,base,"computer_case_3");
        var display = terminal(test,base.above(),player,2);
        keyboard(test,base.above(2));
        equip(menu(pc,player));
        pc.parts.setItem(4,item("wireless_network_card_1"));
        test.setBlock(POS.east(2),OCBlocks.GEOLYZER.get());
        test.setBlock(POS.east(2).above(),OCBlocks.HOLOGRAM_2.get());
        var projector = test.getBlockEntity(POS.east(2).above(),SurveyEntity.class);
        test.setBlock(POS.above(2),Blocks.OBSIDIAN);
        pc.toggle();
        robot.toggle();
        await(test,pc,"OpenOS",500);
        await(test,robot,"OpenOS",500);
        command(display,player,"geoscan 40");
        await(test,pc,"Hardness",500);
        projector.tick();
        test.assertTrue(projector.projection() != null && projector.projection().get(22,14,24) == 3,
                "Local scan missed obsidian");
        command(display,player,"geoscan receive");
        for (int i = 0; i < 60; i++) step(pc);
        command(sender,player,"geoscan send 40");
        await(test,robot,"Scan broadcast",500);
        await(test,pc,"Waiting for a scan",500);
        test.assertTrue(projector.projection().get(24,14,24) == 3 && projector.projection().get(22,14,24) == 0,
                "Robot scan did not replace local map " + text(pc));
        test.succeed();
    }

    @GameTest
    public void robotGeolyzer(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "geolyzer");
        var start = pc.getBlockPos();
        var level = test.getLevel();
        level.setBlockAndUpdate(start.relative(pc.front()), Blocks.DIAMOND_ORE.defaultBlockState());
        level.setBlockAndUpdate(start.above(2), Blocks.GOLD_BLOCK.defaultBlockState());
        firmware(pc, """
                local g = component.proxy(assert(component.list("geolyzer")()))
                local r = component.proxy(component.list("robot")())
                assert(g.analyze(3).name == "minecraft:diamond_ore")
                assert(r.move(1))
                assert(g.analyze(1).name == "minecraft:gold_block")
                assert(not g.canSeeSky() and not g.isSunVisible())
                local col = g.scan(0,0)
                assert(#col == 64 and col[34] > 2.9 and col[34] < 3.1)
                assert(r.turn(true))
                r.setLightColor(0x137abc)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 150 && pc.robot.lightColor() != 0x137abc; i++) step(pc);
        test.assertTrue(pc.robot.lightColor() == 0x137abc, "Mobile Geolyzer failed " + pc.error());
        test.succeed();
    }

    @GameTest
    public void geolyzer(GameTestHelper test) throws Exception {
        var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id("geolyzer"));
        test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing Geolyzer");
        test.setBlock(POS, block);
        var geo = test.getBlockEntity(POS, WiredEntity.class);
        var id = geo.port.address();
        var probe = geo.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
        try {
            probe.connect(geo.port);
            test.assertTrue(probe.type(id).name().equals("geolyzer"), "Geolyzer not visible");
            test.setBlock(POS.above(), Blocks.DIAMOND_ORE);
            test.setBlock(POS.above().east(), Blocks.STONE);
            test.setBlock(POS.above().south(), Blocks.SHORT_GRASS);
            test.setBlock(POS.above(2), Blocks.OBSIDIAN);
            geo.battery().configure(100,20,false);
            var info = (java.util.Map<?,?>)probe.invoke(id,"analyze",1)[0];
            test.assertTrue("minecraft:diamond_ore".equals(info.get("name"))
                    && ((Number)info.get("hardness")).doubleValue() == 3, "Wrong block analysis");
            for (var invalid : new Integer[][]{{33,0}, {0,0,0,4,4,5}, {0,0,0,0,1,1}, {1,0,0,Integer.MAX_VALUE,2,2}}) {
                try {
                    probe.invoke(id,"scan",(Object[])invalid);
                    test.fail("Invalid scan accepted");
                } catch (IllegalArgumentException expected) {}
            }
            var scan = (java.util.List<?>)probe.invoke(id,"scan",0,0,1,2,2,2,true)[0];
            test.assertTrue(scan.size() == 64 && ((Number)scan.get(0)).doubleValue() > 2.9
                    && ((Number)scan.get(1)).doubleValue() < 1.7 && ((Number)scan.get(1)).doubleValue() > 1.3
                    && ((Number)scan.get(2)).doubleValue() == 0 && ((Number)scan.get(4)).doubleValue() > 49,
                    "Incorrect x, z, y ordering, noise or replaceable filter");
            test.assertTrue(geo.battery().stored() == 0 && probe.invoke(id,"scan",0,0)[0] == null
                    && probe.invoke(id,"analyze",0)[0] == null, "Scanning ignored power");
            var level = test.getLevel();
            var pos = geo.getBlockPos();
            var save = geo.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),save,level.registryAccess()));
            test.assertTrue(id.equals(test.getBlockEntity(POS,WiredEntity.class).port.address()), "Geolyzer changed address");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void projectTerrain(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        for (int tier = 1; tier <= 2; tier++) {
            var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id("hologram_" + tier));
            test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing projector");
            test.setBlock(POS, block);
            test.setBlock(POS.below(), BuiltInRegistries.BLOCK.getValue(OpenComputers.id("geolyzer")));
            test.setBlock(POS.below().east(),Blocks.STONE);
            var geo = test.getBlockEntity(POS.below(),WiredEntity.class);
            var projector = test.getBlockEntity(POS,SurveyEntity.class);
            var pos = projector.getBlockPos();
            var probe = geo.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
            try {
                probe.connect(geo.port);
                var id = projector.port.address();
                test.assertTrue(probe.type(id).name().equals("hologram") && probe.invoke(id,"maxDepth")[0].equals(tier),
                        "Wrong projector tier or disconnected");
                var column = (java.util.List<?>)probe.invoke(geo.port.address(),"scan",1,0)[0];
                int color = tier == 1 ? 1 : 3;
                if (((Number)column.get(32)).doubleValue() > 1) probe.invoke(id,"set",24,32,24,color);
                probe.invoke(id,"setPaletteColor",color,0x11ccff);
                probe.invoke(id,"setScale",1.5);
                var save = projector.saveWithFullMetadata(level.registryAccess());
                level.removeBlockEntity(pos);
                level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),save,level.registryAccess()));
                projector = test.getBlockEntity(POS,SurveyEntity.class);
                test.assertTrue(id.equals(projector.port.address()) && probe.invoke(id,"get",24,32,24)[0].equals(color)
                        && probe.invoke(id,"getPaletteColor",color)[0].equals(0x11ccff)
                        && probe.invoke(id,"getScale")[0].equals(1.5), "Lost terrain, settings or address");
                projector.battery().configure(100,0,false);
                var ticker = projector.getBlockState().getTicker(level,OCBlockEntityTypes.SURVEY.get());
                for (int i = 0; i < 10; i++) ticker.tick(level,pos,projector.getBlockState(),projector);
                test.assertTrue(!projector.getUpdateTag(level.registryAccess()).getBooleanOr("visible",true)
                        && probe.invoke(id,"get",24,32,24)[0].equals(color), "No power should hide, not erase");
                projector.battery().configure(100,50,false);
                for (int i = 0; i < 10; i++) ticker.tick(level,pos,projector.getBlockState(),projector);
                test.assertTrue(projector.getUpdateTag(level.registryAccess()).getBooleanOr("visible",false)
                        && projector.battery().stored() < 50, "Projector did not resume");
            } finally { probe.remove(); }
        }
        test.succeed();
    }

    @GameTest
    public void projectorMount(GameTestHelper test) {
        var level = test.getLevel();
        var block = OCBlocks.HOLOGRAM_1.get().defaultBlockState();
        var geo = OCBlocks.GEOLYZER.get().defaultBlockState();
        test.setBlock(POS,block);
        var pos = test.absolutePos(POS);
        test.assertTrue(block.getShape(level,pos).max(Direction.Axis.Y) == 0.5, "Projector must be half height");
        for (var face : Direction.values())
            test.assertTrue(CableBlock.connects(block,face,geo) == (face == Direction.DOWN), "Wrong port " + face);
        var player = near(test);
        player.setItemInHand(InteractionHand.MAIN_HAND,item("wrench"));
        var hit = new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false);
        player.getMainHandItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
        test.assertTrue(level.getBlockState(pos).getValue(FACING) == Direction.EAST,"Scrench did not rotate the projection");
        test.succeed();
    }

    private static void checkUpgrades(GameTestHelper test, RobotComputer pc, String script) throws Exception {
        int previous = pc.robot.lightColor();
        firmware(pc, """
                local function get(t) return component.proxy(assert(component.list(t,true)(),t)) end
                local r = get("robot")
                """ + script + """
                r.setLightColor((r.getLightColor()+1)%16777216)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 350 && pc.robot.lightColor() == previous; i++) step(pc);
        test.assertTrue(pc.robot.lightColor() != previous, "Robot failed " + pc.error());
    }

    @GameTest
    public void testRobotMotion(GameTestHelper test) throws Exception {
        var pc = upgraded(test,"motion_sensor");
        var cow = test.spawn(net.minecraft.world.entity.EntityTypes.COW, POS.east());
        cow.setCustomName(net.minecraft.network.chat.Component.literal("Scout"));
        String scan = """
                local m=get("motion_sensor")
                assert(m.setSensitivity(0.1)==%s and m.getSensitivity()==0.2)
                repeat
                  local event,address,x,y,z,name=computer.pullSignal()
                until event=="motion" and address==m.address and x>0 and name=="Scout"
                """;
        checkUpgrades(test,pc,scan.formatted("0.4"));
        pc.toggle();
        checkUpgrades(test,pc,scan.formatted("0.2"));
        test.succeed();
    }

    @GameTest
    public void testWiredMotion(GameTestHelper test) throws Exception {
        var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id("motion_sensor"));
        test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing motion sensor");
        test.setBlock(POS,block);
        var sensor = test.getBlockEntity(POS,SurveyEntity.class);
        var signals = new java.util.ArrayList<Object[]>();
        var probe = sensor.grid.network.addComputer(UUID.randomUUID(),(n,a) -> {
            if (n.equals("motion") && a[4].equals("Scout")) signals.add(a);
            return true;
        });
        try {
            probe.connect(sensor.port);
            var cow = test.spawn(net.minecraft.world.entity.EntityTypes.COW,POS.east(2));
            cow.setCustomName(net.minecraft.network.chat.Component.literal("Scout"));
            cow.setInvisible(true);
            for (int i=0; i<10; i++) sensor.tick();
            cow.setInvisible(false);
            test.setBlock(POS.east(),Blocks.STONE);
            test.setBlock(POS.east().above(),Blocks.STONE);
            for (int i=0; i<10; i++) sensor.tick();
            test.assertTrue(signals.isEmpty(),"Detected invisible or hidden mob");
            test.setBlock(POS.east(),Blocks.AIR);
            test.setBlock(POS.east().above(),Blocks.AIR);
            for (int i=0; i<20; i++) sensor.tick();
            test.assertTrue(signals.size()==1 && signals.getFirst()[0].equals(sensor.port.address().toString()),"Wrong motion signal");
            cow.setPos(cow.position().add(-1,0,0));
            for (int i=0; i<10; i++) sensor.tick();
            test.assertTrue(signals.size()==2,"Missed movement");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void testRobotNavigation(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "navigation_upgrade", "sign_upgrade", "chunkloader_upgrade");
        var level = test.getLevel();
        var pos = pc.getBlockPos().relative(pc.front());
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.OAK_SIGN.defaultBlockState());
        checkUpgrades(test, pc, """
                local nav,s,l=get("navigation"),get("sign"),get("chunkloader")
                local x,y,z=nav.getPosition()
                assert(x==0 and z==0 and nav.getRange()==64 and #nav.findWaypoints(16)==0)
                assert(s.setValue("hello\\nrobot") and s.getValue()=="hello\\nrobot\\n\\n")
                local facing=nav.getFacing()
                assert(r.turn(true) and nav.getFacing()~=facing and not s.getValue())
                assert(r.move(1))
                local _,ny=nav.getPosition()
                assert(ny==y+1)
                l.setActive(false)
                assert(not l.isActive() and l.setActive(true) and l.isActive() and not l.setActive(true))
                """);
        var chunk = net.minecraft.world.level.ChunkPos.containing(pc.getBlockPos());
        test.assertTrue(pc.grid.loaders.containsKey(chunk),"No ticket");
        pc.toggle();
        test.assertTrue(!pc.grid.loaders.containsKey(chunk),"Leaked ticket");
        test.succeed();
    }

    @GameTest
    public void testRobotFlight(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "hover_upgrade_1", "angel_upgrade");
        test.assertTrue(pc.relocate(pc.getBlockPos().above(20),Direction.UP),"Flight setup");
        pc.cargo.setItem(0,new ItemStack(Items.STONE));
        checkUpgrades(test, pc, """
                for i=1,12 do assert(r.move(1)) end
                assert(r.place(1) and r.count()==0)
                """);
        test.assertTrue(test.getLevel().getBlockState(pc.getBlockPos().above()).is(Blocks.STONE), "Angel failed");
        test.getLevel().removeBlock(pc.getBlockPos().above(),false);
        test.getLevel().removeBlock(pc.getBlockPos(),false);
        test.succeed();
    }

    @GameTest
    public void testRobotFlightLimit(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "piston_upgrade");
        var pos = pc.getBlockPos();
        var level = test.getLevel();
        pc.cargo.setItem(0,new ItemStack(Items.COBBLESTONE));
        pos = pos.above(20);
        test.assertTrue(pc.relocate(pos,Direction.UP),"Flight setup");
        level.setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.above(),Blocks.OBSIDIAN.defaultBlockState());
        checkUpgrades(test, pc, """
                assert(not r.place(3) and r.count()==1)
                local p=get("piston")
                assert(not p.isSticky() and not p.push(1))
                """);
        level.removeBlock(pos.above(),false);
        var up = li.cil.oc.core.device.Robot.Direction.UP;
        for (int i=0;i<8;i++) test.assertTrue(pc.cargo.move(up), "Early ceiling");
        test.assertTrue(!pc.cargo.move(up) && pc.cargo.move(li.cil.oc.core.device.Robot.Direction.DOWN), "Flight limit");
        level.removeBlock(pc.getBlockPos(),false);
        level.removeBlock(pos.below(),false);
        test.succeed();
    }

    @GameTest
    public void testRobotStickyPiston(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "sticky_piston_upgrade", "hover_upgrade_2");
        var level = test.getLevel();
        var pos = pc.getBlockPos().above();
        level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.above(),Blocks.DIRT.defaultBlockState());
        checkUpgrades(test, pc, """
                local p=get("piston")
                assert(p.isSticky() and not p.pull(1) and p.push(1) and p.pull(1))
                """);
        test.assertTrue(level.getBlockState(pos).is(Blocks.STONE) && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.above(2)).is(Blocks.DIRT),"Piston lost blocks");
        test.succeed();
    }

    private static RobotComputer reloadRobot(GameTestHelper test, RobotComputer pc) {
        pc.toggle();
        var level = test.getLevel();
        var pos = pc.getBlockPos();
        var saved = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
        return (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
    }

    @GameTest
    public void testRobotDatabases(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "database_upgrade_1","database_upgrade_2","database_upgrade_3",
                "inventory_controller_upgrade","geolyzer");
        pc.cargo.setItem(0,new ItemStack(Items.DIAMOND,3));
        test.getLevel().setBlockAndUpdate(pc.getBlockPos().above(),Blocks.STONE.defaultBlockState());
        checkUpgrades(test,pc,"""
                local db={}
                for a in component.list("database") do
                  local d=component.proxy(a)
                  db[d.size()]=d
                end
                local i,d=get("inventory_controller"),db[9]
                assert(not i.storeInternal(1,d.address,9) and i.compareToDatabase(1,d.address,9,true))
                assert(d.get(9).name=="minecraft:diamond" and r.count()==3)
                local hash=d.computeHash(9)
                assert(#hash==64 and d.indexOf(hash)==9 and not d.copy(9,25,db[25].address))
                assert(db[25].clone(db[81].address)==25 and db[81].indexOf(hash)==25)
                assert(d.clear(9) and not d.get(9) and not d.clear(9))
                assert(not get("geolyzer").store(1,d.address,1) and d.get(1).name=="minecraft:stone")
                """);
        checkUpgrades(test,reloadRobot(test,pc),"""
                local n=0
                for a in component.list("database") do
                  local d=component.proxy(a)
                  if d.size()==9 then assert(d.get(1).name=="minecraft:stone" and not d.get(9))
                  else assert(d.get(25).name=="minecraft:diamond") end
                  n=n+1
                end
                assert(n==3 and r.count()==3)
                """);
        test.succeed();
    }

    @GameTest
    public void testRobotTanks(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "tank_upgrade","tank_upgrade","tank_controller_upgrade");
        var level = test.getLevel();
        var pos = pc.getBlockPos();
        level.setBlockAndUpdate(pos.above(),Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(pos.below(),Blocks.CAULDRON.defaultBlockState());
        pc.cargo.setItem(0,new ItemStack(Items.WATER_BUCKET));
        pc.cargo.setItem(1,new ItemStack(Items.LAVA_BUCKET));
        checkUpgrades(test,pc,"""
                local t=get("tank_controller")
                assert(r.tankCount()==2 and r.tankSpace()==16000 and r.selectTank()==1)
                assert(t.getTankLevelInSlot()==1000 and t.drain() and r.tankLevel()==1000)
                assert(t.getTankCapacity(0)==1000 and r.fill(0) and t.getTankLevel(0)==1000)
                assert(t.getFluidInTank(0,1).name=="minecraft:water" and r.drain(0))
                assert(r.tankLevel()==1000 and not r.drain(0))
                r.select(2)
                assert(not t.drain() and r.tankLevel()==1000)
                assert(r.compareFluid(1) and r.drain(1) and r.tankLevel()==2000)
                assert(r.transferFluidTo(2,500) and r.compareFluidTo(2))
                assert(t.getFluidInInternalTank(2).amount==500 and not r.fill(1,500))
                assert(r.fill(1) and r.tankLevel()==500)
                assert(r.selectTank(2)==2 and r.transferFluidTo(1) and r.tankLevel()==0)
                assert(t.drain() and r.transferFluidTo(1) and t.getFluidInInternalTank().name=="minecraft:water")
                """);
        test.assertTrue(pc.cargo.getItem(0).is(Items.BUCKET) && pc.cargo.getItem(1).is(Items.BUCKET)
                && level.getBlockState(pos.above()).is(Blocks.WATER),"Fluid loss");
        var loaded = reloadRobot(test,pc);
        checkUpgrades(test,loaded,"""
                r.select(1)
                assert(r.selectTank()==2 and r.tankLevel(1)==1000)
                assert(get("tank_controller").getFluidInInternalTank(1).name=="minecraft:lava")
                assert(get("tank_controller").fill() and r.tankLevel()==0)
                """);
        test.assertTrue(loaded.cargo.getItem(0).is(Items.WATER_BUCKET),"Lost saved fluid");
        test.succeed();
    }

    @GameTest
    public void testRobotTrading(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "trading_upgrade");
        var trader = test.spawn(net.minecraft.world.entity.EntityTypes.VILLAGER,POS.east());
        var offer = new net.minecraft.world.item.trading.MerchantOffer(new net.minecraft.world.item.trading.ItemCost(Items.EMERALD,2),
                new ItemStack(Items.BREAD,3),1,1,0);
        trader.getOffers().clear();
        trader.getOffers().add(offer);
        pc.cargo.setItem(0,new ItemStack(Items.EMERALD,3));
        for (int i = 1; i < pc.cargo.size(); i++) pc.cargo.setItem(i,new ItemStack(Items.STONE,64));
        checkUpgrades(test,pc,"""
                local t=get("trading")
                for _,v in ipairs(t.getTrades()) do
                  if v.output.name=="minecraft:bread" and v.input.size==2 then
                    local ok,why=t.trade(v.id)
                    assert(not ok and why=="no space")
                  end
                end
                """);
        test.assertTrue(offer.getUses()==0 && pc.cargo.countItem(Items.EMERALD)==3, "Charged for failed trade");
        pc.toggle();
        pc.cargo.setItem(1,ItemStack.EMPTY);
        checkUpgrades(test,pc,"""
                local t=get("trading")
                for _,v in ipairs(t.getTrades()) do
                  if v.output.name=="minecraft:bread" and v.input.size==2 then
                    assert(t.trade(v.id) and not t.trade(v.id) and r.count()==1)
                    break
                  end
                end
                """);
        test.assertTrue(offer.isOutOfStock() && pc.cargo.countItem(Items.BREAD)==3, "Trade failed");
        test.succeed();
    }

    @GameTest
    public void testRobotUpgrades(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "inventory_upgrade", "inventory_controller_upgrade", "crafting_upgrade",
                "battery_upgrade_3", "tractor_beam_upgrade", "experience_upgrade");
        test.assertTrue(pc.cargo.size() == 43 && pc.power().capacity() == 40000, "Wrong inventory or battery");
        var pos = pc.getBlockPos();
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.above(), Blocks.CHEST.defaultBlockState());
        var chest = (net.minecraft.world.Container)level.getBlockEntity(pos.above());
        chest.setItem(5, new ItemStack(Items.DIAMOND, 5));
        pc.cargo.setItem(0, new ItemStack(Items.OAK_PLANKS, 2));
        pc.cargo.setItem(4, new ItemStack(Items.OAK_PLANKS, 2));
        pc.cargo.setItem(12, new ItemStack(Items.IRON_AXE));
        pc.cargo.setItem(13, new ItemStack(Items.EXPERIENCE_BOTTLE));
        var loose = new net.minecraft.world.entity.item.ItemEntity(level, pos.getX()+2, pos.getY(), pos.getZ(), new ItemStack(Items.GOLD_INGOT));
        loose.setNoPickUpDelay();
        level.addFreshEntity(loose);
        firmware(pc, """
                local function get(t) return component.proxy(assert(component.list(t)(), t)) end
                local r, inv = get("robot"), get("inventory_controller")
                assert(r.inventorySize() == 43 and inv.getInventorySize(1) == 27)
                assert(inv.getStackInSlot(1,6).size == 5 and inv.getStackInInternalSlot(13).name == "minecraft:iron_axe")
                r.select(13)
                assert(inv.equip() and r.durability() == 1)
                assert(inv.getInventoryName(1) == "minecraft:chest")
                assert(inv.getAllStacks(1)[6].name == "minecraft:diamond")
                r.select(43)
                assert(inv.suckFromSlot(1,6,3)==3 and r.count()==3)
                assert(inv.dropIntoSlot(1,7,1) and r.count()==2)
                r.select(16)
                local ok, n = get("crafting").craft(8)
                assert(ok and n == 8 and r.count()==8)
                r.select(14)
                local xp = get("experience")
                assert(xp.consume() and xp.level() > 0)
                assert(get("tractor_beam").suck())
                r.setLightColor(0xabcdef)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 180; i++) step(pc);
        test.assertTrue(pc.powered() && pc.robot.lightColor() == 0xabcdef && pc.cargo.getItem(43).is(Items.IRON_AXE)
                && pc.cargo.getItem(15).is(Items.STICK) && pc.cargo.getItem(42).getCount() == 2
                && chest.getItem(6).getCount() == 1 && !loose.isAlive(), "Upgrade callbacks failed " + pc.error());
        pc.toggle();
        var saved = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
        var loaded = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
        test.assertTrue(loaded.cargo.size() == 43 && loaded.cargo.getItem(43).is(Items.IRON_AXE)
                && loaded.cargo.getItem(42).getCount() == 2, "Upgrade inventory did not survive a reload");
        level.destroyBlock(pos, true);
        var packed = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos)).stream().map(net.minecraft.world.entity.item.ItemEntity::getItem)
                .filter(stack -> stack.is(OCBlocks.ROBOT.get().asItem())).findFirst().orElseThrow();
        test.setBlock(POS, OCBlocks.DISASSEMBLER.get());
        var machine = test.getBlockEntity(POS, WorkshopEntity.class);
        machine.slots.setItem(13, packed.copy());
        test.setBlock(POS.east(), OCBlocks.ASSEMBLER.get());
        for (int i = 0; i < 2000; i++) machine.tick();
        var returned = test.getBlockEntity(POS.east(), WorkshopEntity.class).slots;
        test.assertTrue(returned.getItem(14).is(item("inventory_upgrade").getItem())
                && returned.getItem(19).has(DataComponents.CUSTOM_DATA), "Lost installed upgrades or XP");
        test.succeed();
    }

    @GameTest
    public void testRobotItemInventory(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "inventory_controller_upgrade");
        var box = new ItemStack(Items.SHULKER_BOX);
        pc.cargo.setItem(0, box);
        pc.cargo.setItem(1, new ItemStack(Items.OAK_PLANKS, 5));
        pc.cargo.setItem(2, new ItemStack(Items.SPRUCE_PLANKS));
        pc.cargo.setItem(3, new ItemStack(Items.SHULKER_BOX));
        test.setBlock(POS.above(), Blocks.CHEST);
        var chest = (net.minecraft.world.Container)test.getLevel().getBlockEntity(pc.getBlockPos().above());
        chest.setItem(0, new ItemStack(Items.OAK_PLANKS));
        chest.setItem(1, new ItemStack(Items.SPRUCE_PLANKS));
        firmware(pc, """
                local r = component.proxy(component.list("robot")())
                local i = component.proxy(component.list("inventory_controller")())
                assert(i.getItemInventorySize(1) == 27 and i.getItemInventorySize(2) == 0)
                r.select(2)
                assert(i.isEquivalentTo(3) and not i.isEquivalentTo(1))
                assert(i.areStacksEquivalent(1,1,2) and i.getSlotMaxStackSize(1,1) == 64 and i.getSlotMaxStackSize(1,3) == 0)
                assert(i.dropIntoItemInventory(1,27,3) == 3 and r.count() == 2)
                assert(i.suckFromItemInventory(1,27,1) == 1 and r.count() == 3)
                r.select(4)
                assert(i.dropIntoItemInventory(1,1) == 0 and r.count() == 1)
                r.setLightColor(0xabcdef)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 140; i++) step(pc);
        test.assertTrue(pc.robot.lightColor() == 0xabcdef && pc.cargo.count(1) == 3
                && box.get(DataComponents.CONTAINER).itemCopies().toList().get(26).getCount() == 2,
                "Item inventory transfer failed " + pc.error());
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void testRobotCraftingCapacity(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "crafting_upgrade");
        for (int i = 0; i < pc.cargo.size(); i++) pc.cargo.setItem(i, new ItemStack(Items.STONE, 64));
        for (int i : new int[]{0,1,2,4,5,6,8,9,10}) pc.cargo.setItem(i, new ItemStack(Items.IRON_INGOT, 2));
        firmware(pc, """
                local craft = component.proxy(component.list("crafting")()).craft
                local r = component.proxy(component.list("robot")())
                assert(not craft(1) and r.count() == 2)
                r.select(27)
                assert(r.drop(1))
                local ok, n = craft(1)
                assert(ok and n == 1 and r.count(1) == 1)
                r.setLightColor(0xabcdef)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i = 0; i < 90; i++) step(pc);
        test.assertTrue(pc.robot.lightColor() == 0xabcdef && pc.cargo.getItem(26).is(Items.IRON_BLOCK)
                && pc.cargo.countItem(Items.IRON_INGOT) == 9, "Craft was not atomic " + pc.error());
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void testRobotPowerUpgrades(GameTestHelper test) throws Exception {
        test.setTime(6000);
        var pc = upgraded(test, "generator_upgrade", "solar_generator_upgrade", "battery_upgrade_1");
        var old = OCConfig.UNLIMITED_POWER.get();
        try {
            OCConfig.UNLIMITED_POWER.set(false);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
            pc.power().configure(30000, 500, false);
            pc.cargo.setItem(0, new ItemStack(Items.COAL, 3));
            firmware(pc, """
                    local g = component.proxy(component.list("generator")())
                    assert(g.insert(3))
                    assert(g.count() >= 2)
                    assert(g.remove(1))
                    component.proxy(component.list("robot")()).setLightColor(0xabcdef)
                    while true do computer.pullSignal() end
                    """);
            pc.toggle();
            for (int i = 0; i < 120; i++) step(pc);
            test.assertTrue(pc.powered() && pc.robot.lightColor() == 0xabcdef && pc.power().stored() > 500
                    && pc.cargo.count(0) == 1, "No generator power " + pc.error());
            pc.toggle();
            var level = test.getLevel();
            var pos = pc.getBlockPos();
            var saved = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            double stored = pc.power().stored();
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos, level.getBlockState(pos), saved, level.registryAccess()));
            pc = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
            pc.upgrades.tick();
            test.assertTrue(pc.power().stored() == stored + 5, "Missing solar or generator power after reload "+(pc.power().stored()-stored)+" bright="+level.isBrightOutside()+" sky="+level.canSeeSky(pos.above())+" rain="+level.isRainingAt(pos.above())+" above="+level.getBlockState(pos.above()));
            stored = pc.power().stored();
            level.setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
            pc.upgrades.tick();
            test.assertTrue(pc.power().stored() == stored + 4, "Covered solar panel still generating power");
            var charger = BuiltInRegistries.BLOCK.getValue(OpenComputers.id("charger"));
            test.assertTrue(charger != Blocks.AIR, "Missing charger");
            test.setBlock(POS.east(), charger);
            var source = test.getBlockEntity(POS.east(), PowerEntity.class);
            source.battery().charge(150);
            double before = pc.power().stored();
            source.tickPower();
            test.assertTrue(pc.power().stored() == before + 100 && source.battery().stored() == 50, "Charger transfer");
        } finally {
            OCConfig.UNLIMITED_POWER.set(old);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
        test.succeed();
    }

    @GameTest
    public void testRobotInventoryActions(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pc = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
        var pos = pc.getBlockPos();
        var r = new Component<>(li.cil.oc.core.device.Robot.TYPE, pc.robot);
        li.cil.oc.core.component.CallContext context = (n,a) -> true;
        level.setBlockAndUpdate(pos.above(), Blocks.CHEST.defaultBlockState());
        var chest = (net.minecraft.world.Container)level.getBlockEntity(pos.above());
        pc.cargo.setItem(2, new ItemStack(Items.CHEST, 6));
        r.invoke("select", context, 3);
        test.assertTrue(Boolean.TRUE.equals(r.invoke("compare", context, 1)[0]), "Cannot compare a chest");
        test.assertTrue(Boolean.TRUE.equals(r.invoke("drop", context, 1, 4)[0]) && chest.countItem(Items.CHEST) == 4
                && pc.cargo.count(2) == 2, "Failed to insert into a chest");
        test.assertTrue(Integer.valueOf(3).equals(r.invoke("suck", context, 1, 3)[0]) && pc.cargo.count(2) == 5
                && chest.countItem(Items.CHEST) == 1, "Partial extraction lost items");
        chest.setItem(0, new ItemStack(Items.CHEST, 63));
        test.assertTrue(Boolean.TRUE.equals(r.invoke("drop", context, 1, 3)[0]) && chest.countItem(Items.CHEST) == 66
                && pc.cargo.count(2) == 2, "Stopped at the first partial stack");
        test.assertTrue(Integer.valueOf(3).equals(r.invoke("suck", context, 1, 3)[0]), "Could not refill cargo");
        for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, new ItemStack(Items.STONE, 64));
        test.assertTrue(Boolean.FALSE.equals(r.invoke("drop", context, 1)[0]) && pc.cargo.count(2) == 5,
                "Full chest ate the stack");
        test.assertTrue(Boolean.TRUE.equals(r.invoke("drop", context, 3, 2)[0]), "World drop failed");
        var dropped = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos.north())).getFirst();
        test.assertTrue(Boolean.FALSE.equals(r.invoke("suck", context, 3)[0]), "Ignored pickup delay");
        dropped.setNoPickUpDelay();
        dropped.setTarget(UUID.randomUUID());
        test.assertTrue(Boolean.FALSE.equals(r.invoke("suck", context, 3, 1)[0]) && dropped.getItem().getCount() == 2,
                "Ignored pickup ownership");
        dropped.setTarget(null);
        test.assertTrue(Integer.valueOf(1).equals(r.invoke("suck", context, 3, 1)[0])
                && dropped.getItem().getCount() == 1 && pc.cargo.count(2) == 4, "World pickup lost items");
        test.succeed();
    }

    @GameTest
    public void testRobotToolsAndCombat(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pc = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
        var pos = pc.getBlockPos();
        var r = new Component<>(li.cil.oc.core.device.Robot.TYPE, pc.robot);
        li.cil.oc.core.component.CallContext context = (n,a) -> true;
        level.setBlockAndUpdate(pos.north(), Blocks.DIRT.defaultBlockState());
        pc.cargo.setItem(27, new ItemStack(Items.IRON_HOE));
        test.assertTrue(Boolean.TRUE.equals(r.invoke("use", context, 3, 1)[0])
                && level.getBlockState(pos.north()).is(Blocks.FARMLAND)
                && (double)r.invoke("durability", context)[0] < 1, "Hoe was not used");
        level.removeBlock(pos.north(), false);
        var mob = net.minecraft.world.entity.EntityTypes.COW.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        mob.setPos(Vec3.atBottomCenterOf(pos.north()));
        level.addFreshEntity(mob);
        pc.cargo.setItem(27, new ItemStack(Items.IRON_SWORD));
        float before = mob.getHealth();
        test.assertTrue(Boolean.TRUE.equals(r.invoke("swing", context, 3)[0]) && mob.getHealth() <= before - 5
                && pc.cargo.getItem(27).isDamaged(), "Equipped weapon did not hit " + mob.getHealth());
        mob.discard();
        var sword = pc.cargo.getItem(27);
        sword.setDamageValue(sword.getMaxDamage() - 1);
        for (int i = 0; i < 2; i++) {
            var next = net.minecraft.world.entity.EntityTypes.COW.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            next.setPos(Vec3.atBottomCenterOf(pos.north()));
            level.addFreshEntity(next);
            test.assertTrue(Boolean.TRUE.equals(r.invoke("swing", context, 3)[0]) && pc.cargo.getItem(27).isEmpty(),
                    "Sword did not break");
            if (i == 1) test.assertTrue(next.getHealth() == next.getMaxHealth() - 1, "Retained broken sword damage");
            next.discard();
        }
        pc.cargo.setItem(27, new ItemStack(Items.BOW));
        test.assertFalse(Boolean.TRUE.equals(r.invoke("use", context, 3, null, false, 1)[0]), "Shot with no arrows");
        pc.cargo.setItem(5, new ItemStack(Items.ARROW, 2));
        test.assertTrue(Boolean.TRUE.equals(r.invoke("use", context, 3, null, false, 1)[0])
                && pc.cargo.count(5) == 1 && pc.cargo.getItem(27).isDamaged(), "Bow did not consume one arrow");
        test.succeed();
    }

    @GameTest
    public void testRobotProtectedMob(GameTestHelper test) throws Exception {
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var pc = (RobotComputer)test.getBlockEntity(POS, RobotEntity.class).computer();
        var r = new Component<>(li.cil.oc.core.device.Robot.TYPE, pc.robot);
        li.cil.oc.core.component.CallContext context = (n,a) -> true;
        var cow = net.minecraft.world.entity.EntityTypes.COW.create(test.getLevel(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        cow.setPos(Vec3.atBottomCenterOf(pc.getBlockPos().north()));
        test.getLevel().addFreshEntity(cow);
        var id = cow.getUUID();
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((p,l,h,e,hit) ->
                id.equals(e.getUUID()) ? InteractionResult.FAIL : InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((p,l,h,e,hit) ->
                id.equals(e.getUUID()) ? InteractionResult.FAIL : InteractionResult.PASS);
        pc.cargo.setItem(27, new ItemStack(Items.BUCKET));
        test.assertTrue(Boolean.FALSE.equals(r.invoke("use", context, 3)[0])
                && pc.cargo.getItem(27).is(Items.BUCKET), "Milked protected cow");
        pc.cargo.setItem(27, new ItemStack(Items.IRON_SWORD));
        test.assertTrue(Boolean.FALSE.equals(r.invoke("swing", context, 3)[0])
                && cow.getHealth() == cow.getMaxHealth() && !pc.cargo.getItem(27).isDamaged(), "Hit protected cow");
        test.succeed();
    }

    @GameTest
    public void testRobotTerrain(GameTestHelper test) throws Exception {
        var level = test.getLevel();
        test.setBlock(POS, OCBlocks.ROBOT.get());
        var chassis = test.getBlockEntity(POS, RobotEntity.class);
        var pc = chassis.computer();
        var host = (li.cil.oc.core.device.Robot.Host) chassis.cargo();
        var east = li.cil.oc.core.device.Robot.Direction.EAST;
        var west = li.cil.oc.core.device.Robot.Direction.WEST;
        var pos = pc.getBlockPos();
        var target = pos.east();
        for (var block : java.util.List.of(Blocks.SNOW, Blocks.SHORT_GRASS, Blocks.WATER, Blocks.LAVA)) {
            level.setBlockAndUpdate(target.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(target, block.defaultBlockState());
            var detected = host.detect(east);
            String kind = block == Blocks.WATER || block == Blocks.LAVA ? "liquid" : "replaceable";
            test.assertTrue(!detected.blocked() && kind.equals(detected.kind()), block + " detected as " + detected);
            test.assertTrue(host.move(east) && pc.getBlockPos().equals(target) && host.move(west)
                    && level.isEmptyBlock(target), "Robot did not clear " + block);
        }
        level.setBlockAndUpdate(target, Blocks.SNOW.defaultBlockState().setValue(
                net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 4));
        test.assertTrue(host.move(east) && host.move(west), "Layered snow stopped the robot");
        level.setBlockAndUpdate(target, Blocks.SNOW.defaultBlockState());
        var protectedPos = new java.util.concurrent.atomic.AtomicReference<>(target);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
                (world, player, location, state, entity) -> !location.equals(protectedPos.get()) || attempts.incrementAndGet() > 2);
        try {
            test.assertTrue(host.detect(east).blocked() && !host.move(east) && level.getBlockState(target).is(Blocks.SNOW),
                    "Robot cleared protected snow");
            var controller = new li.cil.oc.core.device.Robot(host, "Test", east);
            var component = new Component<>(li.cil.oc.core.device.Robot.TYPE, controller);
            test.assertTrue(Boolean.TRUE.equals(component.invoke("move", (n, a) -> true, 3)[0])
                    && host.move(west), "Allowed snow move failed");
            test.assertTrue(attempts.get() == 3, "Expected one permission event per action, got " + attempts.get());
        } finally {
            protectedPos.set(null);
        }
        for (var block : java.util.List.of(Blocks.SNOW_BLOCK, Blocks.TORCH, Blocks.STONE, Blocks.CHEST)) {
            level.setBlockAndUpdate(target, block.defaultBlockState());
            var detected = host.detect(east);
            test.assertTrue(detected.blocked() && !host.move(east) && level.getBlockState(target).is(block)
                    && pc.getBlockPos().equals(pos), "Destroyed obstacle " + block);
            if (block == Blocks.TORCH) test.assertTrue(detected.kind().equals("passable"), "Wrong torch detection");
        }
        test.succeed();
    }

    private static WiredEntity machineBlock(GameTestHelper test, BlockPos pos, String name) {
        var block = BuiltInRegistries.BLOCK.getValue(OpenComputers.id(name));
        test.assertTrue(block != Blocks.AIR && block.asItem() != Items.AIR, "Missing " + name);
        test.setBlock(pos, block);
        return test.getBlockEntity(pos, WiredEntity.class);
    }

    @GameTest
    public void waypointNavigation(GameTestHelper test) throws Exception {
        var pc = upgraded(test, "navigation_upgrade");
        var beacon = machineBlock(test, POS.east(2), "waypoint");
        var probe = pc.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
        try {
            probe.connect(beacon.port);
            var id = beacon.port.address();
            probe.invoke(id, "setLabel", "123456789012345678901234567890123");
            test.assertTrue(probe.invoke(id, "getLabel")[0].equals("12345678901234567890123456789012"), "Label limit");
            probe.invoke(id, "setLabel", "dock");
            test.setBlock(POS.east(2).above(), Blocks.REDSTONE_BLOCK);
            checkUpgrades(test, pc, """
                    local nav=get("navigation")
                    local w=nav.findWaypoints(4)[1]
                    assert(#nav.findWaypoints(1)==0 and w.address=="%s" and w.label=="dock")
                    assert(w.redstone==15 and w.position[1]==2 and w.position[3]==-1)
                    """.formatted(id));
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void splitNetwork(GameTestHelper test) throws Exception {
        var gate = machineBlock(test, POS, "net_splitter");
        var device = machineBlock(test, POS.east(), "geolyzer");
        var probe = gate.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
        try {
            probe.connect(gate.port);
            var id = gate.port.address();
            test.assertTrue(!probe.components().containsValue("geolyzer"), "Default side leaks");
            test.assertTrue((boolean)probe.invoke(id,"open",5)[0] && probe.components().containsValue("geolyzer"), "Open");
            test.assertTrue(!(boolean)probe.invoke(id,"open",5)[0], "Reopened");
            test.setBlock(POS.above(), Blocks.REDSTONE_BLOCK);
            test.assertTrue(!probe.canReach(device.port.address()), "Failed to invert");
            probe.invoke(id,"setSides",java.util.Map.of(5.0,true));
            test.assertTrue(probe.canReach(device.port.address()), "Cannot configure inverted side");
            test.setBlock(POS.above(), Blocks.AIR);
            test.assertTrue(!probe.canReach(device.port.address()), "Lost settings");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void carpetPower(GameTestHelper test) {
        var cell = (PowerEntity)machineBlock(test, POS, "carpeted_capacitor");
        machineBlock(test, POS.east(), "capacitor");
        cell.grid.flush();
        test.assertTrue(cell.battery().capacity()==2400, "Mixed capacitor bank");
        test.spawn(net.minecraft.world.entity.EntityTypes.SHEEP, POS.above());
        for (int i=0; i<20; i++) cell.tickPower();
        test.assertTrue(cell.battery().stored()==0, "Single sheep charged");
        test.spawn(net.minecraft.world.entity.EntityTypes.SHEEP, POS.above());
        for (int i=0; i<20; i++) cell.tickPower();
        test.assertTrue(cell.battery().stored()==3, "Pair did not charge");
        test.succeed();
    }

    @GameTest
    public void transposerRouting(GameTestHelper test) throws Exception {
        var bridge = machineBlock(test, POS, "transposer");
        var probe = bridge.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
        try {
            probe.connect(bridge.port);
            var id = bridge.port.address();
            test.setBlock(POS.west(), Blocks.BARREL);
            test.setBlock(POS.east(), Blocks.BARREL);
            var source = (net.minecraft.world.Container)test.getLevel().getBlockEntity(bridge.getBlockPos().west());
            var sink = (net.minecraft.world.Container)test.getLevel().getBlockEntity(bridge.getBlockPos().east());
            source.setItem(0,new ItemStack(Items.APPLE,10));
            sink.setItem(2,new ItemStack(Items.APPLE,61));
            test.assertTrue(probe.invoke(id,"getInventorySize",4)[0].equals(27), "Missing inventory");
            test.assertTrue(probe.invoke(id,"transferItem",4,5,8,1,3)[0].equals(3)
                    && source.getItem(0).getCount()==7 && sink.getItem(2).getCount()==64, "Partial transfer");
            test.assertTrue(probe.invoke(id,"transferItem",4,5,1,1,3)[0].equals(0)
                    && source.getItem(0).getCount()==7, "Full destination ate items");
            test.setBlock(POS.above(),Blocks.FURNACE);
            test.assertTrue(probe.invoke(id,"transferItem",4,1)[0].equals(0)
                    && source.getItem(0).getCount()==7, "Inserted through furnace output");
            test.setBlock(POS.north(),Blocks.LAVA_CAULDRON);
            test.setBlock(POS.south(),Blocks.CAULDRON);
            test.assertTrue(!(boolean)probe.invoke(id,"transferFluid",2,3,500)[0]
                    && probe.invoke(id,"getTankLevel",2)[0].equals(1000), "Lost partial bucket");
            test.assertTrue(probe.invoke(id,"transferFluid",2,3)[1].equals(1000)
                    && probe.invoke(id,"getTankLevel",2)[0].equals(0)
                    && probe.invoke(id,"getTankLevel",3)[0].equals(1000), "Fluid balance");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void adapterNeighbors(GameTestHelper test) throws Exception {
        test.setBlock(POS.east(), Blocks.NOTE_BLOCK);
        test.setBlock(POS.above(), Blocks.BARREL);
        var adapter = machineBlock(test, POS, "adapter");
        var probe = adapter.grid.network.addComputer(UUID.randomUUID(), (n,a) -> true);
        try {
            probe.connect(adapter.port);
            var note = probe.components().entrySet().stream().filter(e -> e.getValue().equals("note_block")).findFirst().orElseThrow().getKey();
            test.assertTrue((boolean)probe.invoke(note,"setPitch",25)[0] && probe.invoke(note,"getPitch")[0].equals(25), "Wrong pitch");
            test.setBlock(POS.east(),Blocks.AIR);
            test.assertTrue(!probe.components().containsKey(note),"Ghost driver");
            var player = near(test);
            var upgrade = item("inventory_controller_upgrade");
            var pos = adapter.getBlockPos();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos),Direction.NORTH,pos,false);
            adapter.getBlockState().useItemOn(upgrade, test.getLevel(),player,InteractionHand.MAIN_HAND,hit);
            var controller = probe.components().entrySet().stream().filter(e -> e.getValue().equals("inventory_controller")).findFirst().orElseThrow().getKey();
            test.assertTrue(upgrade.isEmpty() && probe.invoke(controller,"getInventorySize",1)[0].equals(27), "Adapter controller");
            adapter.getBlockState().useWithoutItem(test.getLevel(),player,hit);
            test.assertTrue(!probe.components().containsKey(controller), "Ghost upgrade");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void microcontrollerAssembly(GameTestHelper test) throws Exception {
        test.setBlock(POS, OCBlocks.ASSEMBLER.get());
        var bench = test.getBlockEntity(POS, WorkshopEntity.class);
        var frame = item("microcontroller_case_1");
        test.assertTrue(WorkshopEntity.accepts(10,frame,ItemStack.EMPTY), "Missing microcontroller assembly");
        test.assertTrue(!WorkshopEntity.accepts(6,item("hard_drive_1"),frame)
                && !WorkshopEntity.accepts(11,item("screen_1"),frame)
                && !WorkshopEntity.accepts(2,item("ram_1"),frame)
                && !WorkshopEntity.accepts(15,item("piston_upgrade"),frame), "Invalid sockets");
        bench.slots.setItem(10,frame);
        bench.slots.setItem(0,item("cpu_1"));
        bench.slots.setItem(1,item("ram_2"));
        bench.slots.setItem(3,item("redstone_card"));
        bench.slots.setItem(14,item("piston_upgrade"));
        test.assertTrue(!bench.command(0,true),"Assembled without EEPROM");
        bench.slots.setItem(8,item("eeprom"));
        test.assertTrue(bench.command(0,true),"Creative assembly");
        var packed = bench.slots.removeItemNoUpdate(13);
        test.assertTrue(packed.is(item("microcontroller").getItem()) && bench.canDisassemble(packed),"Recovery");
        var pc = (ComputerCaseEntity)machineBlock(test,POS,"microcontroller");
        pc.applyComponentsFromItemStack(packed);
        var external = machineBlock(test,POS.east(),"geolyzer");
        var probe = pc.grid.network.addComputer(UUID.randomUUID(),(n,a) -> true);
        try {
            probe.connect(external.port);
            var id = probe.components().entrySet().stream().filter(e -> e.getValue().equals("microcontroller")).findFirst().orElseThrow().getKey();
            firmware(pc,"""
                    assert(not next(component.list("geolyzer",true)))
                    local m=component.proxy(assert(component.list("microcontroller",true)()))
                    assert(m.isRunning() and m.isSideOpen(5) and m.setSideOpen(5,false))
                    assert(component.list("piston",true)())
                    component.invoke(assert(component.list("redstone",true)()),"setOutput",1,12)
                    while true do computer.pullSignal() end
                    """);
            test.assertTrue((boolean)probe.invoke(id,"start")[0],"Remote start");
            for (int i=0; i<100 && pc.signal(Direction.UP)!=12; i++) step(pc);
            test.assertTrue(pc.signal(Direction.UP)==12 && !(boolean)probe.invoke(id,"isSideOpen",5)[0]
                    && !probe.components().containsValue("piston"),"Isolation or firmware failed " + pc.error());
            test.assertTrue((boolean)probe.invoke(id,"stop")[0] && !pc.powered(),"Remote stop");
        } finally { probe.remove(); }
        test.succeed();
    }

    private static void printTicks(WiredEntity printer, int count) {
        var level = printer.getLevel();
        var state = printer.getBlockState();
        var ticker = state.getTicker(level,(net.minecraft.world.level.block.entity.BlockEntityType<BlockEntity>)printer.getType());
        for (int i=0; i<count; i++) ticker.tick(level,printer.getBlockPos(),state,printer);
    }

    @GameTest
    public void printerJob(GameTestHelper test) throws Exception {
        var printer = machineBlock(test,POS,"printer");
        var level = test.getLevel();
        var probe = printer.grid.network.addComputer(UUID.randomUUID(),(n,a) -> true);
        try {
            probe.connect(printer.port);
            var id = printer.port.address();
            test.assertTrue(probe.invoke(id,"commit")[0]==null,"Empty print");
            probe.invoke(id,"setLabel","Blue step");
            probe.invoke(id,"setButtonMode",true);
            probe.invoke(id,"setRedstoneEmitter",9);
            probe.invoke(id,"setLightLevel",6);
            probe.invoke(id,"setCollidable",true,false);
            probe.invoke(id,"addShape",0,0,0,16,4,16,"minecraft:stone",false,0x4050ff);
            probe.invoke(id,"addShape",0,0,0,16,2,16,"minecraft:stone",true);
            test.assertTrue((boolean)probe.invoke(id,"commit",1)[0],"Could not commit");
            printTicks(printer,120);
            var inv = (net.minecraft.world.Container)printer;
            test.assertTrue(inv.isEmpty(),"Printed for free");
            var player = near(test);
            var menu = ((MenuProvider)printer).createMenu(1,player.getInventory(),player);
            test.assertTrue(menu.getSlot(0).mayPlace(item("chamelium")) && menu.getSlot(2).mayPlace(item("ink_cartridge"))
                    && !menu.getSlot(3).mayPlace(item("chamelium")), "Printer slot restrictions");
            inv.setItem(0,item("chamelium").copyWithCount(2));
            inv.setItem(2,item("ink_cartridge"));
            printTicks(printer,40);
            test.assertTrue(probe.invoke(id,"status")[0].equals("busy"),"No print in progress");
            probe.invoke(id,"reset");
            var pos = printer.getBlockPos();
            var saved = printer.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(pos);
            level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess()));
            printer = test.getBlockEntity(POS,WiredEntity.class);
            inv = (net.minecraft.world.Container)printer;
            printTicks(printer,220);
            var result = inv.removeItemNoUpdate(3);
            test.assertTrue(result.is(item("print").getItem()) && result.getCount()==1
                    && result.getHoverName().getString().equals("Blue step")
                    && inv.getItem(2).is(item("empty_ink_cartridge").getItem()), "Lost print or cartridge");
            var at = pos.east();
            level.setBlockAndUpdate(at,BuiltInRegistries.BLOCK.getValue(OpenComputers.id("print")).defaultBlockState());
            level.getBlockEntity(at).applyComponentsFromItemStack(result);
            var state = level.getBlockState(at);
            test.assertTrue(state.getCollisionShape(level,at).bounds().maxY==0.25 && state.getLightEmission()==6,"Printed bounds");
            state.useWithoutItem(level,player,new BlockHitResult(Vec3.atCenterOf(at),Direction.UP,at,false));
            state = level.getBlockState(at);
            test.assertTrue(state.getCollisionShape(level,at).isEmpty() && level.getSignal(at,Direction.NORTH)==9,"Active print");
            state.tick(level,at,level.getRandom());
            test.assertTrue(level.getSignal(at,Direction.NORTH)==0,"Button stuck");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void bareMicrocontroller(GameTestHelper test) {
        test.setBlock(POS, OCBlocks.ASSEMBLER.get());
        var bench = test.getBlockEntity(POS,WorkshopEntity.class);
        bench.slots.setItem(10,item("microcontroller_case_2"));
        bench.slots.setItem(0,item("cpu_1"));
        bench.slots.setItem(1,item("ram_2"));
        bench.slots.setItem(8,item("eeprom"));
        test.assertTrue(bench.command(0,true),"Bare assembly");
        var packed = bench.slots.removeItemNoUpdate(13);
        test.assertTrue(bench.canDisassemble(packed),"Lost empty upgrade slots");
        var pc = (ComputerCaseEntity)machineBlock(test,POS,"microcontroller");
        pc.applyComponentsFromItemStack(packed);
        test.assertTrue(pc.inventory().getItem(0).is(item("cpu_1").getItem()) && pc.tier()==2,"Lost packed CPU");
        var level = test.getLevel();
        var pos = pc.getBlockPos();
        var saved = pc.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        level.setBlockEntity(BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess()));
        pc = test.getBlockEntity(POS,ComputerCaseEntity.class);
        test.assertTrue(pc.tier()==2 && pc.inventory().getItem(8).is(item("eeprom").getItem()),"Lost frame on load");
        test.succeed();
    }

    @GameTest
    public void microcontrollerUpgrades(GameTestHelper test) throws Exception {
        var bench = (WorkshopEntity)machineBlock(test,POS,"assembler");
        var frame = item("microcontroller_case_creative");
        test.assertTrue(!WorkshopEntity.accepts(3,item("graphics_card_1"),frame)
                && !WorkshopEntity.accepts(14,item("database_upgrade_1"),frame), "Unsupported microcontroller upgrade");
        bench.slots.setItem(10,frame);
        bench.slots.setItem(0,item("cpu_3"));
        bench.slots.setItem(1,item("ram_4"));
        bench.slots.setItem(8,item("eeprom"));
        bench.slots.setItem(3,item("redstone_card"));
        bench.slots.setItem(14,item("transposer"));
        bench.slots.setItem(15,item("battery_upgrade_1"));
        bench.slots.setItem(16,item("chunkloader_upgrade"));
        bench.slots.setItem(17,item("solar_generator_upgrade"));
        test.assertTrue(bench.command(0,true),"Cannot assemble automation controller");
        var packed = bench.slots.removeItemNoUpdate(13);
        var pc = (ComputerCaseEntity)machineBlock(test,POS,"microcontroller");
        pc.applyComponentsFromItemStack(packed);
        test.setBlock(POS.east(),Blocks.BARREL);
        test.setBlock(POS.west(),Blocks.BARREL);
        var level = test.getLevel();
        var src = (net.minecraft.world.Container)level.getBlockEntity(pc.getBlockPos().east());
        var dst = (net.minecraft.world.Container)level.getBlockEntity(pc.getBlockPos().west());
        src.setItem(0,new ItemStack(Items.APPLE,3));
        firmware(pc,"""
                local t=component.proxy(assert(component.list("transposer",true)()))
                assert(component.list("chunkloader",true)())
                assert(t.transferItem(5,4,2)==2)
                component.invoke(assert(component.list("redstone",true)()),"setOutput",1,12)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for (int i=0; i<100 && pc.signal(Direction.UP)!=12; i++) step(pc);
        test.assertTrue(pc.power().capacity()==10500 && src.countItem(Items.APPLE)==1 && dst.countItem(Items.APPLE)==2
                && pc.signal(Direction.UP)==12,"Microcontroller transposer failed "+pc.error());
        pc.toggle();
        test.succeed();
    }

    @GameTest
    public void splitterSideRoundTrip(GameTestHelper test) throws Exception {
        var gate = machineBlock(test,POS,"net_splitter");
        var probe = gate.grid.network.addComputer(UUID.randomUUID(),(n,a)->true);
        try {
            probe.connect(gate.port);
            var id = gate.port.address();
            probe.invoke(id,"open",4);
            var sides = probe.invoke(id,"getSides")[0];
            probe.invoke(id,"close",4);
            probe.invoke(id,"setSides",sides);
            test.assertTrue(sides.equals(probe.invoke(id,"getSides")[0]),"Lost side on round trip");
        } finally { probe.remove(); }
        test.succeed();
    }

    @GameTest
    public void microcontrollerLiveSave(GameTestHelper test) throws Exception {
        var pc = (ComputerCaseEntity)machineBlock(test,POS,"microcontroller");
        pc.applyComponentsFromItemStack(WorkshopEntity.sampleController());
        firmware(pc,"""
                local m=component.proxy(assert(component.list("microcontroller",true)()))
                local rs=component.proxy(assert(component.list("redstone",true)()))
                m.setSideOpen(5,false)
                rs.setOutput(1,8)
                while true do
                  local event=computer.pullSignal()
                  if event=="resume_test" then
                    assert(m.isRunning() and not m.isSideOpen(5))
                    rs.setOutput(1,13)
                  end
                end
                """);
        pc.toggle();
        for (int i=0; i<100 && pc.signal(Direction.UP)!=8; i++) step(pc);
        test.assertTrue(pc.signal(Direction.UP)==8,"Firmware never started");
        var id = pc.port.address();
        pc = reload(test,pc);
        test.assertTrue(pc.port.address().equals(id),"Changed internal controller address");
        pc.session().machine.signal("resume_test");
        for (int i=0; i<100 && pc.signal(Direction.UP)!=13; i++) step(pc);
        test.assertTrue(pc.signal(Direction.UP)==13,"Stale controller proxy " + pc.error());
        test.succeed();
    }

    @GameTest
    public void integratedGraphics(GameTestHelper test) throws Exception {
        test.assertTrue(CaseSocket.BUS1.accepts(item("component_bus_creative"),2,true)
                && !CaseSocket.BUS1.accepts(item("component_bus_creative"),1,true), "Creative bus slot");
        test.assertTrue(!CaseSocket.CPU.accepts(item("apu_1"),1) && CaseSocket.CPU.accepts(item("apu_1"),2)
                && !CaseSocket.CPU.accepts(item("apu_2"),2) && CaseSocket.CPU.accepts(item("apu_creative"),3), "APU tiers");
        var pc = upgraded(test);
        pc.parts.setItem(0,item("apu_2"));
        pc.parts.setItem(3,item("network_card"));
        checkUpgrades(test,pc,"""
                assert(get("gpu").totalMemory()==4000 and get("gpu").maxDepth()==1 and get("modem"))
                """);
        pc.toggle();
        pc.parts.setItem(0,item("cpu_3"));
        checkUpgrades(test,pc,"assert(not component.list('gpu')())\n");
        test.succeed();
    }

    @GameTest
    public void apuSocket(GameTestHelper test) {
        test.assertTrue(CaseSocket.CPU.accepts(item("apu_1"),2)
                && !WorkshopEntity.accepts(0,item("apu_1"),item("microcontroller_case_creative")), "APU socket");
        test.succeed();
    }

    @GameTest
    public void dataCards(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        for (int tier=1; tier<=3; tier++) {
            var card = item("data_card_"+tier);
            test.assertTrue(CaseSocket.CARD1.accepts(card,tier) && (tier == 1 || !CaseSocket.CARD1.accepts(card,tier-1)), "Data card tier "+tier);
            pc.parts.setItem(3,card);
            checkUpgrades(test,pc,"""
                    local d=get("data")
                    local tier=%d
                    local msg=string.char(0,255,16,0)
                    assert(d.getLimit()==1048576 and d.decode64(d.encode64(msg))==msg)
                    assert(d.inflate(d.deflate(msg))==msg and #d.crc32(msg)==4)
                    assert(#d.md5(msg)==16 and #d.sha256(msg)==32)
                    if tier>=2 then
                      local k,iv=d.random(16),d.random(16)
                      assert(d.decrypt(d.encrypt(msg,k,iv),k,iv)==msg and d.md5(msg,k)~=d.md5(msg))
                      assert(not pcall(d.random,1025))
                    else assert(not d.random) end
                    if tier==3 then
                      local pub,key=d.generateKeyPair(256)
                      assert(pub.isPublic() and not key.isPublic())
                      local copy=d.deserializeKey(pub.serialize(),pub.keyType())
                      local sig=d.ecdsa(msg,key)
                      assert(d.ecdsa(msg,copy,sig) and not d.ecdsa(msg.."!",pub,sig))
                      local p2,k2=d.generateKeyPair(256)
                      assert(d.ecdh(key,p2)==d.ecdh(k2,pub))
                    else assert(not d.ecdsa) end
                    """.formatted(tier));
            pc.toggle();
        }
        test.succeed();
    }

    @GameTest
    public void diagnosticCard(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        pc.parts.setItem(3,item("debug_card"));
        checkUpgrades(test,pc,"""
                local d=get("debug")
                assert(d.getX()==%d and d.getY()==%d and d.getZ()==%d)
                assert(d.isModLoaded("opencomputers") and not d.isModLoaded("nonexistent"))
                assert(not d.runCommand and not d.getPlayer and #d.getWorlds()>0)
                """.formatted(pc.getBlockPos().getX(),pc.getBlockPos().getY(),pc.getBlockPos().getZ()));
        test.succeed();
    }

    @GameTest
    public void internetDisabledByDefault(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        pc.parts.setItem(3,item("internet_card"));
        checkUpgrades(test,pc,"""
                local i=get("internet")
                assert(not i.isHttpEnabled() and not i.isTcpEnabled())
                local h,why=i.request("https://example.invalid/")
                assert(not h and why and not i.connect("example.invalid",80))
                """);
        test.succeed();
    }

    @GameTest
    public void advancedRedstone(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        pc.parts.setItem(3,item("redstone_card_2"));
        checkUpgrades(test,pc,"""
                local rs=get("redstone")
                rs.setOutput(3,9)
                assert(rs.getOutput(3)==9)
                assert(rs.setBundledOutput(3,15,201)==0 and rs.getBundledOutput(3)[15]==201)
                assert(rs.getBundledInput(3,15)==0 and not pcall(rs.getBundledInput,3,16))
                assert(rs.setWirelessFrequency(123)==0 and rs.getWirelessFrequency()==123)
                assert(not rs.setWirelessOutput(true) and rs.getWirelessOutput())
                """);
        pc.parts.removeItem(3,1);
        test.assertTrue(pc.redstone.output(3)==0,"Advanced redstone output leaked");
        test.succeed();
    }

    @GameTest
    public void pairedRedstoneCards(GameTestHelper test) throws Exception {
        test.setBlock(POS, OCBlocks.CASES.get(2).get());
        test.setBlock(POS.above(), OCBlocks.CASES.get(2).get());
        var sender = test.getBlockEntity(POS,ComputerCaseEntity.class);
        var receiver = test.getBlockEntity(POS.above(),ComputerCaseEntity.class);
        for (var pc : java.util.List.of(sender,receiver)) {
            pc.parts.setItem(0,item("cpu_3"));
            pc.parts.setItem(1,item("ram_4"));
            pc.parts.setItem(3,item("redstone_card_2"));
        }
        firmware(sender,"""
                local rs=component.proxy(component.list("redstone")())
                rs.setWirelessFrequency(765)
                rs.setWirelessOutput(true)
                rs.setBundledOutput(1,{[1]=25,[2]=300})
                while true do computer.pullSignal() end
                """);
        firmware(receiver,"""
                local rs=component.proxy(component.list("redstone")())
                assert(not rs.getWirelessInput())
                rs.setWirelessFrequency(765)
                assert(rs.getWirelessInput() and rs.getBundledInput(0,1)==25 and rs.getBundledInput(0,2)==255)
                rs.setOutput(3,6)
                repeat
                  local name,addr,side,old,new,color=computer.pullSignal()
                until name=="redstone_changed" and side==0 and color==1 and old==25 and new==0
                assert(not rs.getWirelessInput())
                rs.setOutput(3,12)
                while true do computer.pullSignal() end
                """);
        sender.toggle();
        for(int i=0;i<60;i++) step(sender);
        receiver.toggle();
        for(int i=0;i<60;i++) step(receiver);
        test.assertTrue(receiver.redstone.output(3)==6,"Missing advanced signals "+sender.error()+receiver.error());
        sender.parts.removeItem(3,1);
        for(int i=0;i<60;i++) step(receiver);
        test.assertTrue(receiver.redstone.output(3)==12,"Unplugged card still transmitting "+receiver.error());
        test.succeed();
    }

    @GameTest
    public void relayProcessor(GameTestHelper test) {
        test.setBlock(POS,OCBlocks.RELAY.get());
        var block = test.getBlockEntity(POS,RelayEntity.class);
        block.grid.flush();
        test.assertTrue(RelayEntity.accepts(0,item("apu_1")),"Missing relay APU support");
        block.parts.setItem(0,item("apu_1"));
        test.assertTrue(block.relay().delay()==2,"Relay should use the CPU tier");
        test.succeed();
    }

    @GameTest
    public void swapProcessor(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        checkUpgrades(test,pc,"assert(not component.list('gpu')())\n");
        pc.parts.setItem(0,item("apu_2"));
        test.assertTrue(!pc.powered(),"Swapping CPU for APU kept running");
        test.succeed();
    }

    @GameTest
    public void bundledTables(GameTestHelper test) throws Exception {
        var pc = upgraded(test);
        pc.parts.setItem(3,item("redstone_card_2"));
        checkUpgrades(test,pc,"""
                local rs=get("redstone")
                local prev=rs.setBundledOutput({[0]={[2]=12},[3]={[0]=1}})
                assert(prev[0][2]==0 and rs.getBundledOutput()[0][2]==12 and rs.getBundledOutput(3,0)==1)
                assert(not pcall(rs.setBundledOutput,{[0]={[2]=0},[1]={[16]=0}}))
                assert(rs.getBundledOutput(0,2)==12)
                """);
        test.succeed();
    }

    @GameTest
    public void redstoneCheckpoint(GameTestHelper test) throws Exception {
        test.setBlock(POS,OCBlocks.CASES.get(2).get());
        var pc = test.getBlockEntity(POS,ComputerCaseEntity.class);
        pc.parts.setItem(0,item("cpu_3"));
        pc.parts.setItem(1,item("ram_4"));
        pc.parts.setItem(3,item("redstone_card_2"));
        firmware(pc,"""
                local rs=component.proxy(component.list("redstone")())
                rs.setWirelessFrequency(8181)
                rs.setWirelessOutput(true)
                rs.setBundledOutput(1,2,130)
                while true do computer.pullSignal() end
                """);
        pc.toggle();
        for(int i=0;i<60;i++) step(pc);
        pc = reload(test,pc);
        var radio = pc.session().machine.node();
        var id = radio.components().entrySet().stream().filter(e->e.getValue().equals("redstone")).findFirst().orElseThrow().getKey();
        test.assertTrue((boolean)radio.invoke(id,"getWirelessOutput")[0]
                && (int)radio.invoke(id,"getBundledOutput",1,2)[0]==130,"Live outputs lost");
        pc.toggle();
        firmware(pc,"while true do computer.pullSignal() end");
        pc.toggle();
        for(int i=0;i<20;i++) step(pc);
        pc = reload(test,pc);
        radio = pc.session().machine.node();
        test.assertTrue((int)radio.invoke(id,"getWirelessFrequency")[0]==8181
                && !(boolean)radio.invoke(id,"getWirelessOutput")[0]
                && (int)radio.invoke(id,"getBundledOutput",1,2)[0]==0,"Old outputs returned after cold boot");
        test.succeed();
    }

    private static ItemStack portable(GameTestHelper test,String shell,String cpu,String... upgrades) {
        test.setBlock(POS,OCBlocks.ASSEMBLER.get());
        var bench = test.getBlockEntity(POS,WorkshopEntity.class);
        var base = item(shell);
        test.assertTrue(WorkshopEntity.accepts(10,base,ItemStack.EMPTY),"Unsupported "+shell);
        bench.slots.setItem(10,base);
        bench.slots.setItem(0,item(cpu));
        bench.slots.setItem(1,item(shell.startsWith("tablet") ? "ram_4" : "ram_2"));
        bench.slots.setItem(8,item("eeprom"));
        for(int i=0;i<upgrades.length;i++) bench.slots.setItem(14+i,item(upgrades[i]));
        test.assertTrue(bench.command(0,true),"Could not assemble "+shell);
        var result = bench.slots.removeItem(13,1);
        test.assertTrue(!result.isEmpty() && result.is(item(shell.split("_")[0]).getItem()),"Wrong device");
        return result;
    }

    @GameTest
    public void droneAssembly(GameTestHelper test) {
        var device = portable(test,"drone_case_1","cpu_1","inventory_upgrade","leash_upgrade");
        var base = item("drone_case_1");
        test.assertTrue(!WorkshopEntity.accepts(0,item("apu_1"),base)
                && !WorkshopEntity.accepts(9,item("openos_disk"),base)
                && !WorkshopEntity.accepts(3,item("graphics_card_1"),base)
                && !WorkshopEntity.accepts(3,item("network_card"),base)
                && WorkshopEntity.accepts(3,item("wireless_network_card_2"),base)
                && !WorkshopEntity.accepts(16,item("leash_upgrade"),base)
                && !WorkshopEntity.accepts(14,item("leash_upgrade"),item("computer_case_3")),"Drone sockets");
        test.setBlock(POS.east(),OCBlocks.DISASSEMBLER.get());
        var recycler = test.getBlockEntity(POS.east(),WorkshopEntity.class);
        recycler.slots.setItem(13,device);
        test.assertTrue(recycler.command(0,true),"Drone not reversible");
        var bench = test.getBlockEntity(POS,WorkshopEntity.class);
        test.assertTrue(bench.slots.getItem(15).is(item("leash_upgrade").getItem()) && bench.command(0,true),"Drone lost parts");
        test.succeed();
    }

    @GameTest
    public void tabletAssembly(GameTestHelper test) {
        var tablet = portable(test,"tablet_case_2","apu_2","geolyzer");
        var base = item("tablet_case_1");
        test.assertTrue(WorkshopEntity.accepts(0,item("apu_1"),base)
                && !WorkshopEntity.accepts(0,item("apu_2"),base)
                && WorkshopEntity.accepts(6,item("hard_drive_2"),base)
                && !WorkshopEntity.accepts(7,item("hard_drive_1"),base)
                && !WorkshopEntity.accepts(14,item("inventory_upgrade"),base)
                && !WorkshopEntity.accepts(11,item("screen_1"),base),"Tablet sockets");
        test.setBlock(POS.east(),OCBlocks.DISASSEMBLER.get());
        var recycler = test.getBlockEntity(POS.east(),WorkshopEntity.class);
        recycler.slots.setItem(13,tablet);
        test.assertTrue(recycler.command(0,true),"Tablet not reversible");
        var bench = test.getBlockEntity(POS,WorkshopEntity.class);
        test.assertTrue(bench.slots.getItem(0).is(item("apu_2").getItem())
                && bench.slots.getItem(14).is(item("geolyzer").getItem()) && bench.command(0,true),"Tablet lost parts");
        test.succeed();
    }

    private static void programDevice(ItemStack device, String script) throws Exception {
        var contents = device.get(DataComponents.CONTAINER);
        var parts = new net.minecraft.world.SimpleContainer(19);
        contents.copyInto(parts.getItems());
        var chip = new li.cil.oc.core.device.Eeprom();
        new Component<>(li.cil.oc.core.device.Eeprom.TYPE,chip).invoke("set",(n,a)->true,script);
        byte[] bytes = chip.snapshot();
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,parts.getItem(8),tag -> {
            tag.putString("oc_id",UUID.randomUUID().toString());
            tag.putByteArray("oc_chip",bytes);
        });
        device.set(DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(parts.getItems()));
    }

    @GameTest
    public void deployDrone(GameTestHelper test) throws Exception {
        var device = portable(test,"drone_case_2","cpu_1","inventory_upgrade","geolyzer","leash_upgrade");
        programDevice(device,"""
                local d=component.proxy(component.list("drone")())
                assert(d.inventorySize()==4 and component.list("leash")() and component.list("geolyzer")())
                assert(d.setAcceleration(9)==2 and d.getMaxVelocity()==8)
                assert(d.setStatusText("Flying home now")=="Flying hom")
                d.move(1,0,0)
                assert(d.getOffset()>0.8)
                while d.getOffset()>0.02 do computer.pullSignal(.05) end
                d.setStatusText("arrived")
                while true do computer.pullSignal() end
                """);
        var level = test.getLevel();
        var player = near(test);
        player.setItemInHand(InteractionHand.MAIN_HAND,device);
        var pos = test.absolutePos(POS);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0,.5,0),Direction.UP,pos,false);
        device.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
        var drones = level.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(pos).inflate(2),
                e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).equals(OpenComputers.id("drone")));
        test.assertTrue(drones.size()==1 && player.getMainHandItem().isEmpty(),"Deployment failed");
        var drone = (DroneEntity)drones.getFirst();
        drone.computer.clock = () -> drone.computer.uptime()*50_000_000L;
        player.setShiftKeyDown(true);
        drone.interact(player,InteractionHand.MAIN_HAND,Vec3.ZERO);
        for(int i=0;i<180;i++) { drone.tick(); drone.computer.awaitExecution(); }
        test.assertTrue(drone.computer.powered(),"Drone failed "+drone.computer.error());
        test.assertTrue(Math.abs(drone.getX()-pos.getX()-1.5)<0.03,"Drone did not reach its target "+drone.position());
        drone.computer.power().configure(5000,2100,false);
        test.setBlock(POS.east().above(2),OCBlocks.CHARGER.get());
        var charger = test.getBlockEntity(POS.east().above(2),PowerEntity.class);
        charger.battery().charge(150);
        charger.tickPower();
        test.assertTrue(drone.computer.power().stored()==2200 && charger.battery().stored()==50,"Drone did not charge");
        player.setItemInHand(InteractionHand.MAIN_HAND,item("wrench"));
        drone.interact(player,InteractionHand.MAIN_HAND,Vec3.ZERO);
        test.assertTrue(drone.isRemoved(),"Scrench pickup failed");
        test.succeed();
    }

    @GameTest
    public void useTablet(GameTestHelper test) throws Exception {
        var device = portable(test,"tablet_case_2","apu_2","geolyzer");
        programDevice(device,"""
                local t=component.proxy(component.list("tablet")())
                assert(t.getYaw()==60 and t.getPitch()==10 and component.list("geolyzer")())
                local gpu=component.proxy(component.list("gpu")())
                assert(gpu.set(1,1,"Handheld"))
                repeat local name,data=computer.pullSignal()
                  if name=="tablet_use" then gpu.set(1,2,data.name) end
                until false
                """);
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        player.setYRot(60);
        player.setXRot(10);
        player.setItemInHand(InteractionHand.MAIN_HAND,device);
        device.getItem().use(test.getLevel(),player,InteractionHand.MAIN_HAND);
        test.assertTrue(player.containerMenu instanceof TerminalMenu,"Tablet terminal missing");
        var menu = (TerminalMenu)player.containerMenu;
        test.assertTrue(menu.stillValid(player) && menu.hasKeyboard(),"Tablet lost keyboard");
        var pc = LevelComputers.grid(test.getLevel()).tablets.get(device);
        for (int i=0;i<35;i++) { pc.update(); pc.awaitExecution(); }
        test.assertTrue(menu.screen.currentDisplay()!=null && text(menu.screen.currentDisplay()).contains("Handheld"),
                "Tablet firmware did not run "+pc.error());
        var pos = test.absolutePos(POS.below());
        test.setBlock(POS.below(),Blocks.GOLD_BLOCK);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0,.5,0),Direction.UP,pos,false);
        device.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
        for (int i=0;i<35;i++) { pc.update(); pc.awaitExecution(); }
        test.assertTrue(text(menu.screen.currentDisplay()).contains("minecraft:gold_block"),"No tablet_use scan");
        player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        test.assertTrue(!menu.stillValid(player) && !menu.clickMenuButton(player,321),"Stale tablet access");
        test.succeed();
    }

    @GameTest
    public void tabletCharging(GameTestHelper test) throws Exception {
        var device = portable(test,"tablet_case_1","apu_1");
        programDevice(device,"while true do computer.pullSignal() end");
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        player.setItemInHand(InteractionHand.MAIN_HAND,device);
        device.getItem().use(test.getLevel(),player,InteractionHand.MAIN_HAND);
        var pc = LevelComputers.grid(test.getLevel()).tablets.get(device);
        pc.power().configure(10000,500,false);
        test.setBlock(POS.east(),OCBlocks.CHARGER.get());
        var charger = test.getBlockEntity(POS.east(),PowerEntity.class);
        charger.battery().charge(50);
        charger.tickPower();
        test.assertTrue(pc.power().stored()==550 && charger.battery().stored()==0,"Tablet did not charge");
        player.setShiftKeyDown(true);
        device.getItem().use(test.getLevel(),player,InteractionHand.MAIN_HAND);
        test.assertTrue(pc.isRemoved() && device.get(DataComponents.CUSTOM_DATA).copyTag().getDoubleOr("oc_energy",0)==550,
                "Tablet lost charge at shutdown");
        charger.battery().charge(50);
        charger.tickPower();
        test.assertTrue(device.get(DataComponents.CUSTOM_DATA).copyTag().getDoubleOr("oc_energy",0)==600,
                "Stopped tablet did not charge");
        test.succeed();
    }

    @GameTest
    public void portableSamples(GameTestHelper test) {
        var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(OpenComputers.id("main"));
        var level = test.getLevel();
        tab.buildContents(new net.minecraft.world.item.CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(),false,level.registryAccess()));
        var samples = tab.getDisplayItems();
        var device = samples.stream().filter(s -> s.is(item("tablet").getItem())).findFirst().orElseThrow().copy();
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        player.setItemInHand(InteractionHand.MAIN_HAND,device);
        device.getItem().use(level,player,InteractionHand.MAIN_HAND);
        var pc = LevelComputers.grid(level).tablets.get(device);
        test.assertTrue(pc!=null,"Missing Creative tablet");
        await(test,pc,"OpenOS",1200);
        player.setShiftKeyDown(true);
        device.getItem().use(level,player,InteractionHand.MAIN_HAND);
        var drone = samples.stream().filter(s -> s.is(item("drone").getItem())).findFirst().orElseThrow().copy();
        var parts = WorkshopEntity.portableParts(drone);
        test.assertTrue(!parts.isEmpty(),"Missing Creative drone");
        var entity = new DroneEntity(li.cil.oc.world.entity.OCEntityTypes.DRONE.get(),level);
        entity.setPos(Vec3.atCenterOf(test.absolutePos(POS.above())));
        entity.computer.install(parts,5000);
        entity.computer.mount();
        entity.computer.toggle();
        for(int i=0;i<45;i++) step(entity.computer);
        test.assertTrue(entity.computer.powered() && entity.computer.robot.lightColor()==0x00ffff,"Sample drone did not boot");
        entity.discard();
        test.succeed();
    }

    @GameTest
    public void droneReload(GameTestHelper test) throws Exception {
        var device = portable(test,"drone_case_2","cpu_1","inventory_upgrade","leash_upgrade");
        programDevice(device,"""
                local d=component.proxy(component.list("drone")())
                assert(d.getV1elocity()==8 and not d.turn)
                assert(d.setStatusText("0123456789xxx\\nsecond\\nthird")=="0123456789\\nsecond")
                d.setAcceleration(0)
                d.move(1.23,0,0)
                assert(d.getOffset()==1.25)
                d.setLightColor(123)
                repeat until computer.pullSignal()=="resume"
                assert(d.getStatusText()=="0123456789\\nsecond" and d.getAcceleration()==0 and d.getOffset()==1.25)
                d.setLightColor(456)
                while true do computer.pullSignal() end
                """);
        var level = test.getLevel();
        var type = li.cil.oc.world.entity.OCEntityTypes.DRONE.get();
        var first = new DroneEntity(type,level);
        first.setPos(Vec3.atCenterOf(test.absolutePos(POS.above())));
        first.computer.install(WorkshopEntity.portableParts(device),4321);
        first.computer.mount();
        first.computer.cargo.setItem(2,new ItemStack(Items.DIAMOND,3));
        first.computer.toggle();
        for (int i=0;i<75;i++) step(first.computer);
        test.assertTrue(first.computer.robot.lightColor()==123,"Drone startup "+first.computer.error());
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(ProblemReporter.DISCARDING,level.registryAccess());
        first.saveWithoutId(output);
        var power = first.computer.power().stored();
        first.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
        test.assertTrue(first.computer.port==null && first.computer.session()==null,"Leaked unloaded drone");
        var second = new DroneEntity(type,level);
        second.load(TagValueInput.create(ProblemReporter.DISCARDING,level.registryAccess(),output.buildResult()));
        var pc = second.computer;
        test.assertTrue(pc.cargo.size()==4 && pc.cargo.count(2)==3 && pc.power().stored()==power,"Drone lost contents");
        second.tick();
        pc.awaitExecution();
        test.assertTrue(pc.session()!=null && pc.session().machine.signal("resume"),"Drone did not resume "+pc.error());
        for(int i=0;i<60;i++) step(pc);
        test.assertTrue(pc.robot.lightColor()==456,"Drone checkpoint "+pc.error());
        second.discard();
        test.succeed();
    }

    @GameTest
    public void blockedDrone(GameTestHelper test) {
        var device = portable(test,"drone_case_1","cpu_1");
        var player = near(test);
        player.setItemInHand(InteractionHand.MAIN_HAND,device);
        var pos = test.absolutePos(POS);
        test.setBlock(POS.above(),Blocks.STONE);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0,.5,0),Direction.UP,pos,false);
        device.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
        test.assertTrue(player.getMainHandItem()==device && !device.isEmpty()
                && test.getLevel().getEntitiesOfClass(DroneEntity.class,new net.minecraft.world.phys.AABB(pos.above())).isEmpty(),
                "Blocked deployment consumed or duplicated a drone");
        test.succeed();
    }

    @GameTest
    public void droneLeash(GameTestHelper test) throws Exception {
        var device = portable(test,"drone_case_1","cpu_1","leash_upgrade");
        programDevice(device,"""
                local d=component.proxy(component.list("drone")())
                local l=component.proxy(component.list("leash")())
                assert(d.inventorySize()==0 and not d.suck(5))
                assert(not l.leash(4))
                assert(l.leash(5))
                d.setLightColor(123)
                while true do computer.pullSignal() end
                """);
        var level = test.getLevel();
        var drone = new DroneEntity(li.cil.oc.world.entity.OCEntityTypes.DRONE.get(),level);
        drone.setPos(Vec3.atCenterOf(test.absolutePos(POS.above())));
        drone.computer.install(WorkshopEntity.portableParts(device),5000);
        drone.computer.mount();
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        drone.interact(player,InteractionHand.MAIN_HAND,Vec3.ZERO);
        var menu = player.containerMenu;
        test.assertTrue(menu.slots.size()==45 && !menu.getSlot(0).mayPlace(new ItemStack(Items.APPLE))
                && menu.getSlot(8).mayPlace(new ItemStack(Items.STONE_PICKAXE)) && menu.getSlot(8).getMaxStackSize()==1,
                "Drone tool slot");
        var sheep = test.spawn(net.minecraft.world.entity.EntityTypes.SHEEP,POS.above().east());
        drone.computer.toggle();
        for (int i=0;i<45;i++) step(drone.computer);
        test.assertTrue(sheep.getLeashHolder()==drone && drone.computer.robot.lightColor()==123,
                "Could not leash sheep "+drone.computer.error());
        drone.computer.toggle();
        test.assertTrue(!sheep.isLeashed(),"Did not release sheep");
        drone.discard();
        test.assertTrue(!menu.stillValid(player),"Discarded cargo still accessible");
        test.succeed();
    }

    @GameTest
    public void tabletMedia(GameTestHelper test) {
        var tablet = portable(test,"tablet_case_2","apu_2");
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND,tablet);
        player.setShiftKeyDown(true);
        tablet.getItem().use(test.getLevel(),player,InteractionHand.MAIN_HAND);
        test.assertTrue(player.containerMenu instanceof DiskDriveMenu,"Missing tablet disk slot");
        var menu = (DiskDriveMenu)player.containerMenu;
        test.assertTrue(menu.stillValid(player) && menu.getSlot(0).mayPlace(item("openos_disk"))
                && !menu.getSlot(0).mayPlace(item("hard_drive_1")),"Bad tablet media filter");
        menu.getSlot(0).set(item("openos_disk"));
        test.assertTrue(WorkshopEntity.portableParts(tablet).get(9).is(item("openos_disk").getItem()),"Lost tablet media");
        test.assertTrue(menu.quickMoveStack(player,0).is(item("openos_disk").getItem())
                && WorkshopEntity.portableParts(tablet).get(9).isEmpty(),"Tablet media duplicated");
        player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        test.assertTrue(!menu.stillValid(player),"Stale tablet media menu");
        test.succeed();
    }

    @GameTest
    public void tabletBlockUse(GameTestHelper test) {
        var tablet = portable(test,"tablet_case_1","apu_1");
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(test.absolutePos(POS)));
        player.setItemInHand(InteractionHand.MAIN_HAND,tablet);
        var pos = test.absolutePos(POS.below());
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0,.5,0),Direction.UP,pos,false);
        var use = new UseOnContext(player,InteractionHand.MAIN_HAND,hit);
        test.assertTrue(tablet.getItem().useOn(use).consumesAction() && player.containerMenu instanceof TerminalMenu,
                "Block use should open a stopped tablet exactly once");
        var menu = player.containerMenu;
        player.setShiftKeyDown(true);
        test.assertTrue(tablet.getItem().useOn(use).consumesAction() && !menu.stillValid(player),
                "Block use should stop tablet");
        test.succeed();
    }

    @GameTest
    public void droneToolProtection(GameTestHelper test) throws Exception {
        var device = portable(test,"drone_case_2","cpu_1","generator_upgrade","inventory_controller_upgrade");
        programDevice(device,"""
                local d=component.proxy(component.list("drone")())
                assert(d.inventorySize()==0)
                assert(not component.proxy(component.list("generator")()).insert(1))
                assert(not component.proxy(component.list("inventory_controller")()).equip())
                d.setLightColor(654)
                while true do computer.pullSignal() end
                """);
        var drone = new DroneEntity(li.cil.oc.world.entity.OCEntityTypes.DRONE.get(),test.getLevel());
        drone.setPos(Vec3.atCenterOf(test.absolutePos(POS.above())));
        var pc = drone.computer;
        pc.install(WorkshopEntity.portableParts(device),2500);
        pc.mount();
        pc.cargo.setItem(0,new ItemStack(Items.DIAMOND_PICKAXE));
        pc.toggle();
        for(int i=0;i<45;i++) step(pc);
        test.assertTrue(pc.robot.lightColor()==654 && pc.cargo.getItem(0).is(Items.DIAMOND_PICKAXE),
                "No cargo slots should expose tool as inventory "+pc.error());
        drone.discard();
        test.succeed();
    }

    @GameTest
    public void droneGenerator(GameTestHelper test) throws Exception {
        var device = portable(test,"drone_case_1","cpu_1","generator_upgrade","inventory_upgrade");
        programDevice(device,"""
                assert(component.proxy(component.list("generator")()).insert(1))
                component.proxy(component.list("drone")()).setLightColor(654)
                while true do computer.pullSignal() end
                """);
        var drone = new DroneEntity(li.cil.oc.world.entity.OCEntityTypes.DRONE.get(),test.getLevel());
        drone.setPos(Vec3.atCenterOf(test.absolutePos(POS.above())));
        var pc = drone.computer;
        pc.install(WorkshopEntity.portableParts(device),2500);
        pc.mount();
        pc.cargo.setItem(0,new ItemStack(Items.COAL));
        pc.toggle();
        for(int i=0;i<45;i++) step(pc);
        test.assertTrue(pc.robot.lightColor()==654 && pc.cargo.getItem(0).isEmpty(),"Flying generator "+pc.error());
        drone.discard();
        test.succeed();
    }

    @GameTest
    public void robotContainers(GameTestHelper test) throws Exception {
        test.setBlock(POS,OCBlocks.ASSEMBLER.get());
        var bench=test.getBlockEntity(POS,WorkshopEntity.class);
        var player=near(test);
        var base=item("computer_case_3");
        var card=item("card_container_3");
        var upgrade=item("upgrade_container_2");
        test.assertTrue(!card.isEmpty() && WorkshopEntity.accepts(20,card,base)
                && !WorkshopEntity.accepts(21,card,base) && WorkshopEntity.accepts(21,upgrade,base)
                && !WorkshopEntity.accepts(20,upgrade,item("tablet_case_2")),"Missing robot containers");
        bench.slots.setItem(10,base);
        bench.slots.setItem(11,item("screen_1"));
        bench.slots.setItem(12,item("keyboard"));
        bench.slots.setItem(0,item("cpu_3"));
        bench.slots.setItem(1,item("ram_4"));
        bench.slots.setItem(8,item("eeprom"));
        bench.slots.setItem(20,card);
        bench.slots.setItem(21,upgrade);
        test.assertTrue(bench.command(0,true),"Container assembly");
        var packed=bench.slots.removeItem(13,1);
        test.setBlock(POS,OCBlocks.ROBOT.get());
        var chassis=test.getBlockEntity(POS,RobotEntity.class);
        chassis.applyComponentsFromItemStack(packed);
        var pc=(RobotComputer)chassis.computer();
        var menu=pc.terminal.createMenu(1,player.getInventory(),player);
        var a=menu.getSlot(28);
        var b=menu.getSlot(29);
        test.assertTrue(a.mayPlace(item("data_card_3")) && !a.mayPlace(item("geolyzer"))
                && b.mayPlace(item("geolyzer")) && !b.mayPlace(item("tractor_beam_upgrade"))
                && !menu.getSlot(30).mayPlace(item("floppy_disk")),"Wrong robot sockets");
        a.set(item("data_card_3"));
        b.set(item("geolyzer"));
        firmware(pc,"assert(component.list('data')() and component.list('geolyzer')()) component.proxy(component.list('robot')()).setLightColor(987) while true do computer.pullSignal() end");
        pc.toggle();
        for (int n=0;n<50;n++) step(pc);
        test.assertTrue(pc.robot.lightColor()==987 && !b.mayPickup(player),"Removable components "+pc.error());
        pc=reloadRobot(test,pc);
        menu=pc.terminal.createMenu(2,player.getInventory(),player);
        test.assertTrue(menu.getSlot(28).getItem().is(item("data_card_3").getItem()) &&
                menu.getSlot(29).getItem().is(item("geolyzer").getItem()),"Lost inserted hardware");
        menu.getSlot(29).set(ItemStack.EMPTY);
        pc.cargo.setItem(27,new ItemStack(Items.DIAMOND_PICKAXE));
        menu.getSlot(29).set(item("inventory_upgrade"));
        test.assertTrue(pc.cargo.size()==43 && pc.cargo.getItem(43).is(Items.DIAMOND_PICKAXE),"Lost tool on resize");
        pc.cargo.setItem(40,new ItemStack(Items.DIAMOND));
        menu=pc.terminal.createMenu(3,player.getInventory(),player);
        test.assertTrue(!menu.getSlot(45).mayPickup(player),"Cannot shrink over cargo");
        test.succeed();
    }

    @GameTest
    public void swapFirmware(GameTestHelper test) throws Exception {
        var tablet=portable(test,"tablet_case_2","apu_2");
        programDevice(tablet,"return 123");
        var level=test.getLevel();
        var input=net.minecraft.world.item.crafting.CraftingInput.of(2,1,java.util.List.of(tablet,item("eeprom")));
        var recipe=level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,input,level);
        test.assertTrue(recipe.isPresent(),"Missing EEPROM swap");
        var updated=recipe.get().value().assemble(input);
        var old=WorkshopEntity.portableParts(tablet).get(8);
        test.assertTrue(!WorkshopEntity.portableParts(updated).get(8).has(DataComponents.CUSTOM_DATA)
                && recipe.get().value().getRemainingItems(input).stream().anyMatch(s->ItemStack.isSameItemSameComponents(s,old)),
                "Firmware not returned");
        var copy=net.minecraft.world.item.crafting.CraftingInput.of(2,1,java.util.List.of(old,item("eeprom")));
        var copies=level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,copy,level).orElseThrow().value().assemble(copy);
        var data=copies.get(DataComponents.CUSTOM_DATA).copyTag();
        test.assertTrue(copies.getCount()==2 && data.contains("oc_chip") && !data.contains("oc_id"),"EEPROM identity cloned");
        test.succeed();
    }

    @GameTest
    public void remainingItems(GameTestHelper test) {
        for(var name:"manual hover_boots debugger texture_picker mfu nanomachines present card_container_1 card_container_2 card_container_3 upgrade_container_1 upgrade_container_2 upgrade_container_3 oppm_disk network_disk plan9k_disk irc_disk openloader_disk builder_disk dig_disk maze_disk data_disk generator_disk".split(" "))
            test.assertTrue(!item(name).isEmpty(),"Missing "+name);
        test.succeed();
    }

    @GameTest
    public void remoteAdapter(GameTestHelper test) throws Exception {
        var adapter=(InterfaceEntity)machineBlock(test,POS,"adapter");
        var link=item("mfu");
        var player=near(test);
        player.setShiftKeyDown(true);
        player.setItemInHand(InteractionHand.MAIN_HAND,link);
        test.setBlock(POS.east(2),Blocks.BARREL);
        var pos=adapter.getBlockPos().east(2);
        var hit=new BlockHitResult(Vec3.atCenterOf(pos),Direction.WEST,pos,false);
        test.assertTrue(link.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit)).consumesAction()
                && InterfaceEntity.accepts(link),"MFU link failed");
        adapter.install(player,link);
        adapter.refresh();
        var probe=adapter.grid.network.addComputer(UUID.randomUUID(),(n,a)->true);
        probe.connect(adapter.port);
        var id=probe.components().entrySet().stream().filter(e->e.getValue().equals("barrel")).findFirst().orElseThrow().getKey();
        test.assertTrue(probe.invoke(id,"getInventorySize")[0].equals(27),"Wrong remote target");
        test.setBlock(POS.east(2),Blocks.AIR);
        adapter.refresh();
        test.assertTrue(!probe.components().containsKey(id),"Stale MFU driver");
        probe.remove();
        test.succeed();
    }

    @GameTest
    public void softwareDisks(GameTestHelper test) throws Exception {
        var drive=(DiskDriveEntity)machineBlock(test,POS,"disk_drive");
        var probe=drive.grid.network.addComputer(UUID.randomUUID(),(n,a)->true);
        probe.connect(drive.port);
        for (var name:"oppm network plan9k irc openloader builder dig maze data generator".split(" ")) {
            var disk=item(name+"_disk");
            test.assertTrue(DiskDriveEntity.accepts(disk),"Missing software disk "+name);
            drive.inventory().setItem(0,disk);
            var id=probe.components().entrySet().stream().filter(e->e.getValue().equals("filesystem")).findFirst().orElseThrow().getKey();
            test.assertTrue(probe.invoke(id,"getLabel")[0].equals(name) && (boolean)probe.invoke(id,"isReadOnly")[0]
                    && (name.equals("oppm") ? (boolean)probe.invoke(id,"exists","usr/bin/oppm.lua")[0] :
                    ((Number)probe.invoke(id,"spaceUsed")[0]).intValue()>0),"Invalid software disk "+name);
            drive.inventory().removeItem(0,1);
        }
        probe.remove();
        test.succeed();
    }

    @GameTest
    public void hoverBoots(GameTestHelper test) {
        var p=test.makeMockPlayer(GameType.SURVIVAL);

        var boots=item("hover_boots");
        test.assertTrue(boots.has(DataComponents.EQUIPPABLE),"Missing wearable boots");
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET,boots);
        p.setDeltaMovement(Vec3.ZERO);
        p.jumpFromGround();
        test.assertTrue(p.getDeltaMovement().y>.7 && boots.has(DataComponents.CUSTOM_DATA),"Missing charged jump");
        p.setShiftKeyDown(true);
        p.setDeltaMovement(Vec3.ZERO);
        p.jumpFromGround();
        test.assertTrue(p.getDeltaMovement().y<.6,"Crouching should disable boost");
        test.succeed();
    }

    @GameTest
    public void nanomachineRadio(GameTestHelper test) throws Exception {
        var level=test.getLevel();
        var p=test.makeMockServerPlayerInLevel();
        p.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        p.setPos(Vec3.atCenterOf(test.absolutePos(POS.east(2))));
        var stack=item("nanomachines");
        test.assertTrue(!stack.isEmpty(),"Missing nanomachines");
        p.setItemInHand(InteractionHand.MAIN_HAND,stack);
        stack.getItem().finishUsingItem(stack,level,p);
        test.assertTrue(stack.isEmpty(),"Did not consume nanomachines");
        var pc=place(test,POS,"computer_case_3");
        equip(menu(pc,near(test)));
        pc.parts.setItem(4,item("wireless_network_card_2"));
        firmware(pc,"""
                local m=component.proxy(component.list("modem")())
                m.open(104)
                m.broadcast(1,"nanomachines","setResponsePort",104)
                repeat
                  local event,_,_,port,_,tag,cmd,value=computer.pullSignal()
                  if event=="modem_message" and tag=="nanomachines" and port==104 and cmd=="port" and value==104 then
                    component.proxy(component.list("eeprom")()).setLabel("radio ok")
                  end
                until false
                """);
        pc.toggle();
        test.runAfterDelay(17,()->{
            pc.awaitExecution();
            test.assertTrue(pc.prepareChip() && pc.parts.getItem(8).get(DataComponents.CUSTOM_DATA).copyTag().getByteArray("oc_chip")
                    .map(bytes->new String(bytes,java.nio.charset.StandardCharsets.ISO_8859_1).contains("radio ok")).orElse(false),"No nano response "+pc.error());
            pc.toggle();
            test.succeed();
        });
    }

    @GameTest
    public void mediaRecipes(GameTestHelper test) {
        var level=test.getLevel();
        java.util.function.BiFunction<ItemStack,ItemStack,ItemStack> craft=(a,b)->{
            var in=net.minecraft.world.item.crafting.CraftingInput.of(2,1,java.util.List.of(a,b));
            return level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,in,level)
                    .map(r->r.value().assemble(in)).orElse(ItemStack.EMPTY);
        };
        var disk=item("floppy_disk");
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,disk,t->t.putString("oc_id","original"));
        var dyed=craft.apply(disk,new ItemStack(BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_dye"))));
        test.assertTrue(!dyed.isEmpty() && dyed.get(DataComponents.CUSTOM_DATA).equals(disk.get(DataComponents.CUSTOM_DATA))
                && !dyed.get(DataComponents.ITEM_MODEL).equals(disk.get(DataComponents.ITEM_MODEL)),"Floppy dye failed");
        test.assertTrue(ItemStack.isSameItemSameComponents(craft.apply(dyed,ItemStack.EMPTY),item("floppy_disk")),"Format retained state");
        var linked=craft.apply(item("linked_card"),item("linked_card"));
        test.assertTrue(linked.getCount()==2 && !li.cil.oc.world.item.HardwareItem.channel(linked).equals(new UUID(0,0)),"Pairing failed");
        var print=craft.apply(PrintModel.sample(),new ItemStack(Items.GLOWSTONE));
        test.assertTrue(!print.isEmpty() && PrintModel.load(print.get(DataComponents.CUSTOM_DATA).copyTag()).light==4,"Glowstone failed");
        test.assertTrue(craft.apply(item("openos_disk"),ItemStack.EMPTY).is(item("oppm_disk").getItem()),"Disk cycle");
        test.succeed();
    }

    @GameTest
    public void inspectTools(GameTestHelper test) throws Exception {
        var target=machineBlock(test,POS,"adapter");
        var player=near(test);
        var pos=target.getBlockPos();
        var hit=new BlockHitResult(Vec3.atCenterOf(pos),Direction.NORTH,pos,false);
        for (var name:java.util.List.of("debugger","texture_picker")) {
            var tool=item(name);
            player.setItemInHand(InteractionHand.MAIN_HAND,tool);
            test.assertTrue(tool.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit)).consumesAction(),"Inactive "+name);
        }
        var gift=item("present");
        player.setItemInHand(InteractionHand.MAIN_HAND,gift);
        gift.getItem().use(player.level(),player,InteractionHand.MAIN_HAND);
        test.assertTrue(DiskDriveEntity.accepts(player.getMainHandItem()),"Missing gift");
        test.succeed();
    }

    @GameTest
    public void dungeonDisks(GameTestHelper test) {
        var level=test.getLevel();
        var table=level.getServer().reloadableRegistries().getLootTable(net.minecraft.world.level.storage.loot.BuiltInLootTables.SIMPLE_DUNGEON);
        var params=new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN,Vec3.ZERO)
                .create(net.minecraft.world.level.storage.loot.parameters.LootContextParamSets.CHEST);
        for (int n=1;n<=128;n++) for (var stack:table.getRandomItems(params,n)) {
            if (DiskDriveEntity.accepts(stack)) {
                test.assertTrue(!stack.is(item("openos_disk").getItem()),"Wrong dungeon disk");
                test.succeed();
                return;
            }
        }
        test.fail("No dungeon software");
    }

    @GameTest
    public void beaconPrint(GameTestHelper test) throws Exception {
        var level=test.getLevel();
        var input=net.minecraft.world.item.crafting.CraftingInput.of(2,1,java.util.List.of(PrintModel.sample(),new ItemStack(Items.IRON_BLOCK)));
        var recipe=level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,input,level);
        test.assertTrue(recipe.isPresent(),"Missing beacon print recipe");
        var stack=recipe.orElseThrow().value().assemble(input);
        var pos=test.absolutePos(POS);
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) level.setBlockAndUpdate(pos.offset(x,0,z),Blocks.IRON_BLOCK.defaultBlockState());
        test.setBlock(POS,OCBlocks.PRINT.get());
        var print=test.getBlockEntity(POS,PrintEntity.class);
        var method=net.minecraft.world.level.block.entity.BeaconBlockEntity.class.getDeclaredMethod("updateBase",net.minecraft.world.level.Level.class,int.class,int.class,int.class);
        method.setAccessible(true);
        test.assertTrue((int)method.invoke(null,level,pos.getX(),pos.getY()+1,pos.getZ())==0,"Plain print powers beacon");
        print.applyComponentsFromItemStack(stack);
        test.assertTrue((int)method.invoke(null,level,pos.getX(),pos.getY()+1,pos.getZ())==1,"Upgraded print ignored");
        test.succeed();
    }

    @GameTest
    public void nanoLimits(GameTestHelper test) {
        var p=test.makeMockServerPlayerInLevel();
        p.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        p.getAbilities().instabuild=false;
        var level=test.getLevel();
        var stack=item("nanomachines");
        stack.getItem().finishUsingItem(stack,level,p);
        var grid=LevelComputers.grid(level);
        var nano=grid.nanos.get(p);
        test.assertTrue(nano!=null && nano.range()==2,"Nano range");
        for (int n=1;n<=5;n++) {
            int index=n;
            test.runAfterDelay(n*2,()->nano.receive(li.cil.oc.core.device.Packet.create(UUID.randomUUID(),null,1,
                    new li.cil.oc.core.component.Arguments("nanomachines","setInput",index,true),0),1));
        }
        test.runAfterDelay(13,()->{
            var state=Nanomachines.STATE.get((dev.architectury.extensions.injected.InjectedAttachmentHolderExtension)p);
            test.assertTrue(state.getIntOr("inputs",0)==15 && state.getDoubleOr("power",100000)<100000,"Bad input limit or drain");
            test.succeed();
        });
    }

    @GameTest
    public void recolorHardware(GameTestHelper test) {
        var level=test.getLevel();
        var red=BuiltInRegistries.ITEM.getValue(Identifier.parse("minecraft:red_dye")).getDefaultInstance();
        java.util.function.BiFunction<ItemStack,ItemStack,ItemStack> craft=(a,b)->{
            var in=net.minecraft.world.item.crafting.CraftingInput.of(2,1,java.util.List.of(a,b));
            return level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,in,level)
                    .map(r->r.value().assemble(in)).orElse(ItemStack.EMPTY);
        };
        test.assertTrue(craft.apply(item("cable"),red).is(item("red_cable").getItem()),"Dye a cable");
        var boots=craft.apply(item("hover_boots"),red);
        test.assertTrue(boots.has(DataComponents.DYED_COLOR) && boots.get(DataComponents.EQUIPPABLE).assetId().isPresent(),"Boot tint invisible");
        var washed=craft.apply(boots,new ItemStack(Items.WATER_BUCKET));
        test.assertTrue(!washed.isEmpty() && !washed.has(DataComponents.DYED_COLOR),"Wash boots");
        test.succeed();
    }

    @GameTest
    public void robotSocketStandby(GameTestHelper test) {
        var robot=upgraded(test,"inventory_upgrade");
        var parts=new java.util.ArrayList<>(WorkshopEntity.deviceParts(robot.packed()));
        while (parts.size()<19) parts.add(ItemStack.EMPTY);
        parts.add(item("card_container_3"));
        parts.add(item("disk_drive"));
        test.assertTrue(WorkshopEntity.accepts(21,item("disk_drive"),parts.get(10)),"Missing floppy container");
        robot.install(parts,15000);
        var player=near(test);
        var menu=robot.terminal.createMenu(8,player.getInventory(),player);
        var card=item("wireless_network_card_2");
        var id=UUID.randomUUID();
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,card,tag->{
            tag.putString("oc_id",id.toString());
            tag.putString("oc_wake","ping");
        });
        menu.getSlot(44).set(card);
        test.assertTrue(robot.grid.network.contains(id),"Expansion card standby");
        menu.getSlot(44).set(ItemStack.EMPTY);
        test.assertTrue(!robot.grid.network.contains(id),"Orphan standby");
        test.assertTrue(menu.getSlot(45).mayPlace(item("openos_disk")),"No disk drive");
        test.succeed();
    }

    @GameTest
    public void placeRecoveredDrive(GameTestHelper test) {
        var disk=item("network_disk");
        var drive=item("disk_drive");
        drive.set(DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(java.util.List.of(disk)));
        var placed=(DiskDriveEntity)machineBlock(test,POS,"disk_drive");
        placed.applyComponentsFromItemStack(drive);
        test.assertTrue(placed.inventory().getItem(0).is(disk.getItem()),"Lost media placing recovered container");
        test.succeed();
    }

    @GameTest
    public void hoverPower(GameTestHelper test) {
        for (var mode:java.util.List.of(GameType.SURVIVAL,GameType.CREATIVE)) {
            var p=test.makeMockPlayer(mode);
            var boots=item("hover_boots");
            net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,boots,t->t.putDouble("oc_energy",0));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET,boots);
            p.setDeltaMovement(Vec3.ZERO);
            p.jumpFromGround();
            test.assertTrue((p.getDeltaMovement().y>.7)==(mode==GameType.CREATIVE),"Power boundary");
            var source=new li.cil.oc.core.runtime.EnergyBuffer();
            source.configure(100,100,false);
            test.assertTrue(li.cil.oc.world.item.HoverBoots.charge(p,20,source)==20 && source.stored()==80,"Charger transfer");
            p.setDeltaMovement(Vec3.ZERO);
            p.jumpFromGround();
            test.assertTrue(p.getDeltaMovement().y>.7 && boots.get(DataComponents.CUSTOM_DATA).copyTag().getDoubleOr("oc_energy",-1)
                    ==(mode==GameType.CREATIVE ? 20 : 10),"Jump consumption");
        }
        test.succeed();
    }

    @GameTest
    public void replaceRemoteInventory(GameTestHelper test) throws Exception {
        var adapter=(InterfaceEntity)machineBlock(test,POS,"adapter");
        var target=adapter.getBlockPos().east(2);
        var link=item("mfu");
        var player=near(test);
        player.setShiftKeyDown(true);
        player.setItemInHand(InteractionHand.MAIN_HAND,link);
        var hit=new BlockHitResult(Vec3.atCenterOf(target),Direction.WEST,target,false);
        test.setBlock(POS.east(2),Blocks.BARREL);
        link.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
        adapter.install(player,link);
        var probe=adapter.grid.network.addComputer(UUID.randomUUID(),(n,a)->true);
        probe.connect(adapter.port);
        var id=probe.components().entrySet().stream().filter(e->e.getValue().equals("barrel")).findFirst().orElseThrow().getKey();
        test.setBlock(POS.east(2),Blocks.AIR);
        test.setBlock(POS.east(2),Blocks.BARREL);
        adapter.refresh();
        test.assertTrue(Integer.valueOf(27).equals(probe.invoke(id,"getInventorySize")[0]),"Stale barrel identity");
        adapter.eject();
        test.assertTrue(!probe.components().containsKey(id),"Remote driver survived ejection");
        probe.remove();
        test.succeed();
    }
}
