package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentRegistry;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.Visibility;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ComputerRuntimeTest {
    private static final UUID COMPUTER = new UUID(0, 1);
    private static final CallContext CALLER = (name, args) -> false;

    private static class Host implements RuntimeHost {
        private record Key(UUID computer, String architecture) {}
        final Map<Key, byte[]> states = new HashMap<>();
        long tick;

        @Override
        public long worldTime() {
            return tick;
        }

        @Override
        public Optional<byte[]> load(UUID computer, String architecture) throws IOException {
            return Optional.ofNullable(states.get(new Key(computer, architecture)));
        }

        @Override
        public void save(UUID computer, String architecture, byte[] data) throws IOException {
            states.put(new Key(computer, architecture), data);
        }
    }

    @Test
    void assemblesIndependentHostsWithoutSharedConfigurationOrRegistrations() throws Exception {
        var sensor = new ComponentType<Integer>("sensor", Map.of(
                "read", new Callback<>("", (value, caller, args) -> new Object[]{value})));
        var components = ComponentRegistry.builder().register(sensor, () -> 42).build();
        var first = ComputerRuntime.builder(new Host())
                .config(new ComputerConfig(2))
                .components(components)
                .architecture("test", context -> () -> new ExecutionResult.Sleep(1))
                .build();
        var second = ComputerRuntime.builder(new Host()).build();

        assertEquals(2, first.config().workerThreads());
        assertArrayEquals(new Object[]{42}, first.components().create("sensor").invoke("read", CALLER));
        assertEquals(ComputerConfig.DEFAULT, second.config());
        assertTrue(second.components().ids().isEmpty());
        assertTrue(second.architectures().isEmpty());
        assertThrows(NoSuchElementException.class, () -> second.openArchitecture("test", COMPUTER, CALLER));
    }

    @Test
    void runtimesHaveSeparateNetworksEvenWhenTheyRestoreTheSameAddresses() throws Exception {
        var type = new ComponentType<Integer>("sensor", Map.of(
                "read", new Callback<>("", (value, caller, args) -> new Object[]{value})));
        var registry = ComponentRegistry.builder().register(type, () -> 42).build();
        var first = ComputerRuntime.builder(new Host()).components(registry).build();
        var second = ComputerRuntime.builder(new Host()).build();
        var local = first.network().addComputer(COMPUTER, CALLER);
        var remote = second.network().addComputer(COMPUTER, CALLER);
        var device = first.network().addNode(Visibility.NETWORK);
        device.attach(first.components().create("sensor"), Visibility.NETWORK);
        local.connect(device);
        assertArrayEquals(new Object[]{42}, local.invoke(device.address(), "read"));
        assertThrows(IllegalArgumentException.class, () -> remote.connect(device));
        assertTrue(remote.components().isEmpty());
        assertThrows(NoSuchElementException.class, () -> remote.invoke(device.address(), "read"));
    }

    @Test
    void snapshotsArchitecturesInRegistrationOrderAndRejectsDuplicateNames() throws Exception {
        var builder = ComputerRuntime.builder(new Host());
        Architecture.Factory factory = context -> () -> new ExecutionResult.Shutdown(false);
        builder.architecture("Z", factory).architecture("A", factory);
        assertThrows(IllegalArgumentException.class, () -> builder.architecture(" ", factory));
        assertThrows(IllegalArgumentException.class, () ->
                builder.architecture("Z", context -> () -> new ExecutionResult.Shutdown(true)));
        var runtime = builder.build();
        builder.architecture("B", factory);

        assertEquals(List.of("Z", "A"), List.copyOf(runtime.architectures()));
        assertThrows(UnsupportedOperationException.class, () -> runtime.architectures().clear());
        assertThrows(NoSuchElementException.class, () -> runtime.openArchitecture("B", COMPUTER, CALLER));
        try (var engine = runtime.openArchitecture("Z", COMPUTER, CALLER)) {
            assertEquals(new ExecutionResult.Shutdown(false), engine.resume());
        }
    }

    @Test
    void createsEnginesLazilyAndBindsEachToItsCallerAndLiveClock() throws Exception {
        var host = new Host();
        var opened = new AtomicInteger();
        var closed = new AtomicInteger();
        var runtime = ComputerRuntime.builder(host).architecture("probe", context -> {
            opened.incrementAndGet();
            return new Architecture() {
                int steps;

                @Override
                public ExecutionResult resume() {
                    context.signal("tick", context.worldTime());
                    return new ExecutionResult.Sleep(++steps);
                }

                @Override
                public void close() {
                    closed.incrementAndGet();
                }
            };
        }).build();
        assertEquals(0, opened.get());
        var events = new ArrayList<List<Object>>();
        CallContext listener = (name, args) -> events.add(List.of(name, args[0]));
        try (var first = runtime.openArchitecture("probe", COMPUTER, listener);
             var second = runtime.openArchitecture("probe", new UUID(0, 2), CALLER)) {
            assertEquals(new ExecutionResult.Sleep(1), first.resume());
            host.tick = 42;
            assertEquals(new ExecutionResult.Sleep(1), second.resume());
            assertEquals(new ExecutionResult.Sleep(2), first.resume());
        }
        assertEquals(List.of(List.of("tick", 0L), List.of("tick", 42L)), events);
        assertEquals(2, opened.get());
        assertEquals(2, closed.get());
    }

    @Test
    void defersDeviceAccessUntilTheHostRunsTheRequest() throws Exception {
        var probe = new ComponentType<AtomicInteger>("probe", Map.of(
                "read", new Callback<>("", (sensor, caller, args) -> new Object[]{sensor.incrementAndGet()})));
        var registry = ComponentRegistry.builder().register(probe, AtomicInteger::new).build();
        var installed = registry.create("probe");
        var runtime = ComputerRuntime.builder(new Host()).components(registry)
                .architecture("probe", context -> {
                    ExecutionResult.HostCall read = () -> context.signal("reading", installed.invoke("read", context));
                    return () -> read;
                })
                .build();
        var readings = new ArrayList<Object>();
        try (var engine = runtime.openArchitecture("probe", COMPUTER, (name, args) -> readings.add(args[0]))) {
            var request = assertInstanceOf(ExecutionResult.HostCall.class, engine.resume());
            assertTrue(readings.isEmpty());
            request.run();
            assertEquals(List.of(1), readings);
        }
    }

    @Test
    void rejectsInvalidBindingsBeforeOpeningAnEngine() {
        var calls = new AtomicInteger();
        var runtime = ComputerRuntime.builder(new Host()).architecture("broken", context -> {
            calls.incrementAndGet();
            return null;
        }).build();
        assertThrows(NullPointerException.class, () -> runtime.openArchitecture("broken", null, CALLER));
        assertThrows(NullPointerException.class, () -> runtime.openArchitecture("broken", COMPUTER, null));
        assertEquals(0, calls.get());
        assertThrows(NullPointerException.class, () -> runtime.openArchitecture("broken", COMPUTER, CALLER));
        assertEquals(1, calls.get());
    }

    @Test
    void snapshotsSurviveReopeningAndStayScopedToHostComputerAndArchitecture() throws Exception {
        var host = new Host();
        var runtime = counters(host);
        assertEquals(1, advance(runtime, "first", COMPUTER));
        assertEquals(2, advance(counters(host), "first", COMPUTER));
        assertEquals(1, advance(runtime, "second", COMPUTER));
        assertEquals(1, advance(runtime, "first", new UUID(0, 2)));
        assertEquals(1, advance(counters(new Host()), "first", COMPUTER));
        assertEquals(3, advance(runtime, "first", COMPUTER));
    }

    private static ComputerRuntime counters(Host host) {
        Architecture.Factory counter = context -> {
            byte[] state = context.load().orElseGet(() -> new byte[1]);
            return () -> {
                state[0]++;
                context.save(state);
                int count = state[0];
                state[0] = 0; // The saved snapshot must outlive the engine's buffer.
                return new ExecutionResult.Sleep(count);
            };
        };
        return ComputerRuntime.builder(host).architecture("first", counter).architecture("second", counter).build();
    }

    private static int advance(ComputerRuntime runtime, String name, UUID computer) throws Exception {
        try (var engine = runtime.openArchitecture(name, computer, CALLER)) {
            return ((ExecutionResult.Sleep) engine.resume()).ticks();
        }
    }

    @Test
    void failedSaveCannotMutateThePreviouslyLoadedSnapshot() throws Exception {
        var failure = new IOException("out of space");
        var host = new Host() {
            boolean full;

            @Override
            public void save(UUID computer, String architecture, byte[] data) throws IOException {
                if (full) throw failure;
                super.save(computer, architecture, data);
            }
        };
        var runtime = counters(host);
        assertEquals(1, advance(runtime, "first", COMPUTER));
        host.full = true;
        assertSame(failure, assertThrows(IOException.class, () -> advance(runtime, "first", COMPUTER)));
        host.full = false;
        assertEquals(2, advance(runtime, "first", COMPUTER));
    }

    @Test
    void loadFailuresDoNotStartAFreshEngineOrOverwriteState() {
        var failure = new IOException("unreadable snapshot");
        var host = new Host() {
            @Override
            public Optional<byte[]> load(UUID computer, String architecture) throws IOException {
                throw failure;
            }
        };
        var runtime = counters(host);
        assertSame(failure, assertThrows(IOException.class, () -> advance(runtime, "first", COMPUTER)));
        assertTrue(host.states.isEmpty());
    }
}
