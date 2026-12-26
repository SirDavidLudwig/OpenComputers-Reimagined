package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.MemoryFileSystem;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.runtime.MachineHardware.Cpu.*;
import static li.cil.oc.core.runtime.MachineHardware.Ram.*;
import static org.junit.jupiter.api.Assertions.*;

class MachineHardwareTest {
    @Test
    void addsModulesBySizeAndAveragesTheirTiersWithTheProcessor() {
        var modules = List.of(K192, K256, K384, K512, K768, K1024);
        var sizes = List.of(192, 256, 384, 512, 768, 1024);
        for (int i = 0; i < modules.size(); i++) {
            var hardware = new MachineHardware(TWO, modules.get(i));
            assertEquals(sizes.get(i) * 1024, hardware.memoryBytes());
            assertEquals(0.75 + (i / 2) * 0.25, hardware.callBudget());
        }
        var mixed = new MachineHardware(ONE, K256, K512, K1024);
        assertEquals(1792 * 1024, mixed.memoryBytes());
        assertEquals(0.875, mixed.callBudget());
        assertEquals(64 * 1024 * 1024, new MachineHardware(CREATIVE,
                Collections.nCopies(2049, K1024)).memoryBytes());
        assertEquals(1.5, new MachineHardware(CREATIVE, K1024).callBudget());
        assertThrows(UnsupportedOperationException.class, () -> mixed.memory().clear());
    }

    private int calls;
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", context -> () -> {
                for (var entry : context.components().entrySet()) {
                    if (entry.getValue().equals("test")) {
                        while (context.tryInvoke(entry.getKey(), "op") != null) calls++;
                    }
                }
                return new ExecutionResult.Sleep(1);
            }).build();

    private li.cil.oc.core.network.ComponentNetwork.Node add(Machine machine, String type) {
        var node = runtime.network().addNode(Visibility.NETWORK);
        node.attach(new Component<>(new ComponentType<>(type, Map.of("op",
                new Callback<>("operation", 8, Callback.Access.METHOD, (d,c,a) -> null))), new Object()),
                Visibility.NEIGHBORS);
        machine.node().connect(node);
        return node;
    }

    @Test
    void spendsOneMixedBudgetAcrossDevicesAndRefreshesEachTick() {
        try (var pc = runtime.createMachine("test", UUID.randomUUID(), new MachineHardware(ONE, K256, K512, K1024))) {
            add(pc, "test");
            add(pc, "test");
            assertTrue(pc.start());
            pc.tick();
            assertEquals(7, calls);
            pc.tick();
            assertEquals(14, calls);
        }
    }

    @Test
    void rejectsMissingPartsAndOverloadAtBootAndWhileSleeping() {
        for (var hardware : List.of(new MachineHardware(NONE, K512), new MachineHardware(ONE))) {
            try (var pc = runtime.createMachine("test", UUID.randomUUID(), hardware)) {
                assertFalse(pc.start());
                assertEquals(hardware.cpu() == NONE ? "no CPU" : "no RAM", pc.lastError().getMessage());
            }
        }
        for (var cpu : List.of(ONE, TWO, THREE)) {
            try (var pc = runtime.createMachine("test", UUID.randomUUID(), new MachineHardware(cpu, K512))) {
                int limit = switch (cpu) { case ONE -> 8; case TWO -> 12; default -> 16; };
                for (int i = 0; i < limit; i++) add(pc, "card");
                for (int i = 0; i < 3; i++) add(pc, "filesystem");
                assertTrue(pc.start());
                pc.tick();
                var extra = add(pc, "filesystem");
                pc.tick();
                assertEquals(Machine.State.CRASHED, pc.state());
                assertEquals("too many components", pc.lastError().getMessage());
                assertFalse(pc.start());
                extra.remove();
                assertTrue(pc.start());
                assertNull(pc.lastError());
            }
        }
        assertEquals(1024, CREATIVE.maxComponents);
    }

    @Test
    void gpuTierSetsDrawCostsAndExhaustionLeavesTheDisplayAlone() throws Exception {
        for (var tier : DisplayTier.values()) {
            int factor = 1 << tier.ordinal();
            var screen = new TextScreen(DisplayTier.THREE);
            var graphics = new Component<>(GraphicsCard.TYPE, new GraphicsCard(tier));
            var test = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
                    .architecture("gpu", ctx -> () -> {
                        var gpu = ctx.components().entrySet().stream().filter(e -> e.getValue().equals("gpu")).findFirst().orElseThrow().getKey();
                        for (int i = 0; i < 16 * factor; i++) {
                            assertNotNull(ctx.tryInvoke(gpu, "fill", 1,1,1,1,"x"));
                            assertNotNull(ctx.tryInvoke(gpu, "set", 1,1,"a"));
                            assertNotNull(ctx.tryInvoke(gpu, "set", 1,1,"b"));
                        }
                        assertNull(ctx.tryInvoke(gpu, "set", 1,1,"!"));
                        assertEquals('b', screen.cell(1,1).codePoint());
                        return new ExecutionResult.Shutdown(false);
                    }).build();
            try (var pc = test.createMachine("gpu", UUID.randomUUID())) {
                var methods = graphics.type().methods();
                assertEquals(16 * factor, methods.get("copy").directLimit());
                assertEquals(32 * factor, methods.get("setBackground").directLimit());
                assertEquals(32 * factor, methods.get("setForeground").directLimit());
                assertEquals(List.of(2,8,16).get(tier.ordinal()), methods.get("setPaletteColor").directLimit());
                var panel = test.network().addNode(Visibility.NETWORK);
                panel.attach(new Component<>(TextScreen.TYPE,screen), Visibility.NETWORK);
                var card = test.network().addNode(Visibility.NETWORK);
                card.attach(graphics,Visibility.NETWORK);
                pc.node().connect(panel);
                pc.node().connect(card);
                graphics.invoke("bind",pc,panel.address().toString());
                assertTrue(pc.start());
                pc.tick();
                assertEquals(Machine.State.STOPPED,pc.state(),()->String.valueOf(pc.lastError()));
            }
        }
    }

    @Test
    void filesystemBulkCallsUseOriginalPerOperationLimits() {
        var methods = MemoryFileSystem.TYPE.methods();
        assertEquals(4, methods.get("open").directLimit());
        assertEquals(15, methods.get("read").directLimit());
    }

    @Test
    void drawingToRamIsFreeAndOnlyChangedPagesPayFullUploadCost() throws Exception {
        var screen = new TextScreen(DisplayTier.TWO);
        var graphics = new Component<>(GraphicsCard.TYPE, new GraphicsCard(DisplayTier.TWO));
        var id = UUID.randomUUID();
        var rt = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
                .architecture("video", ctx -> () -> {
                    if (ctx.uptimeTicks() == 2) {
                        for (int i=0; i<100; i++) assertNotNull(ctx.tryInvoke(id,"bitblt"));
                        assertNotNull(ctx.tryInvoke(id,"set",1,1,"B"));
                        assertNull(ctx.tryInvoke(id,"bitblt"));
                        assertEquals('A',screen.cell(1,1).codePoint());
                        return new ExecutionResult.Sleep(0);
                    }
                    for (int i=0; i<200; i++) assertNotNull(ctx.tryInvoke(id,"set",1,1,"A"));
                    assertNotNull(ctx.tryInvoke(id,"bitblt",1,2,1,1,1,1));
                    assertNotNull(ctx.tryInvoke(id,"bitblt"));
                    assertEquals('A',screen.cell(2,1).codePoint());
                    assertNull(ctx.tryInvoke(id,"bitblt"));
                    return new ExecutionResult.Sleep(0);
                }).build();
        try (var pc = rt.createMachine("video",UUID.randomUUID())) {
            var display = rt.network().addNode(Visibility.NETWORK);
            display.attach(new Component<>(TextScreen.TYPE,screen),Visibility.NETWORK);
            var card = rt.network().addNode(id,Visibility.NETWORK);
            card.attach(graphics,Visibility.NEIGHBORS);
            pc.node().connect(card);
            pc.node().connect(display);
            assertTrue(pc.start());
            graphics.invoke("bind",pc,display.address().toString());
            graphics.invoke("allocateBuffer",pc);
            graphics.invoke("setActiveBuffer",pc,1);
            pc.tick();
            pc.tick();
            assertEquals(Machine.State.RUNNING,pc.state(),()->String.valueOf(pc.lastError()));
        }
    }
}
