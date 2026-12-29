package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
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
    private MachineHardware hardware;
    private double callBudget;
    private final ExecutionBudget executionBudget;
    private record Completed(UUID address, String method, Object[] result) {}
    private Completed completed;
    private boolean closed;
    private volatile boolean hostCall;
    private boolean retryCall;
    private double budget;
    private volatile long uptimeTicks;
    private volatile Long sampledTime;
    private volatile int pauseTicks;
    private int signalLimit;
    private long queuedBytes;

    ExecutionContext(RuntimeHost host, UUID computer, String architecture, CallContext caller, ComputerConfig config) {
        this(host, computer, architecture, Objects.requireNonNull(caller), null, config, MachineHardware.DEFAULT);
    }

    ExecutionContext(RuntimeHost host, UUID computer, String architecture, CallContext caller,
                     ComponentNetwork.Node node, ComputerConfig config, MachineHardware hardware) {
        this.node = node;
        this.config = config;
        reconfigure(hardware);
        executionBudget = new ExecutionBudget(hardware, config);
        this.host = host;
        this.computer = Objects.requireNonNull(computer);
        this.architecture = architecture;
        this.caller = caller;
    }

    public ExecutionBudget budget() { return executionBudget; }
    @Override public double energy() { checkOpen(); return caller.energy(); }
    @Override public double maxEnergy() { checkOpen(); return caller.maxEnergy(); }
    @Override public boolean consumeEnergy(double amount) { checkOpen(); return caller.consumeEnergy(amount); }
    @Override public double callBudget() { return callBudget; }
    public ComputerConfig config() { return config; }
    synchronized void reconfigure(MachineHardware hardware) {
        if (queuedBytes > hardware.memoryBytes()) throw new IllegalStateException("not enough memory");
        this.hardware = hardware;
        signalLimit = hardware.memoryBytes();
        callBudget = hardware.callBudget();
        budget = Math.min(budget, callBudget);
    }

    public MachineHardware hardware() { return hardware; }
    public UUID address() { return computer; }
    public long uptimeTicks() { return uptimeTicks; }

    synchronized void advanceClock() {
        uptimeTicks++;
        if (pauseTicks > 0) pauseTicks--;
    }

    @Override
    public synchronized void pause(int ticks) {
        checkOpen();
        if (ticks < 1) throw new IllegalArgumentException("Pause must be positive");
        pauseTicks = Math.max(pauseTicks, ticks);
    }

    int pauseTicks() { return pauseTicks; }

    void sampleTime() { sampledTime = host.worldTime(); }

    public long worldTime() {
        checkOpen();
        return sampledTime == null ? host.worldTime() : sampledTime;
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
        queuedBytes = 0;
    }

    synchronized void beginTick(boolean hostCall) {
        this.hostCall = hostCall;
        retryCall = false;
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

    public Map<String, String> deviceInfo(UUID address) {
        return network().device(address) instanceof Component.DeviceInfo info ? info.deviceInfo() : Map.of();
    }

    public ComponentType<?> type(UUID address) {
        return network().type(address);
    }

    @Override public void retryNextTick() {
        if (!hostCall) throw new IllegalStateException("Only host calls may span ticks");
        retryCall = true;
    }

    boolean retryRequested() { return retryCall; }

    boolean hasCompletedCall() { return completed != null; }

    /** On null, yield a HostCall that repeats this request until the device returns a result. */
    public Object[] tryInvoke(UUID address, String method, Object... args) throws Exception {
        if (completed != null) {
            if (!hostCall) return null;
            if (!completed.address.equals(address) || !completed.method.equals(method))
                throw new IllegalStateException("Expected the deferred request");
            var result = completed.result;
            completed = null;
            return result;
        }
        if (computer.equals(address) && method.equals("beep")) {
            checkOpen();
            if (!hostCall) return null;
            var arguments = new Arguments(args);
            var sound = Beep.parse(arguments);
            host.beep(computer, sound);
            if (args.length != 1 || args[0] == null || args[0] instanceof Number)
                pause(Math.ceilDiv(sound.milliseconds(), 50));
            return new Object[0];
        }
        var callback = type(address).methods().get(method);
        if (callback == null) throw new NoSuchMethodException(method);
        if (!hostCall) {
            if (!callback.direct()) return null;
            double cost = 1.0 / callback.directLimit();
            if (node.device(address) instanceof Callback.DirectCost device) {
                cost = device.directCost(caller, method, new Arguments(args), cost);
                if (!Double.isFinite(cost) || cost < 0) throw new IllegalStateException("Invalid direct call cost");
            }
            synchronized (this) {
                if (cost > budget + 1e-12) return null;
                budget -= cost;
            }
        }
        var result = node.invoke(address, method, args);
        if (retryCall) return null;
        if (!hostCall && pauseTicks > 0) {
            // Use the ordinary host-call boundary without repeating a completed device operation.
            completed = new Completed(address, method, result);
            return null;
        }
        return result;
    }

    private synchronized boolean enqueue(String name, Object[] args) {
        if (closed || signals.size() >= config.maxSignalQueueSize()) return false;
        long size = Signal.sizeBytes(name, args);
        if (size > signalLimit - queuedBytes) return false;
        var signal = Signal.snapshot(name, args);
        queuedBytes += size;
        return signals.offer(signal);
    }

    synchronized java.util.List<Signal> queued() { return java.util.List.copyOf(signals); }

    synchronized void restore(long uptime, java.util.List<Signal> saved) {
        uptimeTicks = uptime;
        signals.clear();
        queuedBytes = 0;
        for (var signal : saved) {
            queuedBytes += signal.sizeBytes();
            if (queuedBytes > signalLimit) throw new IllegalArgumentException("Signal data exceeds RAM");
            signals.add(signal);
        }
    }

    public synchronized boolean hasSignals() {
        return !signals.isEmpty();
    }

    /** Returns null when no events are pending. */
    public synchronized Signal pollSignal() {
        var signal = signals.poll();
        if (signal != null) queuedBytes -= signal.sizeBytes();
        return signal;
    }

    @Override
    public boolean signal(String name, Object... args) {
        return node != null ? enqueue(name, args) : caller.signal(name, args);
    }
}
