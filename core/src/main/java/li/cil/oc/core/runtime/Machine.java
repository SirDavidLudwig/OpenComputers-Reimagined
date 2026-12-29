package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component.PowerConsumer;
import li.cil.oc.core.network.ComponentNetwork;

import li.cil.oc.core.device.DeviceImage;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Host-thread lifecycle. Only signal delivery may run concurrently. */
public final class Machine implements CallContext, AutoCloseable {
    public enum State { STOPPED, RUNNING, SLEEPING, CRASHED, CLOSED }

    private static final double DEFAULT_COST = 0.5;
    private static final double SLEEP_FACTOR = 0.1;
    private double runCost = DEFAULT_COST * PowerConsumer.INTERVAL_TICKS;
    private EnergyBuffer power = new EnergyBuffer();
    private boolean hostPower;

    private final RuntimeHost host;
    private final String name;
    private final Architecture.Factory factory;
    private final ComponentNetwork.Node node;
    private final ComputerConfig config;
    private MachineHardware hardware;
    private ComputerCase inventory;
    private final Set<Consumer<CallContext>> cleanups = Collections.synchronizedSet(new LinkedHashSet<>());
    private volatile ExecutionContext context;
    private Architecture engine;
    private ExecutionResult.HostCall pending;
    private int delay;
    private long gameTick;
    private State state = State.STOPPED;
    private Exception lastError;
    private boolean busy;
    private Executor workers, owner;
    private Runnable onUpdate;
    private CompletableFuture<ExecutionResult> execution;
    private boolean wakeRequested;
    private Object retry;
    private int deviceBills;
    private volatile boolean powerLost;
    // A single worker owns the devices. Each host samples these counters at its own rate.
    private volatile long driveAccesses, floppyAccesses;

    public long driveAccesses() { return driveAccesses; }
    public long floppyAccesses() { return floppyAccesses; }

    @Override public void diskAccess(boolean floppy) {
        if (floppy) floppyAccesses++;
        else driveAccesses++;
    }

    Machine(RuntimeHost host, String name, Architecture.Factory factory, ComponentNetwork network,
            UUID computer, ComputerConfig config, MachineHardware hardware) {
        this.host = host;
        this.name = name;
        this.factory = factory;
        this.config = config;
        this.hardware = hardware;
        node = network.addComputer(computer, this);
    }

    /** Replace internal hardware as one edit. External screens and network cables remain connected. */
    public void install(ComputerCase next) {
        if (busy) throw new IllegalStateException("Machine executing");
        awaitExecution();
        if (state == State.CLOSED || engine != null && (inventory == null || inventory.tier() != next.tier() || inventory.server() != next.server()))
            throw new IllegalStateException("Power off before changing cases");
        var old = hardware;
        busy = true;
        try {
            var previous = inventory == null ? java.util.List.<ComponentNetwork.Node>of() : inventory.nodes();
            node.replaceParts(previous, next.nodes(), () -> {
                inventory = next;
                hardware = next.hardware();
                if (engine == null) {
                    state = State.STOPPED;
                    lastError = null;
                }
            });
        } finally {
            // Discovery listeners can fail after the new topology is committed.
            if (engine != null && inventory == next) reconfigure(old);
            busy = false;
        }
    }

    private void reconfigure(MachineHardware old) {
        if (old.cpu() != hardware.cpu()) {
            finish(null);
            return;
        }
        try {
            checkComponents();
            if (hardware.memory().isEmpty()) throw new IllegalStateException("no RAM");
            context.reconfigure(hardware);
            if (old.memoryBytes() != hardware.memoryBytes()) engine.resizeMemory(hardware.memoryBytes());
        } catch (Exception failure) {
            finish(failure);
        }
    }

    public ComponentNetwork.Node node() { return node; }
    public State state() {
        if (execution != null) return State.RUNNING;
        var current = context;
        return state == State.RUNNING && current != null && current.pauseTicks() > 0 ? State.SLEEPING : state;
    }
    /** A host-owned battery outlives this session and is restored by its owner. */
    public void usePower(EnergyBuffer buffer) {
        usePower(buffer, DEFAULT_COST);
    }

    public void usePower(EnergyBuffer buffer, double costPerTick) {
        if (state != State.STOPPED) throw new IllegalStateException("Machine is running");
        double bill = costPerTick * PowerConsumer.INTERVAL_TICKS;
        // Even the smaller sleep bill must be representable before the machine can start.
        if (bill <= 0 || EnergyBuffer.units(bill * SLEEP_FACTOR) == 0) throw new IllegalArgumentException("Invalid power cost");
        power = Objects.requireNonNull(buffer);
        runCost = bill;
        hostPower = true;
    }

    public EnergyBuffer power() { return power; }
    @Override public double energy() { return power.unlimited() ? Double.POSITIVE_INFINITY : power.totalStored(); }
    @Override public double maxEnergy() { return power.unlimited() ? power.capacity() : power.totalCapacity(); }
    @Override public boolean consumeEnergy(double amount) { return power.consume(amount); }

    public Exception lastError() { return lastError; }

    @Override
    public Object device(UUID address) {
        return state == State.CLOSED ? null : node.device(address);
    }

    @Override
    public void emitFrom(UUID address, String name, Object... args) {
        node.emitFrom(address, name, args);
    }

    @Override
    public boolean signal(String name, Object... args) {
        var current = context;
        return current != null && current.signal(name, args);
    }

    @Override
    public double callBudget() { return context == null ? hardware.callBudget() : context.callBudget(); }

    @Override
    public void pause(int ticks) {
        if (context != null) context.pause(ticks);
    }

    @Override public void retryNextTick() { context.retryNextTick(); }

    @Override
    public void onShutdown(Consumer<CallContext> cleanup) {
        if (context == null) throw new IllegalStateException("Machine stopped");
        cleanups.add(Objects.requireNonNull(cleanup));
    }

    @Override
    public void cancelShutdown(Consumer<CallContext> cleanup) {
        cleanups.remove(cleanup);
    }

    public long componentCount() {
        long quarters = 0;
        for (var id : node.components().keySet()) {
            if (!id.equals(node.address())) quarters += node.type(id).slotQuarters();
        }
        return quarters / 4;
    }

    private void checkComponents() {
        if (componentCount() > (inventory == null ? hardware.cpu().maxComponents : inventory.maxComponents())) throw new IllegalStateException("too many components");
    }

    @Override public boolean start() { return start(false); }

    private boolean start(boolean restoring) {
        if (busy || engine != null || state == State.CLOSED) return false;
        busy = true;
        lastError = null;
        context = new ExecutionContext(host, node.address(), name, this, node, config, hardware);
        try {
            if (!restoring && energy() < runCost) throw new IllegalStateException("not enough energy");
            if (hardware.cpu() == MachineHardware.Cpu.NONE) throw new IllegalStateException("no CPU");
            checkComponents();
            if (hardware.memory().isEmpty()) throw new IllegalStateException("no RAM");
            if (!restoring && inventory != null) {
                var chip = inventory.parts().get(ComputerCase.Slot.EEPROM);
                if (chip == null || !"eeprom".equals(node.components().get(chip.node().address())))
                    throw new IllegalStateException("no EEPROM");
            }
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

    private boolean sleeping() {
        return state == State.SLEEPING && delay > 1 && !context.hasSignals();
    }

    private double tickCost(boolean sleeping) {
        if (context.pauseTicks() > 0) return 0;
        return sleeping ? runCost * SLEEP_FACTOR : runCost;
    }

    private static boolean canPowerDevices(CallContext caller) {
        return caller instanceof Machine pc && pc.engine != null && !pc.host.paused()
                && pc.energy() >= pc.tickCost(pc.sleeping());
    }

    /**
     * Opt this machine into worker execution. Shared devices must serialize their own access. The owner executor must post
     * back to the host thread. Join before reading or changing devices on that thread.
     */
    public void runAsync(Executor workers, Executor owner, Runnable onUpdate) {
        if (busy || execution != null) throw new IllegalStateException("Machine executing");
        this.workers = Objects.requireNonNull(workers);
        this.owner = Objects.requireNonNull(owner);
        this.onUpdate = Objects.requireNonNull(onUpdate);
    }

    private void dispatch() {
        if (!context.budget().beginSlice(host)) {
            if (!host.paused()) schedule();
            return;
        }
        context.sampleTime();
        var task = new CompletableFuture<ExecutionResult>();
        wakeRequested = false;
        execution = task;
        try {
            workers.execute(() -> {
                try { task.complete(resumeWorker()); }
                catch (Throwable error) { task.completeExceptionally(error); }
                owner.execute(() -> {
                    if (execution != task) return;
                    awaitExecution();
                    if (wakeRequested) wake();
                });
            });
        } catch (RuntimeException rejected) {
            execution = null;
            throw rejected;
        }
    }

    private ExecutionResult resumeWorker() throws Exception {
        var thread = Thread.currentThread();
        var budget = context.budget();
        if (powerLost) throw new IllegalStateException("not enough energy");
        var alarm = new CompletableFuture<Void>();
        var interrupt = alarm.orTimeout(ExecutionBudget.WORKER_TIMEOUT_SECONDS, TimeUnit.SECONDS).exceptionally(timeout -> {
            budget.abort();
            thread.interrupt();
            return null;
        });
        try {
            return engine.resume();
        } finally {
            if (!alarm.complete(null)) {
                // Never deliver a late interrupt to the next machine on this worker.
                interrupt.join();
                Thread.interrupted();
                throw new TimeoutException("Computer worker exceeded " + ExecutionBudget.WORKER_TIMEOUT_SECONDS + " seconds");
            }
        }
    }

    /** A slow guest keeps its current slice. The host can skip dispatch without blocking. */
    public boolean executing() { return execution != null && !execution.isDone(); }

    /** Finish a dispatched slice once, even if its completion is still in the host queue. */
    public void awaitExecution() {
        if (execution == null) return;
        busy = true;
        boolean reboot = false;
        try {
            var result = execution.join();
            execution = null;
            if (powerLost) throw new IllegalStateException("not enough energy");
            // The worker owns the live display buffer until it returns.
            while (deviceBills > 0) {
                deviceBills--;
                node.powerComponents(gameTick - gameTick % PowerConsumer.INTERVAL_TICKS
                        - (long) deviceBills * PowerConsumer.INTERVAL_TICKS, Machine::canPowerDevices);
            }
            reboot = accept(result);
        } catch (Exception failure) {
            execution = null;
            finish(failure instanceof CompletionException && failure.getCause() instanceof Exception cause
                    ? cause : failure);
        } finally {
            busy = false;
        }
        if (reboot) start();
        onUpdate.run();
    }

    /** Wake a signal wait on the owner thread without advancing simulation time. */
    public void wake() {
        if (execution != null) {
            wakeRequested = true;
            return;
        }
        if (workers == null || busy || (state != State.SLEEPING && retry == null) ||
                !context.hasSignals()) return;
        resumeEarly();
    }

    private void schedule() {
        var token = retry = new Object();
        CompletableFuture.delayedExecutor(12, TimeUnit.MILLISECONDS, owner).execute(() -> {
            if (retry == token) resumeEarly();
        });
    }

    private void resumeEarly() {
        retry = null;
        if (context.pauseTicks() > 0) return;
        state = State.RUNNING;
        try { dispatch(); }
        catch (RuntimeException failure) { finish(failure); }
    }

    /** Complete the previous host request, then advance at most one engine slice. */
    public void tick() { tick(gameTick + 1); }

    /** Hosts sharing devices supply the same simulation tick to all machines, independent of day time. */
    public void tick(long gameTick) {
        if (executing()) {
            this.gameTick = gameTick;
            if (gameTick % PowerConsumer.INTERVAL_TICKS == 0) {
                if (!consumeEnergy(tickCost(false))) {
                    powerLost = true;
                    context.budget().abort();
                }
                deviceBills++;
            }
            context.sampleTime();
            context.advanceClock();
            context.beginTick(false);
            return;
        }
        awaitExecution();
        if (busy || state == State.CLOSED) return;
        retry = null;
        this.gameTick = gameTick;
        if (engine == null) return;

        boolean reboot = false;
        busy = true;
        try {
            checkComponents();
            boolean sleeping = sleeping();
            // Original OC samples the state at each billing boundary, before releasing device pauses.
            if (gameTick % PowerConsumer.INTERVAL_TICKS == 0) {
                if (!consumeEnergy(tickCost(sleeping))) throw new IllegalStateException("not enough energy");
                node.powerComponents(gameTick, Machine::canPowerDevices);
            }
            context.advanceClock();
            context.beginTick(pending != null);
            if (sleeping) {
                delay--;
                return;
            }
            state = State.RUNNING;
            if (context.pauseTicks() > 0) return;
            if (pending != null) {
                pending.run();
                if (context.retryRequested()) return;
                pending = null;
                context.beginTick(false);
                if (context.pauseTicks() > 0) return;
            }
            if (workers != null) dispatch();
            else reboot = accept(engine.resume());
        } catch (Exception failure) {
            finish(failure);
        } finally {
            busy = false;
        }
        if (reboot) start();
    }

    private boolean accept(ExecutionResult result) throws Exception {
        if (context.hasCompletedCall()) {
            // Deliver into the suspended VM before any snapshot. Guest execution stays paused.
            if (!(result instanceof ExecutionResult.HostCall call))
                throw new IllegalStateException("Expected a host call to collect the device result");
            context.beginTick(true);
            call.run();
            context.beginTick(false);
            if (context.hasCompletedCall()) throw new IllegalStateException("Uncollected device result");
            return false;
        }
        switch (result) {
            case ExecutionResult.Sleep(int ticks) -> {
                delay = ticks;
                if (delay > 0) state = State.SLEEPING;
                else if (workers != null) schedule();
            }
            case ExecutionResult.HostCall call -> pending = call;
            case ExecutionResult.Shutdown(boolean restart) -> {
                finish(null);
                return restart && lastError == null;
            }
        }
        return false;
    }

    private static final int FORMAT = 0x4f434d01;
    private static final int PAUSED = 0x4f434d02;
    private static final int POWERED = 0x4f434d03;
    private static final int TIMED = 0x4f434d04;
    private static final int METERED = 0x4f434d05;

    /** Capture live execution between ticks. The host saves device state alongside this image. */
    public byte[] snapshot() throws IOException {
        awaitExecution();
        if (busy || engine == null) throw new IOException("Expected a running machine between ticks");
        int pause = context.pauseTicks();
        return DeviceImage.encode(METERED, out -> {
            out.writeUTF(name);
            out.writeUTF(node.address().toString());
            out.writeUTF(hardware.cpu().name());
            out.writeInt(hardware.memoryBytes());
            out.writeDouble(hardware.callBudget());
            out.writeInt(config.yieldTimeoutTicks());
            out.writeLong(context.uptimeTicks());
            out.writeLong(gameTick);
            out.writeLong(context.budget().credit());
            out.writeInt(state == State.SLEEPING ? delay : 0);
            out.writeInt(pause);
            power.write(out);
            out.writeBoolean(pending != null);
            // Finishing a non-yieldable library call for Eris can enqueue a signal.
            byte[] continuation = engine.snapshot();
            var signals = context.queued();
            out.writeInt(signals.size());
            for (var signal : signals) signal.write(out);
            out.write(continuation);
        });
    }

    /** Restore a trusted image into a stopped machine with the same identity and hardware. */
    public void restore(byte[] image) throws IOException {
        if (busy || engine != null || state == State.CLOSED) throw new IOException("Expected a stopped machine");
        int version = image.length < 4 ? 0 : java.nio.ByteBuffer.wrap(image).getInt();
        if (version < FORMAT || version > METERED)
            throw new IOException("Unknown machine image");
        var in = DeviceImage.open(version, image);
        if (!name.equals(in.readUTF()) || !node.address().toString().equals(in.readUTF())
                || !hardware.cpu().name().equals(in.readUTF()) || hardware.memoryBytes() != in.readInt()
                || hardware.callBudget() != in.readDouble() || config.yieldTimeoutTicks() != in.readInt())
            throw new IOException("Machine identity or hardware changed");
        long uptime = in.readLong();
        long clock = version >= TIMED ? in.readLong() : uptime;
        long credit = version >= METERED ? in.readLong() : 0;
        int sleep = in.readInt();
        int pause = version == FORMAT ? 0 : in.readInt();
        if (pause < 0 || (version == PAUSED && pause == 0)) throw new IOException("Invalid device pause");
        var savedPower = version >= POWERED ? EnergyBuffer.read(in) : null;
        boolean deferred = in.readBoolean();
        int count = in.readInt();
        if (uptime < 0 || sleep < 0 || (deferred && sleep > 0) || count < 0 || count > config.maxSignalQueueSize())
            throw new IOException("Invalid machine state");
        var signals = new ArrayList<Signal>();
        for (int i = 0; i < count; i++) signals.add(Signal.read(in, hardware.memoryBytes()));
        double oldCapacity = power.capacity(), oldCharge = power.stored();
        boolean oldMode = power.unlimited();
        if (!hostPower && savedPower != null) power.configure(savedPower.capacity(), savedPower.stored(), savedPower.unlimited());
        try {
            if (!start(true)) throw new IOException("Cannot start machine", lastError);
            context.restore(uptime, signals);
            if (version >= METERED) context.budget().restoreCredit(credit);
            if (pause > 0) context.pause(pause);
            delay = sleep;
            state = sleep > 0 ? State.SLEEPING : State.RUNNING;
            pending = engine.restore(in.readAllBytes(), deferred);
            if ((pending != null) != deferred) throw new IOException("Invalid pending host call");
            gameTick = clock;
        } catch (Exception error) {
            if (engine != null) finish(error);
            if (!hostPower) power.configure(oldCapacity, oldCharge, oldMode);
            throw new IOException("Cannot resume machine", error);
        }
    }

    public void stop() {
        awaitExecution();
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
            deviceBills = 0;
            powerLost = false;
            retry = null;
        }
        for (var action : java.util.List.copyOf(cleanups)) {
            try {
                action.accept(this);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else if (failure != cleanup) failure.addSuppressed(cleanup);
            }
        }
        cleanups.clear();
        String error = failure == null ? null : Objects.requireNonNullElse(failure.getMessage(), "Internal error.");
        for (var listener : node.stopListeners()) {
            try {
                listener.stopped(this, error);
            } catch (RuntimeException problem) {
                if (failure == null) failure = problem;
                else if (failure != problem) failure.addSuppressed(problem);
            }
        }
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
