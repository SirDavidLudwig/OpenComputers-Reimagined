package li.cil.oc.core.lua;

import li.cil.oc.core.runtime.Architecture;
import li.cil.oc.core.runtime.ExecutionContext;
import li.cil.oc.core.runtime.ExecutionResult;

import java.io.IOException;
import java.util.UUID;

/** Prefer the native OpenComputers VM. Never retry a failed guest on another engine. */
public final class LuaArchitecture implements Architecture {
    private final Architecture engine;

    public static boolean supportsSnapshots() { return NativeLua.available(); }

    public LuaArchitecture(ExecutionContext context) {
        this(context, null);
    }

    public LuaArchitecture(ExecutionContext context, UUID temporaryDisk) {
        engine = NativeLua.available() ? new NativeLua(context, temporaryDisk) : new CobaltArchitecture(context, temporaryDisk);
    }

    @Override public ExecutionResult resume() throws Exception { return engine.resume(); }
    @Override public byte[] snapshot() throws IOException { return engine.snapshot(); }
    @Override public ExecutionResult.HostCall restore(byte[] data, boolean pending) throws IOException {
        return engine.restore(data, pending);
    }
    @Override public void close() { engine.close(); }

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
