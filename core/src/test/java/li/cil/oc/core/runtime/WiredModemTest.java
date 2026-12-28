package li.cil.oc.core.runtime;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.WiredModem;
import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static li.cil.oc.core.network.Visibility.*;
import static org.junit.jupiter.api.Assertions.*;

class WiredModemTest {
    private final ComputerRuntime runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
            .architecture("test", context -> () -> new ExecutionResult.Sleep(0)).build();

    @Test
    void separateHostsCanJoinOneGraphAndEnforceTheirOwnCpuLimits() {
        var network = new ComponentNetwork();
        class Host extends ComputerRuntimeTest.Host {
            @Override public ComponentNetwork componentNetwork() { return network; }
        }
        var a = ComputerRuntime.builder(new Host()).architecture("a", c -> () -> new ExecutionResult.Sleep(20)).build();
        var b = ComputerRuntime.builder(new Host()).architecture("b", c -> () -> new ExecutionResult.Sleep(20)).build();
        var cable = network.addNode(NONE);
        try (var low = a.createMachine("a", UUID.randomUUID(), new MachineHardware(MachineHardware.Cpu.ONE, MachineHardware.Ram.K512));
             var high = b.createMachine("b", UUID.randomUUID())) {
            assertSame(network, a.network());
            low.node().connect(cable);
            high.node().connect(cable);
            for (int i = 0; i < 8; i++) {
                var port = network.addNode(NETWORK);
                port.attach(new Component<>(Keyboard.TYPE, new Keyboard(port)), NETWORK);
                cable.connect(port);
            }
            assertEquals(8, low.node().components().size());
            assertTrue(low.start());
            assertTrue(high.start());
            var extra = network.addNode(NETWORK);
            extra.attach(new Component<>(Keyboard.TYPE, new Keyboard(extra)), NETWORK);
            cable.connect(extra);
            low.tick();
            high.tick();
            assertEquals("too many components", low.lastError().getMessage());
            assertNull(high.lastError());
            assertEquals(9, high.node().components().size());
            cable.remove();
            assertTrue(high.node().components().isEmpty());
            assertTrue(low.start());
        }
    }

    @Test
    void wakeMatchesClosedPortsAndHonorsDestinationAndFuzzyFlag() throws Exception {
        var sender = new Station();
        var receiver = new Station();
        sender.card.connect(receiver.card);
        assertArrayEquals(new Object[]{null, false}, receiver.call("setWakeMessage", "rise"));
        assertArrayEquals(new Object[]{"rise", false}, receiver.call("getWakeMessage"));
        receiver.machine.stop();
        sender.call("send", UUID.randomUUID().toString(), 1, "rise");
        sender.call("broadcast", 1, "rise", "extra");
        sender.call("broadcast", 1, 123);
        assertEquals(Machine.State.STOPPED, receiver.machine.state());
        sender.call("broadcast", 1, "rise".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(Machine.State.RUNNING, receiver.machine.state());
        assertArrayEquals(new Object[]{"rise", false}, receiver.call("setWakeMessage", "new", true));
        receiver.machine.stop();
        sender.call("send", receiver.card.address().toString(), 65535, "new", true);
        assertEquals(Machine.State.RUNNING, receiver.machine.state());
        assertArrayEquals(new Object[]{"new", true}, receiver.call("setWakeMessage", null, false));
        receiver.machine.stop();
        sender.call("broadcast", 1, "new");
        assertEquals(Machine.State.STOPPED, receiver.machine.state());
    }

    private final class Station {
        final Machine machine = runtime.createMachine("test", UUID.randomUUID());
        final ComponentNetwork.Node card = runtime.network().addNode(NETWORK);

        Station() {
            card.attach(new Component<>(WiredModem.TYPE, new WiredModem(card)), NEIGHBORS);
            machine.node().connect(card);
            machine.start();
        }

        Object[] call(String method, Object... args) throws Exception {
            return machine.node().invoke(card.address(), method, args);
        }
    }

    @Test
    void routesByAddressAndPortAcrossCablesWithoutExposingRemoteHardware() throws Exception {
        var sender = new Station();
        var receiver = new Station();
        var third = new Station();
        var cable = runtime.network().addNode(NONE);
        sender.card.connect(cable);
        receiver.card.connect(cable);
        third.card.connect(cable);
        assertEquals(1, sender.machine.node().components().size());
        assertEquals(true, receiver.call("open", 42)[0]);
        assertEquals(false, receiver.call("open", 42)[0]);
        third.call("open", 42);
        var events = new java.util.ArrayList<Signal>();
        var listener = runtime.network().addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("modem_message")) events.add(Signal.snapshot(name, args));
            return true;
        });
        listener.connect(receiver.card);
        listener.connect(third.card);
        sender.call("broadcast", 123, "drop");
        assertTrue(events.isEmpty());
        byte[] bytes = {7};
        sender.call("send", receiver.card.address().toString(), 42, "hello", bytes, null);
        bytes[0] = 0;
        assertEquals(1, events.size());
        var args = events.getFirst().arguments();
        assertEquals(receiver.card.address().toString(), args.checkString(0));
        assertEquals(sender.card.address().toString(), args.checkString(1));
        assertEquals(42, args.checkInteger(2));
        assertEquals(0, args.checkDouble(3));
        assertEquals("hello", args.checkString(4));
        assertEquals(7, args.checkByteArray(5)[0]);
        assertFalse(args.isDefined(6));
        sender.call("broadcast", 42);
        assertEquals(3, events.size());
        sender.card.disconnect(cable);
        sender.call("broadcast", 42);
        assertEquals(3, events.size());
        sender.card.connect(cable);
        receiver.machine.stop();
        receiver.machine.start();
        assertEquals(false, receiver.call("isOpen", 42)[0]);
        assertEquals(true, third.call("close")[0]);
        sender.call("broadcast", 42);
        assertEquals(3, events.size());
    }

    @Test
    void enforcesPortAndPayloadLimitsBeforeDelivery() throws Exception {
        var station = new Station();
        for (int port : new int[]{0, 65536}) {
            assertThrows(IllegalArgumentException.class, () -> station.call("open", port));
        }
        for (int port = 1; port <= 16; port++) assertEquals(true, station.call("open", port)[0]);
        assertNull(station.call("open", 17)[0]);
        station.call("close", 1);
        assertEquals(true, station.call("open", 65535)[0]);
        assertEquals(true, station.call("broadcast", 1, new byte[8192])[0]);
        assertThrows(IllegalArgumentException.class, () -> station.call("broadcast", 1, "é".repeat(4097)));
        assertThrows(IllegalArgumentException.class, () -> station.call("broadcast", 1, 1,2,3,4,5,6,7,8,9));
        assertThrows(IllegalArgumentException.class, () -> station.call("broadcast", 1, new Object()));
    }

    @Test
    void removingAReceiverDuringBroadcastDoesNotFailTheSender() throws Exception {
        var sender = new Station();
        var a = new Station();
        var b = new Station();
        sender.card.connect(a.card);
        sender.card.connect(b.card);
        a.call("open", 1);
        b.call("open", 1);
        var received = new java.util.ArrayList<Object>();
        var listener = runtime.network().addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("modem_message")) {
                received.add(args[0]);
                var other = a.card.address().toString().equals(args[0]) ? b : a;
                other.card.remove();
            }
            return true;
        });
        listener.connect(a.card);
        listener.connect(b.card);
        assertEquals(true, sender.call("broadcast", 1, "packet")[0]);
        assertEquals(1, received.size());
    }
}
