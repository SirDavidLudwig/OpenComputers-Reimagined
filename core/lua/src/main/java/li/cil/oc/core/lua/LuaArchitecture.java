package li.cil.oc.core.lua;

import li.cil.oc.core.device.DeviceImage;
import li.cil.oc.core.runtime.Architecture;
import li.cil.oc.core.runtime.ExecutionBudget;
import li.cil.oc.core.runtime.ExecutionContext;
import li.cil.oc.core.runtime.ExecutionResult;
import li.cil.repack.com.naef.jnlua.LuaState;
import li.cil.repack.com.naef.jnlua.LuaStateFiveThree;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.FutureTask;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.repack.com.naef.jnlua.LuaState.Library.*;

/** OpenComputers' native Lua 5.3 VM with Eris checkpoint support. */
public final class LuaArchitecture implements Architecture {
    private static final Throwable LOAD_FAILURE = loadLibrary();

    public static boolean isAvailable() { return LOAD_FAILURE == null; }
    public static boolean supportsSnapshots() { return isAvailable(); }

    public static void requireNative() {
        if (LOAD_FAILURE != null) throw new IllegalStateException("Native Lua 5.3 unavailable", LOAD_FAILURE);
    }

    private static Throwable loadLibrary() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String system = os.startsWith("mac") ? "darwin" : os.startsWith("windows") ? "windows" : os;
        String arch = switch (System.getProperty("os.arch")) {
            case "amd64" -> "x86_64";
            case "arm64" -> "aarch64";
            default -> System.getProperty("os.arch");
        };
        String ext = system.equals("darwin") ? ".dylib" : system.equals("windows") ? ".dll" : ".so";
        String name = "/assets/opencomputers/lib/libjnlua53-" + system + "-" + arch + ext;
        try (var in = LuaArchitecture.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing native library " + name);
            var file = Files.createTempFile("opencomputers-lua53-", ext);
            file.toFile().deleteOnExit();
            try (var out = Files.newOutputStream(file)) { in.transferTo(out); }
            System.load(file.toString());
            new LuaStateFiveThree(Integer.MAX_VALUE).close();
            return null;
        } catch (IOException | LinkageError | RuntimeException error) {
            System.getLogger(LuaArchitecture.class.getName()).log(System.Logger.Level.ERROR, "Cannot load " + name, error);
            return error;
        }
    }

    private final ExecutionContext context;
    private final UUID tmp;
    private int limit;
    private final ExecutionBudget budget;
    private LuaState lua;
    private NativeSlices runner;
    private boolean checkpointing;
    // Costs advance in steps of 250. Reserve 1 for a pending result with no cost left.
    private static final long READY = 1;
    private boolean resultPending;
    private boolean waiting;
    private String failure;
    private int saveRef, restoreRef;
    private double ramScale;

    public LuaArchitecture(ExecutionContext context) {
        this(context, null);
    }

    public LuaArchitecture(ExecutionContext context, UUID tmp) {
        requireNative();
        this.context = context;
        this.tmp = tmp;
        limit = context.hardware().memoryBytes();
        budget = context.budget();
    }

    @Override public void resizeMemory(int bytes) {
        if (lua != null) {
            yieldForMaintenance();
            int quota = lua.getTotalMemory() - (int)Math.ceil(limit * ramScale) + (int)Math.ceil(bytes * ramScale);
            if (bytes < limit) {
                lua.gc(LuaState.GcAction.COLLECT, 0);
                if (lua.getTotalMemory() - lua.getFreeMemory() > quota)
                    throw new IllegalStateException("not enough memory");
            }
            lua.setTotalMemory(quota);
        }
        limit = bytes;
    }

    private void boot() throws Exception {
        var chip = context.components().entrySet().stream().filter(e -> e.getValue().equals("eeprom"))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing EEPROM")).getKey();
        var code = context.tryInvoke(chip, "get");
        if (code.length == 0 || !(code[0] instanceof byte[] bytes) || bytes.length == 0)
            throw new IllegalStateException("Empty EEPROM");
        initialize();
        lua.pushByteArray(bytes);
        lua.pushString(chip.toString());
        lua.pushValue(2);
        lua.remove(2);
    }

    private void initialize() throws IOException {
        lua = new LuaStateFiveThree(Integer.MAX_VALUE);
        for (var lib : List.of(BASE, COROUTINE, DEBUG, ERIS, MATH, STRING, TABLE, UTF8)) lua.openLib(lib);
        lua.setTop(0);
        lua.load(new String(resource("native.lua"), UTF_8), "=native");
        lua.pushJavaFunction(this::host);
        lua.pushByteArray(resource("boot.lua"));
        if (tmp == null) lua.pushNil(); else lua.pushByteArray(resource("openos.lua"));
        lua.pushString(UUID.randomUUID().toString());
        lua.pushInteger(java.util.concurrent.ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        lua.pushByteArray(resource("patterns.lua"));
        lua.call(6, 5);
        restoreRef = lua.ref(lua.getRegistryIndex());
        saveRef = lua.ref(lua.getRegistryIndex());
        lua.pushValue(1);
        lua.call(1, 0);
        lua.gc(LuaState.GcAction.COLLECT, 0);
        // Match OpenComputers' allowance for the larger native pointers on 64-bit Lua.
        ramScale = lua.getPointerWidth() >= 8 ? 1.8 : 1;
        lua.setTotalMemory(lua.getTotalMemory() - lua.getFreeMemory() + (int)Math.ceil(limit * ramScale));
    }

    // A parked hook owns the Lua monitor. Reach a real yield and bill the work to later slices.
    private void yieldForMaintenance() {
        if (runner == null || !runner.paused()) return;
        checkpointing = true;
        try {
            runner.advance();
            resultPending = true;
        } finally {
            checkpointing = false;
        }
    }

    private static final int FORMAT = 0x45525301;

    @Override public byte[] snapshot() throws IOException {
        if (runner != null && runner.stopped()) throw new IOException("Native Lua worker stopped");
        if (lua == null) return encode();
        boolean idle = runner == null;
        if (idle) runner = new NativeSlices(this::runLua);
        try {
            yieldForMaintenance();
            var save = new FutureTask<>(this::encode);
            runner.advance(save);
            if (save.state() == java.util.concurrent.Future.State.FAILED)
                throw new IOException("Native Lua checkpoint failed", save.exceptionNow());
            return save.resultNow();
        } catch (IllegalStateException failure) {
            throw new IOException("Native Lua checkpoint failed", failure);
        } finally {
            if (idle && !runner.stopped()) releaseWorker();
        }
    }

    private byte[] encode() throws IOException {
        return DeviceImage.encode(FORMAT, out -> {
            out.writeUTF(tmp == null ? "" : tmp.toString());
            out.writeBoolean(lua != null);
            if (lua == null) return;
            out.writeLong(budget.instructions());
            out.writeLong(budget.sinceYield());
            out.writeLong(resultPending && budget.debt() == 0 ? READY : budget.debt());
            out.writeBoolean(waiting);
            out.writeUTF(failure == null ? "" : failure);
            int top = lua.getTop();
            int quota = lua.getTotalMemory();
            try {
                lua.setTotalMemory(Integer.MAX_VALUE);
                lua.rawGet(lua.getRegistryIndex(), saveRef);
                for (int i = 1; i <= top; i++) lua.pushValue(i);
                lua.call(top, 1);
                out.write(lua.toByteArray(-1));
            } catch (RuntimeException error) {
                throw new IOException("Eris could not save the Lua stack", error);
            } finally {
                lua.setTop(top);
                lua.gc(LuaState.GcAction.COLLECT, 0);
                lua.setTotalMemory(quota);
            }
        });
    }

    @Override public ExecutionResult.HostCall restore(byte[] data, boolean pending) throws IOException {
        var in = DeviceImage.open(FORMAT, data);
        if (!in.readUTF().equals(tmp == null ? "" : tmp.toString())) throw new IOException("Temporary disk changed");
        if (!in.readBoolean()) return pending ? this::boot : null;
        long instructions = in.readLong();
        long sinceYield = in.readLong();
        long debt = in.readLong();
        resultPending = debt != 0;
        budget.restore(instructions, sinceYield, debt == READY ? 0 : debt);
        waiting = in.readBoolean();
        failure = in.readUTF();
        if (failure.isEmpty()) failure = null;
        initialize();
        int quota = lua.getTotalMemory();
        lua.setTotalMemory(Integer.MAX_VALUE);
        lua.setTop(0);
        lua.rawGet(lua.getRegistryIndex(), restoreRef);
        lua.pushByteArray(in.readAllBytes());
        lua.call(1, LuaState.MULTRET);
        if (!lua.isThread(1)) throw new IOException("Invalid saved thread");
        lua.gc(LuaState.GcAction.COLLECT, 0);
        lua.setTotalMemory(quota);
        return pending ? this::invoke : null;
    }

    double cpuTime() { return budget.cpuTime(); }

    private int host(LuaState state) {
        String operation = state.toString(1);
        if (runner != null && runner.stopped()) {
            if (!"count".equals(operation)) throw new IllegalStateException("Native Lua worker stopped");
            state.pushInteger(2);
            return 1;
        }
        Object result = switch (operation) {
            case "count" -> {
                var status = budget.charge(250);
                if (!checkpointing && budget.takeSlice() && !runner.pause()) yield 2;
                yield switch (status) {
                    case OK -> 0;
                    case TIMEOUT -> 1;
                    case ABORT -> 2;
                };
            }
            case "sliceDue" -> checkpointing;
            case "totalMemory" -> limit;
            case "freeMemory" -> {
                state.gc(LuaState.GcAction.COLLECT, 0);
                yield Math.min(limit, (int)(state.getFreeMemory() / ramScale));
            }
            case "address" -> context.address().toString();
            case "processor" -> processor(context); // Earlier live images retain this closure.
            case "devices" -> runner.onOwner(() -> devices(context));
            case "tmpAddress" -> tmp.toString();
            case "uptime" -> context.uptimeTicks() / 20.0;
            case "energy" -> context.energy();
            case "maxEnergy" -> context.maxEnergy();
            case "time" -> runner.onOwner(context::worldTime) / 20;
            case "clock" -> cpuTime();
            case "calendar" -> {
                var d = java.time.LocalDateTime.ofEpochSecond(state.checkInteger(2), 0, java.time.ZoneOffset.UTC);
                yield Map.of("year", d.getYear(), "month", d.getMonthValue(), "day", d.getDayOfMonth(),
                        "hour", d.getHour(), "min", d.getMinute(), "sec", d.getSecond(),
                        "wday", d.getDayOfWeek().getValue() % 7 + 1, "yday", d.getDayOfYear(), "isdst", false);
            }
            case "upper" -> text(2).toUpperCase(Locale.ROOT);
            case "lower" -> text(2).toLowerCase(Locale.ROOT);
            case "pushSignal" -> context.signal(text(2), arguments(3));
            case "list" -> {
                String filter = state.isNoneOrNil(2) ? "" : text(2);
                var devices = new LinkedHashMap<String, String>();
                runner.onOwner(context::components).forEach((id, type) -> {
                    if (state.toBoolean(3) ? type.equals(filter) : type.contains(filter)) devices.put(id.toString(), type);
                });
                yield devices;
            }
            case "methods" -> {
                var methods = new LinkedHashMap<String, Boolean>();
                typeOnOwner().methods().forEach((name, cb) -> methods.put(name, cb.direct()));
                yield methods;
            }
            case "doc" -> {
                var method = typeOnOwner().methods().get(text(3));
                yield method == null ? null : method.doc();
            }
            default -> throw new IllegalArgumentException("invalid operation");
        };
        push(result);
        return 1;
    }

    private li.cil.oc.core.component.ComponentType<?> typeOnOwner() {
        var id = UUID.fromString(text(2));
        return runner.onOwner(() -> context.type(id));
    }

    private String text(int i) { return new String(lua.checkByteArray(i), UTF_8); }

    private void push(Object value) {
        switch (value) {
            case null -> lua.pushNil();
            case Boolean b -> lua.pushBoolean(b);
            case Integer i -> lua.pushInteger(i);
            case Long l -> lua.pushInteger(l);
            case Number n -> lua.pushNumber(n.doubleValue());
            case String s -> lua.pushByteArray(s.getBytes(UTF_8));
            case byte[] b -> lua.pushByteArray(b);
            case Map<?, ?> map -> {
                lua.newTable(0, map.size());
                map.forEach((key, item) -> { push(key); push(item); lua.rawSet(-3); });
            }
            case List<?> list -> {
                lua.newTable(list.size(), 0);
                for (int i = 0; i < list.size(); i++) { push(list.get(i)); lua.rawSet(-2, i + 1); }
            }
            default -> throw new IllegalArgumentException("unsupported result");
        }
    }

    private Object scalar(int index) {
        return switch (lua.type(index)) {
            case NIL -> null;
            case NUMBER -> lua.toNumber(index);
            case BOOLEAN -> lua.toBoolean(index);
            case STRING -> lua.toByteArray(index);
            default -> throw new IllegalArgumentException("unsupported argument");
        };
    }

    private int cost(int index) { return lua.type(index) == li.cil.repack.com.naef.jnlua.LuaType.STRING ? 16 + lua.rawLen(index) : 8; }

    private Object[] arguments(int first) {
        var args = new Object[Math.max(0, lua.getTop() - first + 1)];
        long remaining = limit;
        for (int i = first; i < first + args.length; i++) {
            if (lua.isTable(i)) {
                var table = new LinkedHashMap<>();
                lua.pushNil();
                while (lua.next(i)) {
                    remaining -= 8 + cost(-2) + cost(-1);
                    if (remaining < 0) throw new IllegalArgumentException("not enough memory");
                    table.put(scalar(-2), scalar(-1));
                    lua.pop(1);
                }
                args[i - first] = table;
            } else {
                remaining -= cost(i);
                if (remaining < 0) throw new IllegalArgumentException("not enough memory");
                args[i - first] = scalar(i);
            }
        }
        return args;
    }

    private boolean invoke() {
        if (runner != null) runner.checkRunning();
        try {
            var result = context.tryInvoke(UUID.fromString(text(3)), text(4), arguments(5));
            if (result == null) return false;
            long bytes = 0;
            for (var value : result) bytes += resultSize(value);
            if (bytes > limit) throw new IllegalArgumentException("not enough memory");
            lua.setTop(1);
            lua.pushBoolean(true);
            for (var item : result) push(item);
        } catch (Exception e) {
            lua.setTop(1);
            lua.pushBoolean(false);
            push(e.getMessage() == null ? "component call failed" : e.getMessage());
        }
        return true;
    }

    private void runLua() {
        try {
            lua.resume(1, lua.getTop() - 1);
        } catch (RuntimeException error) {
            failure = error.getMessage() == null ? "Lua execution failed" : error.getMessage();
        }
    }

    @Override public ExecutionResult resume() {
        if (runner != null) runner.checkRunning();
        if (lua == null) return (ExecutionResult.HostCall) this::boot;
        boolean run = !resultPending;
        while (true) {
            if (waiting) {
                waiting = false;
                var signal = context.pollSignal();
                if (signal != null) {
                    push(signal.name());
                    var args = signal.arguments();
                    for (int i = 0; i < args.count(); i++) push(args.checkAny(i));
                }
            }
            if (run) {
                if (runner == null) runner = new NativeSlices(this::runLua);
                runner.advance();
                if (runner.paused()) return new ExecutionResult.Sleep(0);
            }
            // Only restored or checkpointed workloads can still have work charged in advance.
            if (budget.takeSlice()) return new ExecutionResult.Sleep(0);
            resultPending = false;
            if (budget.expired()) throw new IllegalStateException("too long without yielding");
            if (failure != null) throw new IllegalStateException(failure);
            if (lua.status(1) != LuaState.YIELD) {
                if (!lua.toBoolean(2)) throw new IllegalStateException(lua.isString(3) ? text(3) : "Lua execution failed");
                return new ExecutionResult.Shutdown(false);
            }
            switch (text(2)) {
                case "slice" -> {
                    lua.setTop(1);
                    run = true;
                }
                case "shutdown" -> { return new ExecutionResult.Shutdown(lua.toBoolean(3)); }
                case "pull" -> {
                    double seconds = lua.isNoneOrNil(3) ? Double.POSITIVE_INFINITY : lua.checkNumber(3);
                    lua.setTop(1);
                    waiting = true;
                    if (context.hasSignals()) {
                        run = true;
                        continue;
                    }
                    if (seconds > 0) releaseWorker();
                    budget.yielded();
                    return new ExecutionResult.Sleep((int) Math.ceil(seconds * 20));
                }
                case "invoke" -> {
                    if (!invoke()) {
                        budget.yielded();
                        return (ExecutionResult.HostCall) this::invoke;
                    }
                    run = true;
                }
                default -> throw new IllegalStateException("unexpected firmware yield");
            }
        }
    }

    private void releaseWorker() {
        if (runner != null) runner.close();
        runner = null;
    }

    @Override public void close() {
        if (lua == null) return;
        if (runner == null) runner = new NativeSlices(this::runLua);
        runner.shutdown(lua::close);
    }

    private static Map<String, Map<String, String>> devices(ExecutionContext context) {
        var devices = new LinkedHashMap<String, Map<String, String>>();
        devices.put(context.address().toString(), processor(context));
        context.components().forEach((id, kind) -> {
            var info = context.deviceInfo(id);
            devices.put(id.toString(), info.isEmpty() ? Map.of("class", kind, "description", kind,
                    "product", kind, "vendor", "OpenComputers") : info);
        });
        return devices;
    }

    private static Map<String, String> processor(ExecutionContext context) {
        var cpu = context.hardware().cpu();
        String tier = switch (cpu) {
            case ONE -> "1";
            case TWO -> "2";
            case THREE -> "3";
            case CREATIVE -> "Creative";
            case NONE -> throw new IllegalStateException("no CPU");
        };
        return Map.of("class", "processor", "description", "CPU", "vendor", "MightyPirates GmbH & Co. KG",
                "product", "FlexiArch " + tier + " Processor", "clock", Integer.toString((int)(cpu.speed * 1000)));
    }

    private static long resultSize(Object value) {
        return switch (value) {
            case byte[] data -> 16L + data.length;
            case String text -> 16L + text.getBytes(UTF_8).length;
            case List<?> list -> {
                long size = 40;
                for (var entry : list) size += resultSize(entry);
                yield size;
            }
            case Map<?, ?> map -> {
                long size = 40;
                for (var e : map.entrySet()) size += 8 + resultSize(e.getKey()) + resultSize(e.getValue());
                yield size;
            }
            case null, default -> 8L;
        };
    }

    /** Optional EEPROM program. Its data area stores the preferred filesystem address. */
    public static byte[] diskFirmware() throws IOException {
        return resource("bios.lua");
    }

    static byte[] resource(String name) throws IOException {
        try (var in = LuaArchitecture.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing " + name);
            return in.readAllBytes();
        }
    }

}
