package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.network.ComponentNetwork;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.UUID;

/** Host-thread lifecycle. Only signal delivery may run concurrently. */
public final class Machine implements CallContext, AutoCloseable {
    public enum State { STOPPED, RUNNING, SLEEPING, CRASHED, CLOSED }

    private final RuntimeHost host;
    private final String name;
    private final Architecture.Factory factory;
    private final ComponentNetwork.Node node;
    private final ComputerConfig config;
    private final MachineHardware hardware;
    private final LinkedHashSet<Consumer<CallContext>> cleanups = new LinkedHashSet<>();
    private volatile ExecutionContext context;
    private Architecture engine;
    private ExecutionResult.HostCall pending;
    private int delay;
    private State state = State.STOPPED;
    private Exception lastError;
    private boolean busy;

    Machine(RuntimeHost host, String name, Architecture.Factory factory, ComponentNetwork network,
            UUID computer, ComputerConfig config, MachineHardware hardware) {
        this.host = host;
        this.name = name;
        this.factory = factory;
        this.config = config;
        this.hardware = hardware;
        node = network.addComputer(computer, this);
    }

    public ComponentNetwork.Node node() { return node; }
    public State state() { return state; }
    public Exception lastError() { return lastError; }

    @Override
    public Object device(UUID address) {
        return state == State.CLOSED ? null : node.device(address);
    }

    @Override
    public boolean signal(String name, Object... args) {
        var current = context;
        return current != null && current.signal(name, args);
    }

    @Override
    public void onShutdown(Consumer<CallContext> cleanup) {
        if (context == null) throw new IllegalStateException("Machine stopped");
        cleanups.add(Objects.requireNonNull(cleanup));
    }

    private void checkComponents() {
        // Our computer node is not a component. Four filesystems consume one slot.
        int quarters = 0;
        for (var entry : node.components().entrySet()) {
            if (!entry.getKey().equals(node.address())) quarters += entry.getValue().equals("filesystem") ? 1 : 4;
            if (quarters / 4 > hardware.cpu().maxComponents) throw new IllegalStateException("too many components");
        }
    }

    public boolean start() {
        if (busy || engine != null || state == State.CLOSED) return false;
        busy = true;
        lastError = null;
        context = new ExecutionContext(host, node.address(), name, null, node, config, hardware);
        try {
            if (hardware.cpu() == MachineHardware.Cpu.NONE) throw new IllegalStateException("no CPU");
            checkComponents();
            if (hardware.memory().isEmpty()) throw new IllegalStateException("no RAM");
            engine = Objects.requireNonNull(factory.open(context), "Architecture factory returned null");
            state = State.RUNNING;
            return true;
        } catch (Exception failure) {
            finish(failure);
            return false;
        } finally {
            busy = false;
        }
    }

    /** Advance at most one engine slice or one deferred host call. */
    public void tick() {
        if (busy || engine == null) return;

        boolean reboot = false;
        busy = true;
        try {
            checkComponents();
            context.advanceClock();
            if (state == State.SLEEPING && --delay > 0 && !context.hasSignals()) return;
            state = State.RUNNING;
            context.beginTick(pending != null);
            if (pending != null) {
                var call = pending;
                pending = null;
                call.run();
                context.beginTick(false);
                return;
            }
            switch (engine.resume()) {
                case ExecutionResult.Sleep(int ticks) -> {
                    delay = ticks;
                    if (delay > 0) state = State.SLEEPING;
                }
                case ExecutionResult.HostCall call -> pending = call;
                case ExecutionResult.Shutdown(boolean restart) -> {
                    finish(null);
                    reboot = restart && lastError == null;
                }
            }
        } catch (Exception failure) {
            finish(failure);
        } finally {
            busy = false;
        }
        if (reboot) start();
    }

    public void stop() {
        if (busy) throw new IllegalStateException("Cannot stop during execution");
        if (engine == null) return;
        busy = true;
        try {
            finish(null);
        } finally {
            busy = false;
        }
    }

    private void finish(Exception failure) {
        try {
            if (engine != null) engine.close();
        } catch (Exception cleanup) {
            if (failure == null) failure = cleanup;
            else if (failure != cleanup) failure.addSuppressed(cleanup);
        } finally {
            context.close();
            context = null;
            engine = null;
            pending = null;
        }
        for (var action : cleanups) {
            try {
                action.accept(this);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else if (failure != cleanup) failure.addSuppressed(cleanup);
            }
        }
        cleanups.clear();
        lastError = failure;
        state = failure == null ? State.STOPPED : State.CRASHED;
    }

    @Override
    public void close() {
        if (state == State.CLOSED) return;
        stop();
        state = State.CLOSED;
        node.remove();
    }
}
