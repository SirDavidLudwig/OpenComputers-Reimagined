package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Services bound to one computer and architecture. */
public final class ExecutionContext implements CallContext {
    private final RuntimeHost host;
    private final UUID computer;
    private final String architecture;
    private final CallContext caller;

    private final ArrayDeque<Signal> signals = new ArrayDeque<>();
    private final ComponentNetwork.Node node;
    private final ComputerConfig config;
    private final MachineHardware hardware;
    private final double callBudget;
    private boolean closed;
    private boolean hostCall;
    private double budget;
    private long uptimeTicks;

    ExecutionContext(RuntimeHost host, UUID computer, String architecture, CallContext caller) {
        this(host, computer, architecture, Objects.requireNonNull(caller), null, ComputerConfig.DEFAULT, MachineHardware.DEFAULT);
    }

    ExecutionContext(RuntimeHost host, UUID computer, String architecture, CallContext caller,
                     ComponentNetwork.Node node, ComputerConfig config, MachineHardware hardware) {
        this.node = node;
        this.config = config;
        this.hardware = hardware;
        callBudget = hardware.callBudget();
        this.host = host;
        this.computer = Objects.requireNonNull(computer);
        this.architecture = architecture;
        this.caller = caller;
    }

    public ComputerConfig config() { return config; }
    public MachineHardware hardware() { return hardware; }
    public UUID address() { return computer; }
    public long uptimeTicks() { return uptimeTicks; }

    void advanceClock() { uptimeTicks++; }

    public long worldTime() {
        checkOpen();
        return host.worldTime();
    }

    public Optional<byte[]> load() throws IOException {
        checkOpen();
        return host.load(computer, architecture).map(byte[]::clone);
    }

    public void save(byte[] data) throws IOException {
        checkOpen();
        host.save(computer, architecture, data.clone());
    }

    private void checkOpen() {
        if (closed) throw new IllegalStateException("Execution context closed");
    }

    synchronized void close() {
        closed = true;
        signals.clear();
    }

    void beginTick(boolean hostCall) {
        this.hostCall = hostCall;
        budget = callBudget;
    }

    private ComponentNetwork.Node network() {
        checkOpen();
        if (node == null) throw new IllegalStateException("Requires a managed machine");
        return node;
    }

    public Map<UUID, String> components() {
        return network().components();
    }

    public ComponentType<?> type(UUID address) {
        return network().type(address);
    }

    /** Null means defer to a HostCall. A completed call always returns an array. */
    public Object[] tryInvoke(UUID address, String method, Object... args) throws Exception {
        var callback = type(address).methods().get(method);
        if (callback == null) throw new NoSuchMethodException(method);
        if (!hostCall) {
            if (!callback.direct()) return null;
            double cost = 1.0 / callback.directLimit();
            if (cost > budget + 1e-12) return null;
            budget -= cost;
        }
        return node.invoke(address, method, args);
    }

    private synchronized boolean enqueue(String name, Object[] args) {
        return !closed && signals.size() < config.maxSignalQueueSize() && signals.offer(Signal.snapshot(name, args));
    }

    synchronized boolean hasSignals() {
        return !signals.isEmpty();
    }

    /** Returns null when no events are pending. */
    public synchronized Signal pollSignal() {
        return signals.poll();
    }

    @Override
    public boolean signal(String name, Object... args) {
        return caller == null ? enqueue(name, args) : caller.signal(name, args);
    }
}
