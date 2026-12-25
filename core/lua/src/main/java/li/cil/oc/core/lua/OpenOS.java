package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.MemoryFileSystem;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.ZipInputStream;

/** Install the bundled distribution on a fresh, private virtual drive. */
public final class OpenOS {
    private OpenOS() {}

    public static MemoryFileSystem disk(int capacity) throws Exception {
        var disk = new MemoryFileSystem(capacity);
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        CallContext installer = (name, args) -> false;
        fs.invoke("setLabel", installer, "OpenOS");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(LuaArchitecture.resource("openos.zip")))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) continue;
                String path = entry.getName();
                int slash = path.lastIndexOf('/');
                if (slash >= 0) fs.invoke("makeDirectory", installer, path.substring(0, slash));
                var handle = fs.invoke("open", installer, path, "w")[0];
                if (handle == null) throw new IOException("Cannot create " + path);
                try {
                    if (!Boolean.TRUE.equals(fs.invoke("write", installer, handle, zip.readAllBytes())[0])) {
                        throw new IOException("Cannot write " + path);
                    }
                } finally {
                    fs.invoke("close", installer, handle);
                }
            }
        }
        if (!Boolean.TRUE.equals(fs.invoke("exists", installer, "init.lua")[0])) {
            throw new IOException("Missing OpenOS init.lua");
        }
        return disk;
    }
}
