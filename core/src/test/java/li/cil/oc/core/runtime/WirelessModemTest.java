package li.cil.oc.core.runtime;

import li.cil.oc.core.device.Modem;
import li.cil.oc.core.device.WirelessNetwork;
import li.cil.oc.core.device.WirelessNetwork.Position;
import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.UUID;

import static li.cil.oc.core.device.Modem.Kind.*;
import static li.cil.oc.core.network.Visibility.NETWORK;
import static org.junit.jupiter.api.Assertions.*;

class WirelessModemTest {
    private final WirelessNetwork air = new WirelessNetwork();
    private final ComponentNetwork graph = new ComponentNetwork();

    private final class Station {
        final Modem modem;
        final ComponentNetwork.Node card = graph.addNode(NETWORK);
        final ArrayList<Signal> messages = new ArrayList<>();
        final ComponentNetwork.Node computer = graph.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("modem_message")) messages.add(Signal.snapshot(name, args));
            return true;
        });

        Station(Modem.Kind kind, int x) throws Exception { this(kind, x, air); }
        Station(Modem.Kind kind, int x, WirelessNetwork world) throws Exception {
            modem = Modem.attach(card, kind, world, new Position(x, 2, -1));
            computer.connect(card);
            call("open", 42);
        }

        Object call(String method, Object... args) throws Exception {
            return computer.invoke(card.address(), method, args)[0];
        }
    }

    @Test void mobileRadioKeepsItsPortAcrossCellBoundaries() throws Exception {
        var robot = new Station(WIRELESS_1, 0);
        var base = new Station(WIRELESS_1, 300);
        robot.modem.relocate(new Position(299, 2, -1));
        base.call("broadcast", 42, "moved");
        assertEquals(1, robot.messages.size());
        assertEquals(1.0, robot.messages.getFirst().arguments().checkDouble(3));
        robot.call("broadcast", 42);
        assertEquals(1, base.messages.size());
    }

    @Test void tierOneIsRadioOnlyWithOnePortAndClampedStrength() throws Exception {
        var a = new Station(WIRELESS_1, -1);
        var b = new Station(WIRELESS_1, 15);
        var far = new Station(WIRELESS_2, 16);
        var other = new Station(WIRELESS_2, 0, new WirelessNetwork());
        var cable = new Station(WIRED, 1);
        a.card.connect(cable.card);
        assertEquals(true, a.call("isWireless"));
        assertEquals(false, a.call("isWired"));
        assertNull(a.call("open", 43));
        assertEquals(16.0, a.call("getStrength"));
        assertEquals(16.0, a.call("setStrength", 999));
        assertThrows(IllegalArgumentException.class, () -> a.call("setStrength", Double.NaN));
        a.call("broadcast", 42, "edge");
        assertEquals(1, b.messages.size());
        assertEquals(16.0, b.messages.getFirst().arguments().checkDouble(3));
        assertTrue(far.messages.isEmpty() && other.messages.isEmpty() && cable.messages.isEmpty());
        assertEquals(0.0, a.call("setStrength", -1));
        a.call("broadcast", 42);
        assertEquals(1, b.messages.size());
        b.call("send", a.card.address().toString(), 42, "receive only");
        cable.call("broadcast", 42);
        far.call("broadcast", 42);
        assertEquals(1, a.messages.size());
        assertEquals("receive only", a.messages.getFirst().arguments().checkString(4));
    }

    @Test void blocksConsumeRemainingRangeAndNeverSampleTheEndpoints() throws Exception {
        var wall = new WirelessNetwork((x,y,z) -> {
            assertTrue(x > -4 && x < 4);
            assertEquals(2, y);
            assertEquals(-1, z);
            return x == 0 ? 1.5 : 0;
        });
        var a = new Station(WIRELESS_1, -4, wall);
        var b = new Station(WIRELESS_2, 4, wall);
        a.call("setStrength", 8.5);
        a.call("broadcast", 42);
        assertTrue(b.messages.isEmpty());
        a.call("setStrength", 9);
        a.call("broadcast", 42);
        assertEquals(1, b.messages.size());
        b.call("setStrength", 8);
        b.call("broadcast", 42);
        assertTrue(a.messages.isEmpty());
    }

    @Test void deviceInfoReportsHardwareLimits() throws Exception {
        var a = new Station(WIRELESS_1, 0);
        var info = assertInstanceOf(li.cil.oc.core.component.Component.DeviceInfo.class,
                a.computer.device(a.card.address())).deviceInfo();
        assertEquals("network", info.get("class"));
        assertEquals("1", info.get("size"));
        assertEquals("16", info.get("width"));
        assertEquals("8192", info.get("capacity"));
    }

    @Test void offlineWakeRespectsPowerStateRangeAndPhysicalRemoval() throws Exception {
        class Host implements Modem.Host {
            boolean active;
            int wakes;
            Modem.Settings saved;
            public boolean active() { return active; }
            public void wake() { wakes++; }
            public void save(Modem.Settings value) { saved = value; }
        }
        var host = new Host();
        var sender = new Station(WIRELESS_2, 2);
        var receiver = new Station(WIRELESS_1, 4);
        var modem = (Modem) receiver.computer.device(receiver.card.address());
        modem.configure(modem.settings(), host);
        receiver.call("setStrength", 7.5);
        receiver.call("setWakeMessage", "on", true);
        assertEquals(new Modem.Settings(7.5, "on", true), host.saved);
        receiver.card.remove();
        var standby = graph.addNode(receiver.card.address(), NETWORK);
        var replacement = Modem.attach(standby, WIRELESS_1, air, new Position(4, 2, -1));
        replacement.configure(host.saved, host);
        assertEquals(host.saved, replacement.settings());
        sender.call("broadcast", 1, "on", "extra");
        assertEquals(0, host.wakes);
        host.active = true;
        sender.call("setStrength", 1);
        sender.call("broadcast", 1, "on");
        assertEquals(0, host.wakes);
        sender.call("setStrength", 2);
        sender.call("broadcast", 1, "on", "extra");
        assertEquals(1, host.wakes);
        standby.remove();
        sender.call("broadcast", 1, "on");
        assertEquals(1, host.wakes);
    }

    @Test void aFailingDiscoveryListenerDoesNotLeaveTheInstalledCardOffAir() throws Exception {
        var sender = new Station(WIRELESS_1, 1);
        var card = graph.addNode(NETWORK);
        var received = new ArrayList<Signal>();
        var pc = graph.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("component_added")) throw new IllegalStateException("listener failed");
            received.add(Signal.snapshot(name, args));
            return true;
        });
        pc.connect(card);
        assertThrows(IllegalStateException.class, () -> Modem.attach(card, WIRELESS_1, air, new Position(2, 2, -1)));
        pc.invoke(card.address(), "open", 42);
        sender.call("broadcast", 42);
        assertEquals(1, received.size());
    }

    @Test void movingARadioBetweenComputersReleasesThePreviousOwnersPorts() throws Exception {
        var sender = new Station(WIRELESS_2, 0);
        var receiver = new Station(WIRELESS_1, 1);
        receiver.computer.disconnect(receiver.card);
        var next = graph.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("modem_message")) fail("Delivered on a previous owner's port");
            return true;
        });
        next.connect(receiver.card);
        sender.call("broadcast", 42);
        assertEquals(false, next.invoke(receiver.card.address(), "isOpen", 42)[0]);
        assertEquals(true, next.invoke(receiver.card.address(), "open", 5)[0]);
    }

    @Test void diagonalObstaclesBlockBothDirectionsAndHeightContributesToDistance() throws Exception {
        var blocked = new java.util.concurrent.atomic.AtomicBoolean(true);
        var world = new WirelessNetwork((x,y,z) -> {
            assertEquals(x, y);
            assertEquals(y, z);
            return blocked.get() && x == -1 ? -1 : 0;
        });
        var radio = graph.addNode(NETWORK);
        var other = graph.addNode(NETWORK);
        var messages = new ArrayList<Signal>();
        var pc = graph.addComputer(UUID.randomUUID(), (name, args) -> {
            if (name.equals("modem_message")) messages.add(Signal.snapshot(name, args));
            return true;
        });
        Modem.attach(radio, WIRELESS_1, world, new Position(-3, -3, -3));
        Modem.attach(other, WIRELESS_1, world, new Position(2, 2, 2));
        pc.connect(radio);
        pc.connect(other);
        for (var node : java.util.List.of(radio, other)) pc.invoke(node.address(), "open", 1);
        pc.invoke(radio.address(), "broadcast", 1);
        pc.invoke(other.address(), "broadcast", 1);
        assertTrue(messages.isEmpty());
        blocked.set(false);
        pc.invoke(radio.address(), "send", other.address().toString(), 1, "hello");
        assertEquals(1, messages.size());
        assertEquals(Math.sqrt(75), messages.getFirst().arguments().checkDouble(3));
    }

    private static final class Traffic implements Modem.Host {
        int count;
        Traffic(Modem modem) { modem.configure(modem.settings(), this); }
        @Override public void activity() { count++; }
        @Override public void wake() {}
    }

    @Test void trafficCountsAcceptedPacketsOnceAcrossRoutesAndIgnoresClosedPorts() throws Exception {
        var a = new Station(WIRELESS_2, 0);
        var b = new Station(WIRELESS_2, 1);
        var left = new Traffic((Modem) a.computer.device(a.card.address()));
        var right = new Traffic((Modem) b.computer.device(b.card.address()));
        a.card.connect(b.card);
        a.call("broadcast", 42);
        assertEquals(1, left.count);
        assertEquals(1, right.count);
        b.call("setWakeMessage", "boot");
        a.call("send", b.card.address().toString(), 43, "other");
        assertEquals(2, left.count);
        assertEquals(1, right.count);
        a.card.disconnect(b.card);
        b.call("send", a.card.address().toString(), 42);
        assertEquals(3, left.count);
        assertEquals(2, right.count);
    }

    @Test void linkedTrafficCountsOnlyParticipatingCards() throws Exception {
        var links = new li.cil.oc.core.device.TunnelNetwork();
        var channel = UUID.randomUUID();
        var card = graph.addNode(NETWORK);
        var sender = new Traffic(links.attach(card, channel));
        var receiver = new Traffic(links.attach(graph.addNode(NETWORK), channel));
        var other = new Traffic(links.attach(graph.addNode(NETWORK), UUID.randomUUID()));
        var pc = graph.addComputer(UUID.randomUUID(), (name, args) -> true);
        pc.connect(card);
        pc.invoke(card.address(), "send", "ping");
        assertEquals(1, sender.count);
        assertEquals(1, receiver.count);
        assertEquals(0, other.count);
    }

    @Test void hybridDeliversOnceAndSurvivesRouteChanges() throws Exception {
        var a = new Station(WIRELESS_2, -200);
        var b = new Station(WIRELESS_2, 200);
        var c = new Station(WIRELESS_2, 201);
        assertEquals(true, a.call("isWired"));
        assertEquals(true, a.call("isWireless"));
        assertEquals(400.0, a.call("getStrength"));
        assertEquals(true, a.call("open", 43));
        a.card.connect(b.card);
        a.call("broadcast", 42);
        assertEquals(1, b.messages.size());
        assertEquals(0, b.messages.getFirst().arguments().checkDouble(3));
        a.card.disconnect(b.card);
        a.call("broadcast", 42);
        assertEquals(2, b.messages.size());
        assertEquals(400, b.messages.getLast().arguments().checkDouble(3));
        assertTrue(c.messages.isEmpty());
        a.card.connect(c.card);
        a.call("setStrength", 0);
        a.call("broadcast", 42);
        assertEquals(1, c.messages.size());
        b.card.remove();
        a.call("setStrength", 400);
        a.call("broadcast", 42);
        assertEquals(2, b.messages.size());
    }

    @Test void radioOnlyChargesValidTransmissionsAndNeverPartiallySends() throws Exception {
        var runtime = ComputerRuntime.builder(new ComputerRuntimeTest.Host())
                .architecture("test", c -> () -> new ExecutionResult.Sleep(1)).build();
        var receiver = new Station(WIRELESS_2, 1);
        try (var machine = runtime.createMachine("test", UUID.randomUUID())) {
            var card = runtime.network().addNode(NETWORK);
            var traffic = new Traffic(Modem.attach(card, WIRELESS_2, air, new Position(0, 2, -1)));
            var pc = machine.node();
            pc.connect(card);
            machine.power().configure(100, 20, false);
            assertThrows(IllegalArgumentException.class, () -> pc.invoke(card.address(), "broadcast", 42, new byte[8193]));
            assertEquals(20, machine.energy());
            pc.invoke(card.address(), "broadcast", 42);
            assertEquals(0, machine.energy());
            assertEquals(1, receiver.messages.size());
            assertArrayEquals(new Object[]{null, "not enough energy"},
                    pc.invoke(card.address(), "send", receiver.card.address().toString(), 42));
            assertEquals(1, receiver.messages.size());
            assertEquals(1, traffic.count);
            machine.power().charge(1);
            pc.invoke(card.address(), "setStrength", 10);
            pc.invoke(card.address(), "broadcast", 40);
            assertEquals(0.5, machine.energy());
        }
    }
}
