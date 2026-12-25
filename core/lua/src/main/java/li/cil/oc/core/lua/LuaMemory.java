package li.cil.oc.core.lua;

import org.squiddev.cobalt.*;
import org.squiddev.cobalt.debug.DebugFrame;
import org.squiddev.cobalt.function.LuaClosure;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;

import static org.squiddev.cobalt.Constants.NIL;
import static org.squiddev.cobalt.Lua.*;

/** Logical 32-bit Lua heap, independent of JVM object layouts and other running computers. */
final class LuaMemory {
    private final LuaState state;
    private final int limit;
    private final IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
    private final ArrayDeque<Object> pending = new ArrayDeque<>();
    private LuaThread root;
    private long baseline;
    private long bytes;
    private long available;

    LuaMemory(LuaState state, int limit) {
        this.state = state;
        this.limit = limit;
    }

    void start(LuaThread thread) throws LuaError {
        root = thread;
        baseline = measure();
        available = limit;
    }

    long free() throws LuaError {
        available = Math.min(limit, limit + baseline - measure());
        if (available < 0) throw new LuaError("not enough memory");
        return available;
    }

    // Recount live objects on pressure, so discarded temporary results can be reused immediately.
    void reserve(long size) throws LuaError {
        if (size > limit || (size > available && size > free())) throw new LuaError("not enough memory");
        available -= size;
    }

    void instruction(DebugFrame frame) throws LuaError {
        int op = frame.closure.getPrototype().code[frame.pc];
        switch (GET_OPCODE(op)) {
            case OP_CONCAT -> {
                long length = 0;
                for (int i = GETARG_B(op); i <= GETARG_C(op); i++) {
                    if (frame.stack[i] instanceof LuaString s) length += s.length();
                }
                reserve(length);
            }
            case OP_NEWTABLE, OP_CLOSURE -> reserve(40);
            case OP_SETTABLE, OP_SETTABUP -> reserve(8);
        }
    }

    private long measure() throws LuaError {
        bytes = 0;
        try {
            add(state.globals());
            add(root);
            add(state.getCurrentThread());
            while (!pending.isEmpty() && bytes <= baseline + limit) {
                switch (pending.pop()) {
                    case LuaTable table -> table(table);
                    case LuaThread thread -> thread(thread);
                    case LuaClosure fn -> {
                        var proto = fn.getPrototype();
                        add(proto);
                        bytes += 24 + 4L * proto.upvalues();
                        for (int i = 0; i < proto.upvalues(); i++) add(fn.getUpvalue(i).getValue());
                    }
                    case Prototype proto -> {
                        bytes += 64 + 8L * (proto.code.length + proto.constants.length);
                        add(proto.source);
                        for (var item : proto.constants) add(item);
                        for (var child : proto.children) add(child);
                    }
                    default -> throw new AssertionError();
                }
            }
            return bytes;
        } finally {
            seen.clear();
            pending.clear();
        }
    }

    private void add(Object value) {
        if (value instanceof LuaString s) {
            if (seen.put(s, true) == null) bytes += 16L + s.length();
        } else if (value instanceof LuaTable || value instanceof LuaClosure ||
                value instanceof LuaThread || value instanceof Prototype) {
            if (seen.put(value, true) == null) pending.push(value);
        }
    }

    private void table(LuaTable table) throws LuaError {
        bytes += 40;
        add(table.getMetatable(state));
        LuaValue key = NIL;
        while (bytes <= baseline + limit) {
            var pair = table.next(key);
            key = pair.first();
            if (key.isNil()) break;
            bytes += key instanceof LuaInteger && key.toInteger() > 0 ? 8 : 24;
            add(key);
            add(pair.arg(2));
        }
    }

    private void thread(LuaThread thread) {
        bytes += 128;
        add(thread.getErrorFunc());
        var debug = thread.getDebugState();
        for (int level = 0; debug.getFrame(level) != null; level++) {
            var frame = debug.getFrame(level);
            bytes += 48;
            add(frame.func);
            if (frame.stack != null) {
                bytes += frame.stack.length * 8L;
                for (var item : frame.stack) add(item);
            }
            arguments(frame.varargs);
            arguments(frame.extras);
        }
    }

    private void arguments(Varargs args) {
        if (args == null) return;
        bytes += 8L * args.count();
        for (int i = 1; i <= args.count(); i++) add(args.arg(i));
    }
}
