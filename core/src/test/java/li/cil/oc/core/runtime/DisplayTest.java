package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.network.Visibility;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DisplayTest {
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", context -> () -> new ExecutionResult.Sleep(0)).build();
    private final Machine machine = runtime.createMachine("test", UUID.randomUUID());
    private final TextScreen screen = new TextScreen(5, 3);
    private final Component<GraphicsCard> card = new Component<>(GraphicsCard.TYPE, new GraphicsCard());
    private final Component<TextScreen> display = new Component<>(TextScreen.TYPE, screen);
    private final UUID id = UUID.randomUUID();

    private Object[] call(String method, Object... args) throws Exception {
        return card.invoke(method, machine, args);
    }

    private void bind() throws Exception {
        var node = runtime.network().addNode(id, Visibility.NETWORK);
        node.attach(display, Visibility.NETWORK);
        machine.node().connect(node);
        assertEquals(true, call("bind", id.toString())[0]);
    }

    @Test
    void bindsOnlyVisibleScreensAndRechecksOnEveryWrite() throws Exception {
        assertNull(call("bind", id.toString())[0]);
        bind();
        assertEquals(id.toString(), call("getScreen")[0]);
        assertNull(call("bind", machine.node().address().toString())[0]);
        assertEquals(true, call("set", 1, 1, "old")[0]);
        assertEquals(true, display.invoke("turnOff", machine)[0]);
        assertFalse(screen.isOn());
        assertEquals(true, display.invoke("turnOn", machine)[0]);
        machine.close();
        assertNull(call("set", 1, 1, "new")[0]);
        assertEquals("old  ", screen.line(1));
    }

    @Test
    void copiesOverlapsClipsInBothAxesAndPreservesCellColors() throws Exception {
        bind();
        assertEquals(0xffffff, call("setForeground", 0x112233)[0]);
        assertEquals(0, call("setBackground", 0xabcdef)[0]);
        call("set", 0, 1, "xA😀CDEFG");
        assertEquals("A😀CDE", screen.line(1));
        call("copy", 1, 1, 4, 1, 1, 0);
        assertEquals("AA😀CD", screen.line(1));
        call("setForeground", 0xffffff);
        assertArrayEquals(new Object[]{"😀", 0x112233, 0xabcdef}, call("get", 3, 1));
        call("fill", 0, 2, Integer.MAX_VALUE, 5, ".");
        call("set", 1, 2, "xyz", true);
        assertEquals("x....", screen.line(2));
        assertEquals("y....", screen.line(3));
        call("copy", 1, 1, Integer.MAX_VALUE, 3, 0, 1);
        assertEquals("AA😀CD", screen.line(2));
        assertEquals("x....", screen.line(3));
        call("copy", 1, 1, 2, 2, Integer.MAX_VALUE, Integer.MIN_VALUE);
        assertEquals("AA😀CD", screen.line(2));
    }

    @Test
    void validatesBeforeChangingResolutionOrPainting() throws Exception {
        bind();
        call("set", 1, 1, "abc");
        assertThrows(IllegalArgumentException.class, () -> call("setResolution", 6, 2));
        assertThrows(IllegalArgumentException.class, () -> call("fill", 1, 1, 3, 1, "xy"));
        assertThrows(IllegalArgumentException.class, () -> call("setBackground", -1));
        assertArrayEquals(new Object[]{5, 3}, call("getResolution"));
        assertEquals("abc  ", screen.line(1));
        call("setResolution", 2, 2);
        assertEquals("ab", screen.line(1));
        assertArrayEquals(new Object[]{5, 3}, call("maxResolution"));
        assertArrayEquals(new Object[]{2, 2}, call("getResolution"));
        assertThrows(IllegalArgumentException.class, () -> screen.cell(0, 1));
    }

    @Test
    void machineShutdownReleasesAllVideoMemory() throws Exception {
        bind();
        assertTrue(machine.start());
        call("allocateBuffer", 5, 3);
        call("setActiveBuffer", 1);
        machine.stop();
        assertEquals(0, call("getActiveBuffer")[0]);
        assertEquals(call("totalMemory")[0], call("freeMemory")[0]);
        assertEquals(java.util.List.of(), call("buffers")[0]);
        machine.close();
    }

    @Test
    void resizeNotifiesAllComputersWatchingTheScreenOnlyWhenChanged() throws Exception {
        var events = new java.util.ArrayList<Signal>();
        var rt = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
                .architecture("monitor", ctx -> () -> {
                    for (Signal signal; (signal = ctx.pollSignal()) != null;) events.add(signal);
                    return new ExecutionResult.Sleep(0);
                }).build();
        try (var first = rt.createMachine("monitor",UUID.randomUUID());
             var second = rt.createMachine("monitor",UUID.randomUUID())) {
            var node = rt.network().addNode(id,Visibility.NETWORK);
            node.attach(display,Visibility.NETWORK);
            first.node().connect(node);
            second.node().connect(node);
            assertTrue(first.start());
            assertTrue(second.start());
            card.invoke("bind",first,id.toString());
            card.invoke("setViewport",first,4,2);
            card.invoke("setViewport",first,4,2);
            first.tick();
            second.tick();
            assertEquals(2,events.size());
            for (var signal : events) {
                assertEquals("screen_resized",signal.name());
                assertEquals(id.toString(),signal.arguments().checkString(0));
                assertEquals(4,signal.arguments().checkInteger(1));
                assertEquals(2,signal.arguments().checkInteger(2));
            }
        }
    }
}
