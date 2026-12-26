package li.cil.oc.core.lua;

import li.cil.oc.core.runtime.Architecture;
import li.cil.oc.core.runtime.ExecutionContext;
import li.cil.oc.core.runtime.ExecutionResult;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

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

    static Map<String, Map<String, String>> devices(ExecutionContext context) {
        var devices = new java.util.LinkedHashMap<String, Map<String, String>>();
        devices.put(context.address().toString(), processor(context));
        context.components().forEach((id, kind) -> {
            var info = context.deviceInfo(id);
            devices.put(id.toString(), info.isEmpty() ? Map.of("class", kind, "description", kind,
                    "product", kind, "vendor", "OpenComputers") : info);
        });
        return devices;
    }

    static Map<String, String> processor(ExecutionContext context) {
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

    static long resultSize(Object value) {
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
