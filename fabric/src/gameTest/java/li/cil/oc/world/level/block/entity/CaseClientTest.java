package li.cil.oc.world.level.block.entity;

import com.mojang.blaze3d.platform.InputConstants;
import li.cil.oc.client.gui.screens.inventory.CaseScreen;
import li.cil.oc.client.gui.screens.inventory.DiskDriveScreen;
import li.cil.oc.client.gui.screens.inventory.RelayScreen;
import li.cil.oc.client.gui.screens.inventory.TerminalScreen;
import li.cil.oc.client.renderer.blockentity.ScreenRenderer;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.world.inventory.CaseMenu;
import li.cil.oc.world.inventory.RelayMenu;
import li.cil.oc.world.inventory.TerminalMenu;
import li.cil.oc.world.level.block.ComputerCaseBlock;
import li.cil.oc.world.level.block.KeyboardBlock;
import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.world.level.block.ScreenBlock;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.sdl.SDLKeyboard;

import java.awt.image.BufferedImage;
import java.io.IOException;
import javax.imageio.ImageIO;

public class CaseClientTest implements FabricClientGameTest {
    private static void checkTierTint(Minecraft mc, BlockState state, int expected) {
        var tint = mc.getBlockColors().getTintSource(state, 0);
        if (tint == null || tint.color(state) != expected) throw new AssertionError("Wrong tier tint " + state);
        var parts = new java.util.ArrayList<BlockStateModelPart>();
        mc.getModelManager().getBlockStateModelSet().get(state).collectParts(mc.level.getRandom(), parts);
        for (var side : Direction.values()) {
            if (parts.stream().noneMatch(part -> part.getQuads(side).stream().anyMatch(q -> q.materialInfo().isTinted())))
                throw new AssertionError("Missing tint on " + side + " of " + state);
        }
    }

    private static void checkCableEnds(Minecraft mc, BlockState state, int expected) {
        var parts = new java.util.ArrayList<BlockStateModelPart>();
        mc.getModelManager().getBlockStateModelSet().get(state).collectParts(mc.level.getRandom(), parts);
        int caps = 0;
        for (var part : parts) for (var face : part.getQuads(null)) {
            var material = face.materialInfo();
            if (material.sprite().contents().name().equals(Identifier.parse("opencomputers:block/cablecap"))) {
                if (material.isTinted()) throw new AssertionError("Dyed cable connector");
                caps++;
            }
        }
        if (caps != expected * 6) throw new AssertionError("Expected " + expected + " cable ends on " + state + ", got " + caps + " cap faces");
    }

    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var connection = world.getConnection();
            connection.waitForChunksDownload();
            context.runOnClient(mc -> {
                int[] palette = {0xffababab, 0xffffff66, 0xff66ffff, 0xffc354cd};
                for (var block : OCBlocks.CASES) {
                    var state = block.get().defaultBlockState();
                    checkTierTint(mc, state, palette[block.get().tier - 1]);
                    checkTierTint(mc, state.setValue(BlockStateProperties.LIT, true), palette[block.get().tier - 1]);
                }
                for (var block : OCBlocks.SCREENS)
                    checkTierTint(mc, block.get().defaultBlockState(), palette[block.get().tier.ordinal()]);
                var colors = new java.util.HashSet<Integer>();
                OCBlocks.CABLES.forEach(cable -> {
                    var state = cable.get().defaultBlockState();
                    checkCableEnds(mc, state, 6);
                    var drive = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:disk_drive")).defaultBlockState();
                    for (var side : Direction.values()) {
                        var wire = state.updateShape(mc.level, mc.level, BlockPos.ZERO, side, BlockPos.ZERO.relative(side), state, mc.level.getRandom());
                        checkCableEnds(mc, wire, 1);
                        var plug = state.updateShape(mc.level, mc.level, BlockPos.ZERO, side, BlockPos.ZERO.relative(side), drive, mc.level.getRandom());
                        checkCableEnds(mc, plug, 2);
                        var opposite = side.getOpposite();
                        checkCableEnds(mc, wire.updateShape(mc.level, mc.level, BlockPos.ZERO, opposite,
                                BlockPos.ZERO.relative(opposite), state, mc.level.getRandom()), 0);
                    }
                    var tint = mc.getBlockColors().getTintSource(state, 0);
                    if (tint == null || !colors.add(tint.color(state)) || state.hasBlockEntity())
                        throw new AssertionError("Bad cable tint or entity " + state);
                });
                if (colors.size() != 16) throw new AssertionError("Missing cable colors");
            });
            checkRack(context, world);
            var sounds = new java.util.concurrent.ConcurrentHashMap<String, net.minecraft.client.resources.sounds.SoundInstance>();
            net.minecraft.client.sounds.SoundEventListener listener = (sound, event, range, relative) -> {
                if (sound.getIdentifier().getNamespace().equals("opencomputers"))
                    sounds.put(sound.getIdentifier().getPath(), sound);
            };
            context.runOnClient(mc -> mc.getSoundManager().addListener(listener));
            checkRobot(context, world);
            if (!sounds.containsKey("tone_640")) throw new AssertionError("Missing robot beep");
            sounds.clear();
            var external = context.computeOnClient(mc -> mc.player.blockPosition().west(2));
            world.getServer().runOnServer(server -> {
                var level = connection.getServerLevel();
                var player = connection.getServerPlayer();
                var state = OCBlocks.RACK.get().defaultBlockState();
                level.setBlockAndUpdate(external, state);
                state.useWithoutItem(level, player, new BlockHitResult(player.position(), Direction.UP, external, false));
                player.containerMenu.getSlot(0).set(BuiltInRegistries.ITEM.getValue(
                        Identifier.parse("opencomputers:server_3")).getDefaultInstance());
            });
            context.waitFor(mc -> mc.player.containerMenu instanceof li.cil.oc.world.inventory.RackMenu r
                    && r.getSlot(0).hasItem() && mc.gui.screen() != null);
            context.waitTicks(3);
            world.getServer().runOnServer(server -> {
                var menu = connection.getServerPlayer().containerMenu;
                menu.getSlot(1).set(part("terminal_server"));
                menu.getSlot(2).set(part("rack_disk_drive"));
            });
            context.waitFor(mc -> mc.player.containerMenu.getSlot(2).hasItem());
            context.waitTicks(3);
            context.takeScreenshot("rack");
            context.runOnClient(mc -> {
                var gui = mc.gui.screen();
                double x = (gui.width - 176) / 2 + 46, y = (gui.height - 186) / 2 + 89;
                if (!(gui.getChildAt(x,y).orElseThrow() instanceof Button button) || !button.active)
                    throw new AssertionError("No relay toggle");
                button.onPress(null);
            });
            context.waitFor(mc -> mc.player.containerMenu instanceof li.cil.oc.world.inventory.RackMenu r && r.relaying());
            var edit = context.computeOnClient(mc -> {
                var gui = mc.gui.screen();
                var window = mc.getWindow();
                double x = (gui.width - 176) / 2 + 150, y = (gui.height - 186) / 2 + 14;
                if (!(gui.getChildAt(x,y).orElseThrow() instanceof Button button) || !button.active)
                    throw new AssertionError("Cannot click Edit on occupied bay");
                return new double[]{x * window.getScreenWidth() / gui.width, y * window.getScreenHeight() / gui.height};
            });
            context.getInput().setCursorPos(edit[0],edit[1]);
            context.waitTicks(2);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.waitFor(mc -> mc.gui.screen() instanceof CaseScreen && mc.player.containerMenu instanceof CaseMenu board
                    && board.blade && board.tier == 3 && board.getSlot(17).isActive());
            context.waitFor(mc -> mc.level.getBlockEntity(external) instanceof RackEntity rack
                    && rack.openness(0,1) == 1 && rack.openness(1,1) == 0);
            context.takeScreenshot("server");
            clickPower(context, "gui.opencomputers.start");
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu board && !board.error().isEmpty());
            context.waitTicks(5);
            if (!sounds.containsKey("tone_640")) throw new AssertionError("Missing server failure sound");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitFor(mc -> mc.gui.screen() == null);
            context.waitFor(mc -> mc.level.getBlockEntity(external) instanceof RackEntity rack
                    && rack.openness(0,1) == 0);
            world.getServer().runOnServer(server -> {
                var level = connection.getServerLevel();
                var player = connection.getServerPlayer();
                var rack = (RackEntity)level.getBlockEntity(external);
                var board = rack.blade(0).inventory();
                board.setItem(0,part("cpu_3"));
                board.setItem(1,part("ram_6"));
                board.setItem(3,part("graphics_card_3"));
                board.setItem(8,part("eeprom"));
                rack.drive(2).inventory().setItem(0,part("openos_disk"));
                var remote = part("remote_terminal");
                player.setItemInHand(InteractionHand.MAIN_HAND,remote);
                rack.getBlockState().useWithoutItem(level, player, new BlockHitResult(
                        Vec3.atCenterOf(external).add(0,0.1,-0.5),Direction.NORTH,external,false));
                remote.use(level,player,InteractionHand.MAIN_HAND);
                rack.blade(0).toggle();
            });
            context.waitFor(mc -> mc.gui.screen() instanceof TerminalScreen
                    && mc.player.containerMenu instanceof TerminalMenu menu && menu.remote);
            awaitText(context, "/home #");
            context.getInput().typeChars("echo remote");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitText(context, "remote\n/home #");
            context.runOnClient(mc -> {
                var rack = (RackEntity) mc.level.getBlockEntity(external);
                if ((rack.lights() >> 22 & 7) != 2 || (rack.lights() >> 19 & 7) != 1)
                    throw new AssertionError("Missing installer or pairing indicator");
            });
            world.getServer().runOnServer(server -> connection.getServerPlayer()
                    .setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY));
            context.waitFor(mc -> mc.gui.screen() == null);
            world.getServer().runOnServer(server -> connection.getServerLevel().removeBlock(external, false));
            sounds.clear();
            world.getServer().runOnServer(server -> {
                var level = connection.getServerLevel();
                var player = connection.getServerPlayer();
                var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:relay"));
                level.setBlockAndUpdate(external,block.defaultBlockState());
                block.defaultBlockState().useWithoutItem(level,player,
                        new BlockHitResult(player.position(),Direction.NORTH,external,false));
                int slot = 0;
                for (var name : java.util.List.of("cpu_2","ram_4","hard_drive_3","linked_card"))
                    player.containerMenu.getSlot(slot++).set(BuiltInRegistries.ITEM.getValue(
                            Identifier.parse("opencomputers:"+name)).getDefaultInstance());
            });
            context.waitFor(mc -> mc.gui.screen() instanceof RelayScreen && mc.player.containerMenu instanceof RelayMenu r
                    && r.getSlot(3).hasItem() && r.stat(0)==2 && r.stat(1)==5 && r.stat(3)==50);
            context.takeScreenshot("relay");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitFor(mc -> mc.gui.screen() == null);
            context.waitTicks(2);
            world.getServer().runOnServer(server -> connection.getServerLevel().removeBlock(external, false));
            world.getServer().runOnServer(server -> {
                var level = connection.getServerLevel();
                var player = connection.getServerPlayer();
                var block = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:disk_drive"));
                level.setBlockAndUpdate(external, block.defaultBlockState());
                block.defaultBlockState().useWithoutItem(level, player,
                        new BlockHitResult(player.position(), Direction.NORTH, external, false));
                player.containerMenu.getSlot(0).set(BuiltInRegistries.ITEM.getValue(
                        Identifier.parse("opencomputers:openos_disk")).getDefaultInstance());
            });
            context.waitFor(mc -> mc.gui.screen() instanceof DiskDriveScreen && mc.player.containerMenu.getSlot(0).hasItem());
            context.takeScreenshot("disk-drive");
            context.waitTicks(5);
            context.runOnClient(mc -> {
                var drive = (DiskDriveEntity) mc.level.getBlockEntity(external);
                if (drive.slot.isEmpty() || !sounds.containsKey("floppy_insert"))
                    throw new AssertionError("External floppy " + drive.slot.getItem(0) + " sounds " + sounds.keySet());
            });
            world.getServer().runOnServer(server -> {
                var drive = (DiskDriveEntity) connection.getServerLevel().getBlockEntity(external);
                var pc = drive.grid.network.addComputer(java.util.UUID.randomUUID(), (name, values) -> true);
                try {
                    pc.connect(drive.port);
                    var disk = java.util.UUID.fromString((String) pc.invoke(drive.port.address(), "media")[0]);
                    var handle = pc.invoke(disk, "open", "init.lua")[0];
                    pc.invoke(disk, "read", handle, 4);
                } catch (Exception e) { throw new AssertionError(e); }
                finally { pc.remove(); }
            });
            context.waitFor(mc -> sounds.containsKey("floppy_access"));
            world.getServer().runOnServer(server -> connection.getServerPlayer().containerMenu.getSlot(0).remove(1));
            context.waitFor(mc -> sounds.containsKey("floppy_eject")
                    && ((DiskDriveEntity) mc.level.getBlockEntity(external)).slot.isEmpty());
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            world.getServer().runOnServer(server -> connection.getServerLevel().removeBlock(external, false));
            sounds.clear();
            world.getServer().runOnServer(server -> {
                var player = connection.getServerPlayer();
                var level = connection.getServerLevel();
                var pos = player.blockPosition().east(2);
                var state = BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:computer_case_3"))
                        .defaultBlockState().setValue(ComputerCaseBlock.FACING, Direction.WEST);
                level.setBlockAndUpdate(pos, state);
                level.setBlockAndUpdate(pos.above(), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:screen_2"))
                        .defaultBlockState().setValue(ScreenBlock.FACING, Direction.WEST));
                level.setBlockAndUpdate(pos.above(2), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                        .defaultBlockState().setValue(KeyboardBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
            });
            context.waitFor(mc -> mc.player.getMainHandItem().is(Items.STONE)
                    && mc.level.getBlockEntity(mc.player.blockPosition().east(2)) instanceof ComputerCaseEntity);
            context.runOnClient(mc -> {
                var pos = mc.player.blockPosition().east(2);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(-0.5, 0, 0), Direction.WEST, pos, false);
                var before = mc.level.getBlockState(pos.west());
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                if (mc.level.getBlockState(pos.west()) != before) throw new AssertionError("Client predicted placement");
            });
            context.waitFor(mc -> mc.gui.screen() instanceof CaseScreen);
            world.getServer().runOnServer(server -> connection.getServerPlayer().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY));
            checkInventory(context, world);
            world.getServer().runOnServer(server -> {
                var menu = connection.getServerPlayer().containerMenu;
                menu.getSlot(10).remove(1);
                ComputerCaseGameTest.equip(menu);
            });
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && menu.getSlot(9).hasItem());
            context.runOnClient(mc -> {
                var cpu = mc.player.containerMenu.getSlot(0).getItem();
                var lines = cpu.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(mc.level), mc.player,
                        net.minecraft.world.item.TooltipFlag.NORMAL);
                if (lines.stream().noneMatch(line -> line.getString().equals("Architecture: Lua 5.3")))
                    throw new AssertionError("CPU architecture missing from client tooltip");
            });
            context.takeScreenshot("case");
            clickPower(context, "gui.opencomputers.start");
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && menu.powered());
            context.waitTicks(3);
            context.runOnClient(mc -> {
                if (mc.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(Button::isVisible).count() != 1) throw new AssertionError("Temporary terminal button remains");
            });
            context.takeScreenshot("running-case");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            use(context, world, 1);
            awaitText(context, "/home #");
            if (!sounds.keySet().containsAll(java.util.List.of("floppy_insert", "computer_running", "floppy_access")))
                throw new AssertionError("Missing case sounds during boot: " + sounds.keySet());
            checkTextInput(context, true);
            context.runOnClient(mc -> mc.keyboardHandler.textInput(mc.getWindow().handle(), "echo 1235"));
            context.getInput().pressKey(InputConstants.KEY_LEFT);
            context.getInput().typeChar('4');
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitText(context, "12345\n/home #");
            context.takeScreenshot("terminal");
            context.getInput().typeChars("lua");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitText(context, "lua>");
            context.getInput().holdKey(InputConstants.KEY_LCONTROL);
            context.getInput().pressKey(InputConstants.KEY_D);
            context.getInput().releaseKey(InputConstants.KEY_LCONTROL);
            awaitPrompt(context, "/home #");
            context.getInput().typeChars("lua");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitPrompt(context, "lua>");
            context.getInput().typeChars("computer.beep(880,1)");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitFor(mc -> sounds.containsKey("tone_640"));
            if (sounds.get("tone_640").getPitch() != 880f / 640)
                throw new AssertionError("Incorrect computer.beep pitch");
            awaitPrompt(context, "lua>");
            context.getInput().typeChars("clear");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitFor(mc -> mc.player.containerMenu instanceof TerminalMenu menu
                    && menu.screen.currentDisplay().line(1).strip().equals("lua>"));
            context.getInput().typeChars("exit()");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitPrompt(context, "/home #");
            context.getInput().typeChars("lua");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            awaitPrompt(context, "lua>");
            context.getInput().typeChars("local g=component.gpu; g.setBackground(0x00ff00); g.fill(1,15,80,5,' ')");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitFor(mc -> mc.player.containerMenu instanceof TerminalMenu menu && menu.screen.currentDisplay() != null
                    && menu.screen.currentDisplay().cell(40, 16).background() != 0);
            sounds.remove("hdd_access");
            context.getInput().typeChars("for i=1,20 do component.drive.readSector(1); os.sleep(0.1) end");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitFor(mc -> sounds.containsKey("hdd_access"));
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitFor(mc -> mc.gui.screen() == null);
            checkTextInput(context, false);
            context.getInput().lookAt(context.computeOnClient(mc -> mc.player.blockPosition().east(2)));
            context.waitTicks(3);
            var face = screenshot(context, "case-lights");
            int lamps = 0;
            for (int y = 0; y < face.getHeight(); y++) {
                int strips = 0;
                boolean lit = false;
                for (int x = face.getWidth() / 4; x < 3 * face.getWidth() / 4; x++) {
                    int rgb = face.getRGB(x, y);
                    boolean green = Math.abs((rgb >> 16 & 255) - 51) < 10 && Math.abs((rgb >> 8 & 255) - 204) < 10
                            && Math.abs((rgb & 255) - 51) < 10;
                    if (green && !lit) strips++;
                    lit = green;
                }
                if (strips == 2) lamps++;
            }
            if (lamps < 3) throw new AssertionError("Missing full-bright power and disk lights");
            context.getInput().lookAt(context.computeOnClient(mc -> mc.player.blockPosition().east(2).above()));
            context.waitTicks(5);
            var single = screenshot(context, "world-display");
            checkDisplay(single);
            var origin = context.computeOnClient(mc -> mc.player.blockPosition().east(2).above());
            var neighbor = origin.south();
            world.getServer().runOnServer(server -> {
                var level = connection.getServerLevel();
                level.setBlockAndUpdate(neighbor, level.getBlockState(origin));
            });
            context.waitTicks(10);
            // The vanilla outline on the targeted block crosses the image.
            context.getInput().pressKey(InputConstants.KEY_F1);
            context.waitTicks(3);
            var wall = screenshot(context, "joined-display");
            context.runOnClient(mc -> {
                var renderer = new ScreenRenderer();
                var state = renderer.createRenderState();
                var screen = (ScreenEntity) mc.level.getBlockEntity(origin);
                var center = net.minecraft.world.phys.Vec3.atCenterOf(origin);
                renderer.extractRenderState(screen, state, 0, center.relative(Direction.WEST, 22), null);
                if (state.display != null) throw new AssertionError("Rendering distant text");
                renderer.extractRenderState(screen, state, 0, center.relative(Direction.EAST, 2), null);
                if (state.display != null) throw new AssertionError("Rendering behind the wall");
            });
            context.getInput().pressKey(InputConstants.KEY_F1);
            if (greenRun(wall) < greenRun(single) * 1.45)
                throw new AssertionError("GPU fill did not cross the panel seam");
            int edge = wall.getRGB(wall.getWidth() / 2, wall.getHeight() * 29 / 100);
            if ((edge >> 16 & 255) < 5 || (edge >> 8 & 255) < 5)
                throw new AssertionError("Unlit bezel " + Integer.toHexString(edge));
            world.getServer().runOnServer(server -> ScreenBlock.open(connection.getServerLevel(), neighbor,
                    connection.getServerPlayer()));
            context.waitFor(mc -> mc.gui.screen() instanceof TerminalScreen);
            context.waitTicks(3);
            var joined = screenshot(context, "joined-terminal");
            if (greenRun(joined) < joined.getWidth() / 4)
                throw new AssertionError("Opening the second panel lost the origin frame");
            awaitPrompt(context, "lua>");
            context.getInput().typeChars("wallkey");
            awaitText(context, "wallkey");
            for (int i = 0; i < 7; i++) context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
            awaitPrompt(context, "lua>");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitFor(mc -> mc.gui.screen() == null);
            world.getServer().runOnServer(server -> connection.getServerLevel().removeBlock(neighbor, false));
            context.waitTicks(5);
            if (Math.abs(greenRun(screenshot(context, "split-display")) - greenRun(single)) > 4)
                throw new AssertionError("Removing a panel left an oversized frame");
            checkFlatDisplay(context, world, Direction.UP, Direction.SOUTH);
            checkFlatDisplay(context, world, Direction.DOWN, Direction.EAST);
            use(context, world, 2);
            context.waitFor(mc -> mc.gui.screen() instanceof TerminalScreen);
            checkTextInput(context, true);
            awaitPrompt(context, "lua>");
            context.getInput().typeChars("component.screen.turnOff()");
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitFor(mc -> mc.player.containerMenu instanceof TerminalMenu menu && menu.screen.currentDisplay() == null);
            var image = screenshot(context, "blank-screen");
            if ((image.getRGB(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff) != 0)
                throw new AssertionError("Switching off the monitor must leave a black screen");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            use(context, world, 0);
            context.waitFor(mc -> mc.gui.screen() instanceof CaseScreen && mc.player.containerMenu instanceof CaseMenu menu
                    && menu.powered());
            context.waitTicks(2);
            clickPower(context, "gui.opencomputers.stop");
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && !menu.powered());
            context.waitFor(mc -> !mc.getSoundManager().isActive(sounds.get("computer_running")));
            world.getServer().runOnServer(server -> {
                var menu = connection.getServerPlayer().containerMenu;
                menu.getSlot(0).remove(1);
                menu.getSlot(9).remove(1);
            });
            context.waitFor(mc -> sounds.containsKey("floppy_eject"));
            sounds.remove("tone_640");
            context.clickScreenButton("gui.opencomputers.start");
            context.waitFor(mc -> sounds.containsKey("tone_640") && mc.level.getBlockEntity(mc.player.blockPosition().east(2))
                    instanceof ComputerCaseEntity computer && computer.hasFault() && !computer.powered());
            if (sounds.get("tone_640").getPitch() != 1000f / 640) throw new AssertionError("Missing boot fault tone");
            context.runOnClient(mc -> mc.getSoundManager().removeListener(listener));
            world.getServer().runOnServer(server -> {
                var menu = connection.getServerPlayer().containerMenu;
                ComputerCaseGameTest.equip(menu);
            });
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && !menu.powered()
                    && menu.getSlot(0).hasItem() && menu.getSlot(9).hasItem());
            context.waitTicks(2);
            clickPower(context, "gui.opencomputers.start");
            context.waitFor(mc -> mc.player.containerMenu instanceof CaseMenu menu && menu.powered());
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            use(context, world, 1);
            awaitText(context, "/home #");
            world.getServer().runOnServer(server -> {
                var player = connection.getServerPlayer();
                var computer = (ComputerCaseEntity) connection.getServerLevel().getBlockEntity(player.blockPosition().east(2));
                computer.parts.removeItem(1, 1);
                computer.parts.removeItem(2, 1);
            });
            awaitText(context, "Unrecoverable Error");
            awaitText(context, "No RAM is installed in the computer.");
            context.waitFor(mc -> mc.player.containerMenu instanceof TerminalMenu menu &&
                    menu.screen.currentDisplay().cell(1, 1).background() == 0x0000ff);
            context.takeScreenshot("ram-removed");
            checkPartialWall(context, world);
        }
    }

    private static void checkPartialWall(ClientGameTestContext context, TestSingleplayerContext world) {
        var connection = world.getConnection();
        var left = context.computeOnClient(mc -> {
            var p = mc.player.blockPosition();
            return new net.minecraft.core.BlockPos((p.getX() & ~15) + 31, p.getY() + 5, p.getZ());
        });
        var right = left.east();
        world.getServer().runOnServer(server -> {
            var level = connection.getServerLevel();
            var source = (ScreenEntity) level.getBlockEntity(connection.getServerPlayer().blockPosition().east(2).above());
            var state = source.getBlockState().setValue(ScreenBlock.FACING, Direction.SOUTH);
            level.setBlockAndUpdate(left, state);
            level.setBlockAndUpdate(right, state);
            level.setBlockAndUpdate(left.above(), BuiltInRegistries.BLOCK.getValue(Identifier.parse("opencomputers:keyboard"))
                    .defaultBlockState().setValue(KeyboardBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
            var origin = (ScreenEntity) level.getBlockEntity(left);
            origin.display = CaseFrame.decode(CaseFrame.snapshot(source.display));
            origin.sync();
        });
        context.waitFor(mc -> mc.level.getBlockEntity(right) instanceof ScreenEntity panel
                && panel.currentDisplay() != null && panel.hasKeyboard() && !panel.rendersDisplay()
                && mc.level.getBlockEntity(left) instanceof ScreenEntity origin && origin.rendersDisplay());
        var chunk = net.minecraft.world.level.ChunkPos.containing(left);
        context.runOnClient(mc -> mc.getConnection().handleForgetLevelChunk(
                new net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket(chunk)));
        context.waitTicks(3);
        context.runOnClient(mc -> {
            var panel = (ScreenEntity) mc.level.getBlockEntity(right);
            if (mc.level.isLoaded(left) || panel.currentDisplay() == null || !panel.hasKeyboard())
                throw new AssertionError("Losing the origin chunk blanked the terminal or lost its keyboard");
            var renderer = new ScreenRenderer();
            var state = renderer.createRenderState();
            renderer.extractRenderState(panel, state, 0, net.minecraft.world.phys.Vec3.atCenterOf(right.south()), null);
            if (state.display == null) throw new AssertionError("No renderer for the remaining chunk");
        });
        world.getServer().runOnServer(server -> {
            var level = connection.getServerLevel();
            var origin = (ScreenEntity) level.getBlockEntity(left);
            origin.display = null;
            origin.sync();
            level.removeBlock(left.above(), false);
        });
        context.waitFor(mc -> mc.level.getBlockEntity(right) instanceof ScreenEntity panel
                && panel.currentDisplay() == null && !panel.hasKeyboard());
        world.getServer().runOnServer(server -> {
            var level = connection.getServerLevel();
            connection.getServerPlayer().connection.send(new net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket(
                    level.getChunkAt(left), level.getChunkSource().getLightEngine(), null, null));
        });
        context.waitFor(mc -> mc.level.getBlockEntity(left) instanceof ScreenEntity);
    }

    private static void checkFlatDisplay(ClientGameTestContext context, TestSingleplayerContext world,
                                         Direction pitch, Direction yaw) {
        var pos = context.computeOnClient(mc -> mc.player.blockPosition().relative(yaw.getOpposite(), 2)
                .above(pitch == Direction.UP ? -1 : 4));
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            var source = world.getConnection().getServerPlayer().blockPosition().east(2).above();
            var screen = (ScreenEntity) level.getBlockEntity(source);
            level.setBlockAndUpdate(pos, screen.getBlockState().setValue(ScreenBlock.PITCH, pitch)
                    .setValue(ScreenBlock.FACING, yaw));
            var copy = (ScreenEntity) level.getBlockEntity(pos);
            copy.display = CaseFrame.decode(CaseFrame.snapshot(screen.display), ((ScreenBlock) screen.getBlockState().getBlock()).tier);
            copy.sync();
        });
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof ScreenEntity screen && screen.display != null);
        context.getInput().lookAt(pos);
        context.waitTicks(5);
        checkDisplay(screenshot(context, "world-display-" + pitch.getName()));
    }

    private static void checkRobot(ClientGameTestContext context, TestSingleplayerContext world) {
        var pos = context.computeOnClient(mc -> mc.player.blockPosition().south(2).above());
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            level.setBlockAndUpdate(pos.north(), net.minecraft.world.level.block.Blocks.LIGHT.defaultBlockState());
            level.setBlockAndUpdate(pos, OCBlocks.ROBOT.get().defaultBlockState());
            var chassis = (RobotEntity)level.getBlockEntity(pos);
            var pc = chassis.computer();
            chassis.cargo().setItem(RobotComputer.CARGO_SIZE, new ItemStack(Items.DIAMOND_PICKAXE));
            var player = world.getConnection().getServerPlayer();
            ComputerCaseGameTest.equip(pc.createMenu(1, player.getInventory(), player));
            try {
                ComputerCaseGameTest.firmware(pc, """
                        component.invoke(component.list("robot")(), "setLightColor", 0x33aaff)
                        computer.beep(880, 0.1)
                        while true do computer.pullSignal() end
                        """);
            } catch (Exception e) { throw new AssertionError(e); }
            pc.toggle();
        });
        context.getInput().lookAt(pos);
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof RobotEntity);
        context.waitTicks(30);
        var image = screenshot(context, "robot");
        int blue = 0, cyan = 0;
        int center = image.getWidth() / 2;
        for (int y = image.getHeight()/2 - 105; y < image.getHeight()/2 + 105; y++) {
            for (int x = center - 170; x < center + 65; x++) {
                int rgb = image.getRGB(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (x < center - 65) {
                    if (g > r + 50 && b > r + 50 && Math.abs(g - b) < 30) cyan++;
                } else if (Math.abs(y - image.getHeight()/2) < 40 && b > 110 && b > g + 25 && g > r + 40) blue++;
            }
        }
        if (blue < 40) throw new AssertionError("Missing robot light, blue pixels " + blue);
        if (cyan < 30) throw new AssertionError("Missing equipped diamond pickaxe, cyan pixels " + cyan);
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            var pc = ((RobotEntity)level.getBlockEntity(pos)).computer();
            pc.toggle();
            var player = world.getConnection().getServerPlayer();
            ComputerCaseGameTest.equip(pc.createMenu(1, player.getInventory(), player));
            ((RobotEntity)level.getBlockEntity(pos)).cargo().setItem(26, new ItemStack(Items.DIAMOND));
            level.getBlockState(pos).useWithoutItem(level, player,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false));
        });
        context.waitFor(mc -> mc.gui.screen() != null);
        context.runOnClient(mc -> {
            if (!(mc.player.containerMenu instanceof TerminalMenu menu) || menu.slots.size() != 67)
                throw new AssertionError("Missing combined robot inventory screen");
        });
        clickPower(context, "gui.opencomputers.start");
        awaitText(context, "/home #");
        checkTextInput(context, true);
        context.getInput().typeChars("lua");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        awaitText(context, "lua>");
        world.getServer().runOnServer(server -> world.getConnection().getServerLevel()
                .setBlockAndUpdate(pos.north(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()));
        context.getInput().typeChars("robot.forward()");
        context.getInput().holdKey(InputConstants.KEY_RETURN);
        context.runOnClient(mc -> {
            var repeat = new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN, 0, 0, true);
            for (int i = 0; i < 6; i++) mc.gui.screen().keyPressed(repeat);
        });
        context.getInput().releaseKey(InputConstants.KEY_RETURN);
        context.getInput().typeChars("6*7");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        awaitText(context, "\"solid\"\nlua> 6*7\n42\nlua>");
        context.runOnClient(mc -> {
            var gui = mc.gui.screen();
            var menu = (TerminalMenu)mc.player.containerMenu;
            if (menu.display().width() != 50 || menu.display().height() != 16 || menu.display().depth() != 1)
                throw new AssertionError("Expected Tier 1 robot screen");
            if (menu.getSlot(26).isActive()) throw new AssertionError("Unscrolled slot visible");
            for (int i = 0; i < 4; i++) gui.mouseScrolled(gui.width / 2.0 + 60, gui.height / 2.0 + 50, 0, -1);
            if (!menu.getSlot(26).isActive() || menu.getSlot(0).isActive() || !menu.getSlot(26).getItem().is(Items.DIAMOND))
                throw new AssertionError("Robot inventory did not scroll to final slot");
        });
        context.getInput().setCursorPos(5, 5);
        context.waitTicks(4);
        context.takeScreenshot("robot-inventory");
        context.runOnClient(mc -> {
            var gui = mc.gui.screen();
            var button = gui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .findFirst().orElseThrow();
            if (button.getY() + 103 > gui.height) throw new AssertionError("Robot panel clipped at GUI scale");
        });
        clickPower(context, "gui.opencomputers.stop");
        context.waitFor(mc -> mc.player.containerMenu instanceof TerminalMenu menu && menu.display() == null);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitFor(mc -> mc.gui.screen() == null);
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            level.removeBlock(pos.north(), false);
            level.removeBlock(pos, false);
        });
    }

    private static void checkRack(ClientGameTestContext context, TestSingleplayerContext world) {
        var pos = context.computeOnClient(mc -> mc.player.blockPosition().south(2).above());
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            var state = OCBlocks.RACK.get().defaultBlockState();
            // A fixed light in front keeps the texture check independent of daylight tint.
            level.setBlockAndUpdate(pos.north(), net.minecraft.world.level.block.Blocks.LIGHT.defaultBlockState());
            level.setBlockAndUpdate(pos.west(), state);
            level.setBlockAndUpdate(pos, state);
            var rack = (RackEntity) level.getBlockEntity(pos);
            rack.inventory().setItem(0, part("server_1"));
            rack.inventory().setItem(2, part("server_3"));
        });
        context.getInput().lookAt(pos);
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof RackEntity rack && rack.status(2) == 1);
        context.waitTicks(10);
        var image = screenshot(context, "rack-bays");
        // The unpowered server texture has muted green indicators. Check the plate itself, independently of the full-bright overlays.
        int green = 0;
        for (int y = image.getHeight() / 3; y < 2 * image.getHeight() / 3; y++) {
            for (int x = image.getWidth() / 2 - 80; x < image.getWidth() / 2 + 80; x++) {
                int rgb = image.getRGB(x,y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (g > 40 && g < 105 && g > r + 8 && g > b + 8 && Math.abs(r - b) < 10) green++;
            }
        }
        if (green < 40) throw new AssertionError("Dark server plates, visible green pixels: " + green);

        // Simulate the update an observer receives, without a menu covering the rack.
        world.getServer().runOnServer(server -> {
            var connection = world.getConnection();
            var rack = (RackEntity) connection.getServerLevel().getBlockEntity(pos);
            var packet = net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(rack, (block, registries) -> {
                var tag = rack.getUpdateTag(registries);
                tag.putInt("open", 4);
                return tag;
            });
            connection.getServerPlayer().connection.send(packet);
        });
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof RackEntity rack
                && rack.openness(2,0) < rack.openness(2,1) && rack.openness(0,1) == 0);
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof RackEntity rack && rack.openness(2,0) == 1);
        context.takeScreenshot("rack-extended");
        world.getServer().runOnServer(server -> {
            var rack = (RackEntity) world.getConnection().getServerLevel().getBlockEntity(pos);
            try {
                ComputerCaseGameTest.equipBroadcaster(rack.blade(2));
            } catch (Exception e) { throw new AssertionError(e); }
            rack.blade(2).toggle();
        });
        context.waitFor(mc -> mc.level.getBlockEntity(pos) instanceof RackEntity rack && rack.networkLights() == 4);
        context.waitTicks(12);
        boolean lit = false, dark = false;
        for (int i = 0; i < 6 && !(lit && dark); i++) {
            var frame = screenshot(context, "rack-network-" + i);
            int blue = 0;
            for (int y = frame.getHeight()/2; y < frame.getHeight()/2 + 60; y++) {
                for (int x = frame.getWidth()/2; x < frame.getWidth()/2 + 80; x++) {
                    int rgb = frame.getRGB(x,y);
                    int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                    if (b > 150 && b > g + 20 && g > r + 20) blue++;
                }
            }
            lit |= blue > 20;
            dark |= blue == 0;
            context.waitTicks(1);
        }
        if (!lit || !dark) throw new AssertionError("Network light did not blink, lit=" + lit + " dark=" + dark);
        world.getServer().runOnServer(server -> {
            var level = world.getConnection().getServerLevel();
            level.removeBlock(pos, false);
            level.removeBlock(pos.west(), false);
            level.removeBlock(pos.north(), false);
        });
    }

    private static int greenRun(BufferedImage image) {
        int longest = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            int run = 0;
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                if ((rgb >> 8 & 255) > 150 && (rgb >> 16 & 255) < 90 && (rgb & 255) < 90)
                    longest = Math.max(longest, ++run);
                else run = 0;
            }
        }
        return longest;
    }

    private static void checkDisplay(BufferedImage panel) {
        int green = 0, yellow = 0, greenY = 0, yellowY = 0;
        for (int y = panel.getHeight() / 4; y < 3 * panel.getHeight() / 4; y++) {
            for (int x = panel.getWidth() / 3; x < 2 * panel.getWidth() / 3; x++) {
                int rgb = panel.getRGB(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (g > 150 && r < 90 && b < 90) { green++; greenY += y; }
                if (g > 160 && r > 160 && b < 90) { yellow++; yellowY += y; }
            }
        }
        if (green < 400 || yellow < 5 || greenY / green <= yellowY / yellow)
            throw new AssertionError("Missing or inverted in-world GPU fill and OpenOS text: " + green + ", " + yellow);
    }

    private static void clickPower(ClientGameTestContext context, String action) {
        var cursor = context.computeOnClient(mc -> {
            var window = mc.getWindow();
            var gui = mc.gui.screen();
            boolean robot = mc.player.containerMenu instanceof TerminalMenu;
            double x = robot ? (gui.width - 256) / 2 + 14 :
                    (gui.width - 176) / 2 + (((CaseMenu) mc.player.containerMenu).blade ? 57 : 79);
            double y = robot ? Math.min((gui.height - 256) / 2, gui.height - 256) + 162 : (gui.height - 166) / 2 + 42;
            if (!(gui.getChildAt(x, y).orElseThrow() instanceof Button button)
                    || !button.getMessage().getString().equals(net.minecraft.network.chat.Component.translatable(action).getString()))
                throw new AssertionError("Expected clickable " + action);
            return new double[]{x * window.getScreenWidth() / gui.width, y * window.getScreenHeight() / gui.height};
        });
        context.getInput().setCursorPos(cursor[0], cursor[1]);
        context.waitTicks(2);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static void checkTextInput(ClientGameTestContext context, boolean expected) {
        // Fabric's typeChars injects character events even when the OS is not sending them.
        context.runOnClient(mc -> {
            if (SDLKeyboard.SDL_TextInputActive(mc.getWindow().handle()) != expected)
                throw new AssertionError(expected ? "Terminal did not enable native text input"
                        : "Terminal kept text input after closing");
        });
    }

    private static void use(ClientGameTestContext context, TestSingleplayerContext world, int height) {
        context.waitFor(mc -> mc.gui.screen() == null);
        world.getServer().runOnServer(server -> {
            var player = world.getConnection().getServerPlayer();
            var level = world.getConnection().getServerLevel();
            var pos = player.blockPosition().east(2).above(height);
            level.getBlockState(pos).useWithoutItem(level, player,
                    new BlockHitResult(player.position(), Direction.WEST, pos, false));
        });
    }

    private static void checkInventory(ClientGameTestContext context, TestSingleplayerContext world) {
        var connection = world.getConnection();
        context.runOnClient(mc -> {
            var screen = (CaseScreen) mc.gui.screen();
            var power = screen.children().stream().filter(Button.class::isInstance)
                    .map(Button.class::cast).filter(Button::isVisible).toList();
            if (power.size() != 1 || power.getFirst().getWidth() != 18 || power.getFirst().getHeight() != 18
                    || power.getFirst().getX() != (screen.width - 176) / 2 + 70
                    || power.getFirst().getY() != (screen.height - 166) / 2 + 33)
                throw new AssertionError("Expected the original 18px power switch beside the EEPROM");
        });
        context.waitTicks(5); // Let the first status packet arrive before simulating a long error.
        var empty = screenshot(context, "empty-case");
        // Long diagnostics must fit to the left of the motherboard.
        context.runOnClient(mc -> ((CaseMenu) mc.player.containerMenu).setError("Disk or EEPROM unavailable"));
        var error = screenshot(context, "error");
        context.runOnClient(mc -> ((CaseMenu) mc.player.containerMenu).setError(""));
        var scale = context.computeOnClient(mc -> mc.getWindow().getGuiScale());
        int left = (empty.getWidth() / scale - 176) / 2;
        int top = (empty.getHeight() / scale - 166) / 2;
        boolean diagnostic = false;
        for (int y = 52; y < 70; y++) {
            for (int x = 8; x < 160; x++) {
                int px = (left + x) * scale, py = (top + y) * scale;
                if (empty.getRGB(px, py) == error.getRGB(px, py)) continue;
                if (x >= 93) throw new AssertionError("Error overlaps board");
                diagnostic = true;
            }
        }
        if (!diagnostic) throw new AssertionError("Missing boot error");

        world.getServer().runOnServer(server -> connection.getServerPlayer().containerMenu.getSlot(10).set(
                BuiltInRegistries.ITEM.getValue(Identifier.parse("opencomputers:ram_4")).getDefaultInstance()));
        context.waitFor(mc -> mc.player.containerMenu.getSlot(10).hasItem());
        var cursor = context.computeOnClient(mc -> {
            var window = mc.getWindow();
            var gui = mc.gui.screen();
            return new double[]{(left + 16.0) * window.getScreenWidth() / gui.width,
                    (top + 92.0) * window.getScreenHeight() / gui.height};
        });
        context.getInput().setCursorPos(cursor[0], cursor[1]);
        var highlighted = screenshot(context, "matching");
        context.getInput().setCursorPos(0, 0);
        int x = (left + 122) * scale;
        for (int y : new int[]{18, 36, 54}) {
            int py = (top + y) * scale;
            boolean changed = empty.getRGB(x, py) != highlighted.getRGB(x, py);
            if (changed != (y != 18)) throw new AssertionError("Expected just the two RAM slots to highlight");
        }
    }

    private static BufferedImage screenshot(ClientGameTestContext context, String name) {
        try {
            return ImageIO.read(context.takeScreenshot(name).toFile());
        } catch (IOException e) { throw new AssertionError(e); }
    }

    private static void awaitPrompt(ClientGameTestContext context, String prompt) {
        context.waitFor(mc -> {
            if (!(mc.player.containerMenu instanceof TerminalMenu menu) || menu.screen.currentDisplay() == null) return false;
            var display = menu.screen.currentDisplay();
            for (int row = display.viewportHeight(); row > 0; row--) {
                String line = display.line(row).strip();
                if (!line.isEmpty()) return line.equals(prompt);
            }
            return false;
        }, 100);
    }

    private static ItemStack part(String name) {
        return BuiltInRegistries.ITEM.getValue(Identifier.parse("opencomputers:" + name)).getDefaultInstance();
    }

    private static void awaitText(ClientGameTestContext context, String expected) {
        context.waitFor(mc -> {
            if (!(mc.player.containerMenu instanceof TerminalMenu menu) || menu.display() == null) return false;
            var lines = new StringBuilder();
            for (int i = 1; i <= menu.display().viewportHeight(); i++)
                lines.append(menu.display().line(i).stripTrailing()).append('\n');
            return lines.toString().contains(expected);
        }, 600);
    }
}
