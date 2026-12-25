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
import org.squiddev.cobalt.lib.CoreLibraries;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.squiddev.cobalt.Constants.*;
import static org.squiddev.cobalt.ValueFactory.*;

/** Cooperative firmware engine for trusted programs. Instruction slicing does not limit heap usage. */
public final class LuaArchitecture implements Architecture {
    private static final String BOOT = """
            local yield = coroutine.yield
            computer.pullSignal = function(timeout)
              if timeout ~= nil and type(timeout) ~= "number" then error("expected timeout in seconds", 2) end
              return yield("pull", timeout)
            end
            computer.shutdown = function(reboot) yield("shutdown", reboot) end
            local function checked(ok, ...)
              if not ok then error((...), 3) end
              return ...
            end
            component.invoke = function(address, method, ...)
              return checked(yield("invoke", address, method, ...))
            end
            component.type = function(address) return component.list()[address] end
            component.proxy = function(address)
              local proxy = {address = address, type = assert(component.type(address), "no such component")}
              for method in pairs(component.methods(address)) do
                proxy[method] = function(...) return component.invoke(address, method, ...) end
              end
              return proxy
            end
            local firmware, chip = ...
            return assert(loadstring(firmware, "=EEPROM"))(chip)
            """;

    private final ExecutionContext context;
    private final LuaState state = LuaState.builder().interruptHandler(() -> InterruptAction.SUSPEND).build();
    private LuaThread thread;
    private Varargs input = NONE;
    private boolean waiting;
    private boolean interrupted;

    public LuaArchitecture(ExecutionContext context) {
        this.context = context;
    }

    /** Optional EEPROM program. Its data area stores the preferred filesystem address. */
    public static byte[] diskFirmware() throws IOException {
        try (var in = LuaArchitecture.class.getResourceAsStream("bios.lua")) {
            if (in == null) throw new IOException("Missing disk firmware");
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
        state.globals().rawset("component", component);
        var bootstrap = LoadState.load(state, new ByteArrayInputStream(BOOT.getBytes(UTF_8)), "=boot", state.globals());
        thread = new LuaThread(state, bootstrap);
        thread.getDebugState().setHook(new DebugHook() {
            @Override
            public void onCount(LuaState state, DebugState debug, DebugFrame frame) {
                state.interrupt();
            }
        }, false, false, false, 10_000);
        input = varargsOf(valueOf(bytes.clone()), string(chip.getKey().toString()));
    }

    @Override
    public ExecutionResult resume() throws Exception {
        if (thread == null) return (ExecutionResult.HostCall) this::boot;
        if (waiting) {
            waiting = false;
            var signal = context.pollSignal();
            if (signal != null) {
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
            if (interrupted) return new ExecutionResult.Sleep(0);
            if (!thread.isAlive()) return new ExecutionResult.Shutdown(false);
            switch (output.first().optString("")) {
                case "shutdown" -> { return new ExecutionResult.Shutdown(output.arg(2).toBoolean()); }
                case "pull" -> {
                    waiting = true;
                    double seconds = output.arg(2).optDouble(Double.POSITIVE_INFINITY);
                    return new ExecutionResult.Sleep((int) Math.ceil(seconds * 20));
                }
                case "invoke" -> {
                    if (!invoke(output)) return (ExecutionResult.HostCall) () -> invoke(output);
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

    private static Object[] arguments(Varargs args) throws LuaError {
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
                    entries.put(scalar(key), scalar(entry.arg(2)));
                }
                result[i] = entries;
            } else {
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
