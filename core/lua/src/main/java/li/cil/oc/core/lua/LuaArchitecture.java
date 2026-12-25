package li.cil.oc.core.lua;

import li.cil.oc.core.runtime.Architecture;
import li.cil.oc.core.runtime.ExecutionContext;
import li.cil.oc.core.runtime.ExecutionResult;
import org.squiddev.cobalt.*;
import org.squiddev.cobalt.compiler.LoadState;
import org.squiddev.cobalt.debug.DebugFrame;
import org.squiddev.cobalt.debug.DebugHook;
import org.squiddev.cobalt.debug.DebugState;
import org.squiddev.cobalt.function.LibFunction;
import org.squiddev.cobalt.interrupt.InterruptAction;
import org.squiddev.cobalt.lib.Bit32Lib;
import org.squiddev.cobalt.lib.CoreLibraries;
import org.squiddev.cobalt.lib.DebugLib;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.squiddev.cobalt.Constants.*;
import static org.squiddev.cobalt.ValueFactory.*;

/** Cooperative firmware engine for trusted programs. Guest RAM is estimated independently of the JVM heap. */
public final class LuaArchitecture implements Architecture {
    private final ExecutionContext context;
    private static final String TIMEOUT = "too long without yielding";
    private final UUID temporaryDisk;
    private final int instructionsPerTick;
    private final long deadline;
    private long instructions;
    private long sinceYield;
    private int remaining;
    private final LuaState state = LuaState.builder().interruptHandler(() -> InterruptAction.SUSPEND).build();
    private final LuaMemory memory;
    private LuaThread thread;
    private Varargs input = NONE;
    private boolean waiting;
    private boolean interrupted;

    public LuaArchitecture(ExecutionContext context) {
        this(context, null);
    }

    /** Supply a temporary filesystem for the OpenOS guest environment. */
    public LuaArchitecture(ExecutionContext context, UUID temporaryDisk) {
        this.context = context;
        this.temporaryDisk = temporaryDisk;
        memory = new LuaMemory(state, context.hardware().memoryBytes());
        instructionsPerTick = (int) (10_000 * context.hardware().cpu().speed);
        deadline = (long) context.config().yieldTimeoutTicks() * instructionsPerTick;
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

    private void boot() throws Exception {
        var chip = context.components().entrySet().stream().filter(e -> e.getValue().equals("eeprom"))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing EEPROM"));
        var code = context.tryInvoke(chip.getKey(), "get");
        if (code.length == 0 || !(code[0] instanceof byte[] bytes) || bytes.length == 0) {
            throw new IllegalStateException("Empty EEPROM");
        }
        CoreLibraries.standardGlobals(state);
        var computer = new LuaTable();
        memory.install(computer);
        computer.rawset("address", LibFunction.createV((s, args) -> string(context.address().toString())));
        computer.rawset("uptime", LibFunction.createV((s, args) -> valueOf(context.uptimeTicks() / 20.0)));
        computer.rawset("pushSignal", LibFunction.createV((s, args) ->
                valueOf(context.signal(text(args.first()), arguments(args.subargs(2))))));
        state.globals().rawset("computer", computer);
        var component = new LuaTable();
        component.rawset("list", LibFunction.createV((s, args) -> {
            var result = new LuaTable();
            var filter = args.first().isNil() ? "" : text(args.first());
            for (var entry : context.components().entrySet()) {
                String name = entry.getValue();
                if (args.arg(2).toBoolean() ? name.equals(filter) : name.contains(filter)) {
                    result.rawset(entry.getKey().toString(), string(name));
                }
            }
            return result;
        }));
        component.rawset("methods", LibFunction.createV((s, args) -> {
            var result = new LuaTable();
            try {
                var type = context.type(UUID.fromString(text(args.first())));
                for (var method : type.methods().entrySet()) {
                    result.rawset(string(method.getKey()), valueOf(method.getValue().direct()));
                }
            } catch (IllegalArgumentException | java.util.NoSuchElementException error) {
                throw new LuaError("no such component");
            }
            return result;
        }));
        component.rawset("doc", LibFunction.createV((s, args) -> {
            try {
                var type = context.type(UUID.fromString(text(args.first())));
                var method = type.methods().get(text(args.arg(2)));
                return method == null ? NIL : string(method.doc());
            } catch (IllegalArgumentException | java.util.NoSuchElementException error) {
                return NIL;
            }
        }));
        state.globals().rawset("component", component);
        LuaValue environment = temporaryDisk == null ? NIL : openOSEnvironment(computer);
        var bootstrap = LoadState.load(state, new ByteArrayInputStream(resource("boot.lua")), "=boot", state.globals());
        thread = new LuaThread(state, bootstrap);
        memory.start(thread);
        thread.getDebugState().setHook(new DebugHook() {
            @Override
            public void onCount(LuaState state, DebugState debug, DebugFrame frame) throws LuaError {
                // All child coroutines share the slice. A per-thread counter can be evaded by creating new threads.
                instructions++;
                if (++sinceYield == deadline) throw new LuaError(TIMEOUT);
                if (--remaining == 0) state.interrupt();
                memory.instruction(frame);
            }
        }, false, false, false, 1);
        input = varargsOf(valueOf(bytes.clone()), string(chip.getKey().toString()), environment);
    }

    private LuaValue openOSEnvironment(LuaTable computer) throws Exception {
        Bit32Lib.add(state);
        // Keep traceback for the shell. Never expose hooks or the VM registry to firmware.
        DebugLib.add(state);
        var debug = new LuaTable();
        debug.rawset("traceback", state.globals().rawget("debug").checkTable().rawget("traceback"));
        state.globals().rawset("debug", debug);
        computer.rawset("tmpAddress", LibFunction.createV((s, args) -> string(temporaryDisk.toString())));
        var os = new LuaTable();
        os.rawset("clock", LibFunction.createV((s, args) -> valueOf(instructions / (20.0 * instructionsPerTick))));
        os.rawset("time", LibFunction.createV((s, args) -> valueOf(context.worldTime() / 20)));
        os.rawset("calendar", LibFunction.createV((s, args) -> {
            try {
                var date = java.time.LocalDateTime.ofEpochSecond(args.first().checkLong(), 0, java.time.ZoneOffset.UTC);
                return lua(Map.of("year", date.getYear(), "month", date.getMonthValue(), "day", date.getDayOfMonth(),
                        "hour", date.getHour(), "min", date.getMinute(), "sec", date.getSecond(),
                        "wday", date.getDayOfWeek().getValue() % 7 + 1, "yday", date.getDayOfYear(), "isdst", false));
            } catch (java.time.DateTimeException error) {
                throw new LuaError("date out of range");
            }
        }));
        state.globals().rawset("os", os);
        var unicode = new LuaTable();
        unicode.rawset("upper", LibFunction.createV((s, args) -> string(text(args.first()).toUpperCase(Locale.ROOT))));
        unicode.rawset("lower", LibFunction.createV((s, args) -> string(text(args.first()).toLowerCase(Locale.ROOT))));
        state.globals().rawset("unicode", unicode);
        return LoadState.load(state, new ByteArrayInputStream(resource("openos.lua")), "=OpenOS", state.globals());
    }

    @Override
    public ExecutionResult resume() throws Exception {
        if (thread == null) return (ExecutionResult.HostCall) this::boot;
        remaining = instructionsPerTick;
        if (waiting) {
            waiting = false;
            var signal = context.pollSignal();
            if (signal != null) {
                memory.reserve(signal.sizeBytes());
                var args = signal.arguments();
                var values = new LuaValue[1 + args.count()];
                values[0] = string(signal.name());
                for (int i = 0; i < args.count(); i++) values[i + 1] = lua(args.checkAny(i));
                input = varargsOf(values);
            }
        }
        while (true) {
            var output = LuaThread.run(interrupted ? state.getCurrentThread() : thread, input);
            input = NONE;
            interrupted = output == null;
            // Allow half a second for an error handler to unwind, then stop even a pcall loop.
            if (sinceYield >= deadline + 10L * instructionsPerTick) throw new LuaError(TIMEOUT);
            if (interrupted) {
                memory.free();
                return new ExecutionResult.Sleep(0);
            }
            if (!thread.isAlive()) return new ExecutionResult.Shutdown(false);
            switch (output.first().optString("")) {
                case "shutdown" -> { return new ExecutionResult.Shutdown(output.arg(2).toBoolean()); }
                case "pull" -> {
                    memory.free();
                    sinceYield = 0;
                    waiting = true;
                    double seconds = output.arg(2).optDouble(Double.POSITIVE_INFINITY);
                    return new ExecutionResult.Sleep((int) Math.ceil(seconds * 20));
                }
                case "invoke" -> {
                    if (!invoke(output)) {
                        memory.free();
                        sinceYield = 0;
                        return (ExecutionResult.HostCall) () -> invoke(output);
                    }
                }
                default -> throw new LuaError("unexpected firmware yield");
            }
        }
    }

    private boolean invoke(Varargs request) {
        try {
            UUID address = UUID.fromString(text(request.arg(2)));
            var result = context.tryInvoke(address, text(request.arg(3)), arguments(request.subargs(4)));
            if (result == null) return false;
            long size = 0;
            for (var item : result) size += resultSize(item);
            memory.reserve(size);
            var values = new LuaValue[result.length + 1];
            values[0] = TRUE;
            for (int i = 0; i < result.length; i++) values[i + 1] = lua(result[i]);
            input = varargsOf(values);
        } catch (Exception error) {
            input = varargsOf(FALSE, string(error.getMessage() == null ? "component call failed" : error.getMessage()));
        }
        return true;
    }

    private static LuaString string(String text) {
        return valueOf(text.getBytes(UTF_8));
    }

    private static byte[] bytes(LuaString value) {
        var bytes = new byte[value.length()];
        value.copyTo(bytes, 0);
        return bytes;
    }

    private static String text(LuaValue value) throws LuaError {
        return new String(bytes(value.checkLuaString()), UTF_8);
    }

    private static long copyCost(LuaValue value) {
        return value instanceof LuaString s ? 16L + s.length() : 8L;
    }

    private Object[] arguments(Varargs args) throws LuaError {
        // Repeated references are cheap inside Lua but each binary argument becomes a separate host copy.
        long remaining = context.hardware().memoryBytes();
        if (8L * args.count() > remaining) throw new LuaError("not enough memory");
        Object[] result = new Object[args.count()];
        for (int i = 0; i < result.length; i++) {
            var value = args.arg(i + 1);
            if (value instanceof LuaTable table) {
                var entries = new LinkedHashMap<Object, Object>();
                LuaValue key = NIL;
                while (true) {
                    var entry = table.next(key);
                    key = entry.first();
                    if (key.isNil()) break;
                    remaining -= 8 + copyCost(key) + copyCost(entry.arg(2));
                    if (remaining < 0) throw new LuaError("not enough memory");
                    entries.put(scalar(key), scalar(entry.arg(2)));
                }
                result[i] = entries;
            } else {
                remaining -= copyCost(value);
                if (remaining < 0) throw new LuaError("not enough memory");
                result[i] = scalar(value);
            }
        }
        return result;
    }

    private static Object scalar(LuaValue value) throws LuaError {
        return switch (value) {
            case LuaString s -> bytes(s);
            case LuaNumber n -> n.toDouble();
            case LuaBoolean b -> b.toBoolean();
            default -> {
                if (!value.isNil()) throw new LuaError("unsupported argument");
                yield null;
            }
        };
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

    private static LuaValue lua(Object value) throws LuaError {
        return switch (value) {
            case null -> NIL;
            case Boolean b -> valueOf(b);
            case Number n -> valueOf(n.doubleValue());
            case String s -> string(s);
            case byte[] b -> valueOf(b.clone());
            case List<?> list -> {
                var table = new LuaTable();
                for (int i = 0; i < list.size(); i++) table.rawset(i + 1, lua(list.get(i)));
                yield table;
            }
            case Map<?, ?> map -> {
                var table = new LuaTable();
                for (var e : map.entrySet()) table.rawset(lua(e.getKey()), lua(e.getValue()));
                yield table;
            }
            default -> throw new LuaError("unsupported result");
        };
    }
}
