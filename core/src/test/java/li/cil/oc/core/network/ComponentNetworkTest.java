package li.cil.oc.core.network;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static li.cil.oc.core.network.Visibility.*;
import static org.junit.jupiter.api.Assertions.*;

class ComponentNetworkTest {
    private static final UUID COMPUTER = new UUID(0, 1);
    private static final UUID DEVICE = new UUID(0, 2);
    private static final ComponentType<AtomicInteger> TYPE = new ComponentType<>("counter", Map.of(
            "increment", new Callback<>("", (state, caller, args) ->
                    new Object[]{state.addAndGet(args.checkInteger(0))})));

    private final ComponentNetwork network = new ComponentNetwork();
    private final List<List<Object>> events = new ArrayList<>();
    private final ComponentNetwork.Node computer = network.addComputer(COMPUTER,
            (name, args) -> events.add(List.of(name, args[0], args[1])));
    private final AtomicInteger state = new AtomicInteger();
    private final ComponentNetwork.Node device = network.addNode(DEVICE, NETWORK);

    @Test
    void rejectsDuplicateAddressesSelfLinksAndForeignOrRemovedNodes() {
        var cable = network.addNode(NONE);
        assertNotEquals(DEVICE, cable.address());
        assertNotEquals(cable.address(), network.addNode(NONE).address());
        assertThrows(IllegalArgumentException.class, () -> network.addNode(DEVICE, NETWORK));
        assertThrows(IllegalArgumentException.class, () -> computer.connect(computer));
        var foreign = new ComponentNetwork().addNode(DEVICE, NETWORK);
        assertThrows(IllegalArgumentException.class, () -> computer.connect(foreign));
        assertTrue(computer.connect(device));
        assertThrows(IllegalArgumentException.class, () -> computer.disconnect(foreign));
        assertTrue(computer.canReach(DEVICE));
        device.remove();
        assertFalse(computer.canReach(DEVICE));
        var replacement = network.addNode(DEVICE, NETWORK);
        assertThrows(IllegalStateException.class, () -> device.connect(computer));
        assertTrue(computer.connect(replacement));
        assertThrows(IllegalStateException.class, device::remove);
        assertTrue(computer.canReach(DEVICE));
    }

    @Test
    void onlyDirectlyConnectedVisibleDevicesAreNeighborsEvenWithAnotherCablePath() {
        var panel = network.addNode(NETWORK);
        var cable = network.addNode(NONE);
        panel.connect(cable);
        cable.connect(device);
        device.attach(new Component<>(TYPE, state), NETWORK);
        assertTrue(panel.canReach(DEVICE));
        assertTrue(panel.neighbors(AtomicInteger.class).isEmpty());
        panel.connect(device);
        assertEquals(List.of(state), panel.neighbors(AtomicInteger.class));
        device.setVisibility(NONE);
        assertTrue(panel.neighbors(AtomicInteger.class).isEmpty());
        device.setVisibility(NEIGHBORS);
        assertEquals(List.of(state), panel.neighbors(AtomicInteger.class));
        panel.disconnect(device);
        assertTrue(panel.canReach(DEVICE));
        assertTrue(panel.neighbors(AtomicInteger.class).isEmpty());
    }

    @Test
    void reachabilityIsDirectionalAndCablesRelayWithoutBeingAddressable() {
        var cable = network.addNode(NONE);
        var local = network.addNode(NEIGHBORS);
        computer.connect(cable);
        cable.connect(local);
        assertFalse(computer.canReach(cable.address()));
        assertFalse(computer.canReach(local.address()));
        assertTrue(local.canReach(COMPUTER));
        assertTrue(computer.connect(local));
        assertFalse(local.connect(computer));
        assertTrue(computer.canReach(local.address()));
        assertTrue(local.disconnect(computer));
        assertFalse(computer.disconnect(local));
        assertFalse(computer.canReach(local.address()));
        assertTrue(computer.components().isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    void checksVisibilityAtDiscoveryAndAgainAtInvocation() throws Exception {
        var cable = network.addNode(NONE);
        device.attach(new Component<>(TYPE, state), NEIGHBORS);
        computer.connect(cable);
        cable.connect(device);
        assertTrue(computer.canReach(DEVICE));
        assertTrue(computer.components().isEmpty());
        assertThrows(NoSuchElementException.class, () -> computer.type(DEVICE));
        assertThrows(NoSuchElementException.class, () -> computer.invoke(DEVICE, "increment", 100));

        computer.connect(device);
        assertSame(TYPE, computer.type(DEVICE));
        assertEquals(Map.of(DEVICE, "counter"), computer.components());
        assertThrows(UnsupportedOperationException.class, () -> computer.components().clear());
        assertArrayEquals(new Object[]{3}, computer.invoke(DEVICE, "increment", 3));
        assertThrows(NoSuchMethodException.class, () -> computer.invoke(DEVICE, "unknown"));
        computer.disconnect(device);
        assertTrue(computer.canReach(DEVICE));
        assertThrows(NoSuchElementException.class, () -> computer.invoke(DEVICE, "increment", 7));
        assertEquals(3, state.get());
        assertEquals(List.of(added(DEVICE), removed(DEVICE)), events);
    }

    @Test
    void visibilityCannotExceedReachabilityOrReplaceAnAttachedDevice() {
        var local = network.addNode(NEIGHBORS);
        computer.connect(local);
        var counter = new Component<>(TYPE, state);
        assertThrows(IllegalArgumentException.class, () -> local.attach(counter, NETWORK));
        assertThrows(NullPointerException.class, () -> local.attach(counter, null));
        assertTrue(events.isEmpty());
        local.attach(counter, NEIGHBORS);
        assertThrows(IllegalStateException.class, () -> local.attach(counter, NONE));
        assertEquals(Map.of(local.address(), "counter"), computer.components());
        assertEquals(List.of(added(local.address())), events);
    }

    @Test
    void redundantPathsProduceNoSpuriousSignalsAndRemovingABridgeSplitsTheGraph() {
        var a = network.addNode(NONE);
        var b = network.addNode(NONE);
        device.attach(new Component<>(TYPE, state), NETWORK);
        computer.connect(a);
        a.connect(device);
        computer.connect(b);
        device.connect(b);
        assertFalse(device.connect(b));
        device.disconnect(a);
        assertFalse(a.disconnect(device));
        assertEquals(Map.of(DEVICE, "counter"), computer.components());
        assertEquals(List.of(added(DEVICE)), events);

        b.remove();
        assertTrue(computer.components().isEmpty());
        assertFalse(computer.canReach(DEVICE));
        a.connect(device);
        device.remove();
        assertEquals(List.of(added(DEVICE), removed(DEVICE), added(DEVICE), removed(DEVICE)), events);
        assertTrue(computer.components().isEmpty());
    }

    @Test
    void batchPublishesOnlyTheSettledTopologyEvenOnFailure() {
        computer.connect(device);
        device.attach(new Component<>(TYPE, state), NETWORK);
        var neighbor = network.addNode(NETWORK);
        neighbor.attach(new Component<>(TYPE, new AtomicInteger()), NONE);
        device.connect(neighbor);
        var before = computer.components();
        events.clear();
        network.batch(() -> {
            device.setVisibility(NONE);
            network.batch(() -> neighbor.setVisibility(NETWORK));
            assertSame(before, computer.components());
            neighbor.remove();
            device.setVisibility(NETWORK);
        });
        assertSame(state, computer.device(DEVICE));
        assertTrue(events.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> network.batch(() -> {
            device.setVisibility(NONE);
            computer.connect(computer);
        }));
        assertEquals(List.of(removed(DEVICE)), events);
        assertNull(computer.device(DEVICE));
        device.setVisibility(NETWORK);
        assertEquals(List.of(removed(DEVICE), added(DEVICE)), events);
    }

    @Test
    void hidingALeafBeforeCuttingItsLastLinkStillRefreshesTheComputer() {
        computer.connect(device);
        device.attach(new Component<>(TYPE, state), NETWORK);
        events.clear();
        network.batch(() -> {
            device.setVisibility(NONE);
            computer.disconnect(device);
        });
        assertEquals(List.of(removed(DEVICE)), events);
        assertNull(computer.device(DEVICE));

        device.setVisibility(NETWORK);
        computer.connect(device);
        events.clear();
        network.batch(() -> {
            device.setVisibility(NONE);
            device.remove();
        });
        assertEquals(List.of(removed(DEVICE)), events);
        assertTrue(computer.components().isEmpty());
    }

    @Test
    void visibilityChangesAffectOnlyComputersThatGainOrLoseAccess() {
        var remoteEvents = new ArrayList<List<Object>>();
        var remote = network.addComputer(UUID.randomUUID(),
                (name, args) -> remoteEvents.add(List.of(name, args[0], args[1])));
        remote.connect(computer);
        computer.connect(device);
        device.attach(new Component<>(TYPE, state), NONE);
        assertTrue(remote.canReach(DEVICE));
        assertTrue(remote.components().isEmpty());
        device.setVisibility(NEIGHBORS);
        var localView = computer.components();
        assertEquals(Map.of(DEVICE, "counter"), localView);
        assertTrue(remote.components().isEmpty());
        device.setVisibility(NETWORK);
        device.setVisibility(NETWORK);
        assertEquals(localView, remote.components());
        device.setVisibility(NEIGHBORS);
        assertThrows(NoSuchElementException.class, () -> remote.invoke(DEVICE, "increment", 10));
        device.setVisibility(NONE);
        assertTrue(computer.components().isEmpty());
        assertEquals(Map.of(DEVICE, "counter"), localView);
        assertEquals(List.of(added(DEVICE), removed(DEVICE)), events);
        assertEquals(events, remoteEvents);
    }

    @Test
    void invalidVisibilityChangesLeaveDiscoveryAndEventsIntact() {
        assertThrows(IllegalStateException.class, () -> device.setVisibility(NETWORK));
        var local = network.addNode(NEIGHBORS);
        local.attach(new Component<>(TYPE, state), NEIGHBORS);
        computer.connect(local);
        assertThrows(IllegalArgumentException.class, () -> local.setVisibility(NETWORK));
        assertThrows(NullPointerException.class, () -> local.setVisibility(null));
        assertSame(TYPE, computer.type(local.address()));
        assertEquals(List.of(added(local.address())), events);
    }

    @Test
    void computerCanAccessItsOwnInternalComponentButOthersCannot() throws Exception {
        computer.attach(new Component<>(TYPE, state), NONE);
        var other = network.addComputer(UUID.randomUUID(), (name, args) -> false);
        other.connect(computer);
        assertArrayEquals(new Object[]{1}, computer.invoke(COMPUTER, "increment", 1));
        assertTrue(other.components().isEmpty());
        assertThrows(NoSuchElementException.class, () -> other.type(COMPUTER));
    }

    @Test
    void failedReceiverCannotBlockAnotherComputerOrDelaySignalsUntilTheNextEdit() {
        var failure = new IllegalStateException("receiver failed");
        var broken = network.addComputer(UUID.randomUUID(), (name, args) -> {
            assertTrue(computer.components().containsKey(DEVICE));
            throw failure;
        });
        device.connect(broken);
        device.connect(computer);
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
                device.attach(new Component<>(TYPE, state), NETWORK)));
        assertEquals(List.of(added(DEVICE)), events);
        assertSame(TYPE, broken.type(DEVICE));
        broken.remove();
        assertEquals(List.of(added(DEVICE)), events);
    }

    @Test
    void callbackEditsQueueSignalsWithoutRecursiveDelivery() {
        var calls = new ArrayList<String>();
        var listener = network.addComputer(UUID.randomUUID(), (name, args) -> {
            calls.add(name);
            if (name.equals("component_added")) {
                device.setVisibility(NONE);
                calls.add("hidden");
            }
            return true;
        });
        listener.connect(device);
        computer.connect(device);
        device.attach(new Component<>(TYPE, state), NETWORK);
        assertEquals(List.of("component_added", "hidden", "component_removed"), calls);
        assertEquals(List.of(added(DEVICE), removed(DEVICE)), events);
        assertTrue(computer.components().isEmpty());
        assertTrue(listener.components().isEmpty());
    }

    @Test
    void replacingAComputerDuringDeliveryCancelsItsPendingSignals() {
        var remover = network.addComputer(UUID.randomUUID(), (name, args) -> {
            computer.remove();
            network.addComputer(COMPUTER, (event, values) -> fail("Stale event sent to replacement"));
            return true;
        });
        device.connect(remover);
        device.connect(computer);
        device.attach(new Component<>(TYPE, state), NETWORK);
        assertTrue(events.isEmpty());
        assertThrows(IllegalStateException.class, computer::components);
    }

    @Test
    void joiningAndCuttingTwoPopulatedNetworksPreservesLocalDevices() {
        var other = network.addComputer(UUID.randomUUID(), (name, args) -> true);
        var local = network.addNode(NETWORK);
        local.attach(new Component<>(TYPE, new AtomicInteger()), NETWORK);
        device.attach(new Component<>(TYPE, state), NETWORK);
        computer.connect(local);
        other.connect(device);
        events.clear();
        local.connect(device);
        assertEquals(Map.of(DEVICE, "counter", local.address(), "counter"), computer.components());
        assertEquals(computer.components(), other.components());
        local.disconnect(device);
        assertEquals(Map.of(local.address(), "counter"), computer.components());
        assertEquals(Map.of(DEVICE, "counter"), other.components());
        assertEquals(List.of(added(DEVICE), removed(DEVICE)), events);
    }

    @Test
    void longCableRunsCanBeBuiltAndCutWithoutRecursion() {
        var tail = computer;
        for (int i = 0; i < 4096; i++) {
            var cable = network.addNode(NONE);
            tail.connect(cable);
            tail = cable;
        }
        tail.connect(device);
        device.attach(new Component<>(TYPE, state), NETWORK);
        assertSame(TYPE, computer.type(DEVICE));
        tail.remove();
        assertEquals(List.of(added(DEVICE), removed(DEVICE)), events);
    }

    private static List<Object> added(UUID id) {
        return List.of("component_added", id.toString(), "counter");
    }

    private static List<Object> removed(UUID id) {
        return List.of("component_removed", id.toString(), "counter");
    }

    @Test
    void deviceEventsAndHostAccessFollowTheLiveComputerView() {
        var cable = network.addNode(NONE);
        computer.connect(cable);
        cable.connect(device);
        assertThrows(IllegalStateException.class, () -> device.emit("hidden", 1));
        device.attach(new Component<>(TYPE, state), NEIGHBORS);
        device.emit("hidden", 2);
        assertNull(computer.device(DEVICE));
        assertTrue(events.isEmpty());
        computer.connect(device);
        assertSame(state, computer.device(DEVICE));
        events.clear();
        device.emit("key_down", 65, 42);
        assertEquals(List.of(List.of("key_down", DEVICE.toString(), 65)), events);
        computer.disconnect(device);
        events.clear();
        device.emit("hidden", 3);
        assertNull(computer.device(DEVICE));
        assertTrue(events.isEmpty());
        device.remove();
        assertThrows(IllegalStateException.class, () -> device.emit("stale", 1));
    }
}
