package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.FloppyDisk;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** Install the bundled distribution on a fresh, private virtual drive. */
public final class OpenOS {
    private OpenOS() {}

    // Upgrade a copy before restoring handles. Leave full or customized installations intact.
    public static MemoryFileSystem upgrade(MemoryFileSystem disk) throws Exception {
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        CallContext installer = (name, args) -> false;
        var tools = Set.of("bin/fdisk.lua", "bin/mkfs.lua", "lib/partition.lua", "boot/95_partitions.lua");
        for (String path : tools) if ((boolean) fs.invoke("exists", installer, path)[0]) return disk;
        int capacity = (int) fs.invoke("spaceTotal", installer)[0];
        var copy = MemoryFileSystem.restore(capacity, disk.snapshot());
        try {
            install(new Component<>(MemoryFileSystem.TYPE, copy), installer, tools);
            return copy;
        } catch (IOException unavailable) {
            return disk;
        }
    }

    public static Component<MemoryFileSystem> installer() throws Exception {
        var disk = disk(FloppyDisk.CAPACITY);
        new Component<>(MemoryFileSystem.TYPE, disk).invoke("setLabel", (n,a) -> false, "OpenOS Installer");
        return new Component<>(FloppyDisk.READ_ONLY, disk);
    }

    public static MemoryFileSystem disk(int capacity) throws Exception {
        var disk = new MemoryFileSystem(capacity);
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        CallContext installer = (name, args) -> false;
        fs.invoke("setLabel", installer, "OpenOS");
        install(fs, installer, Set.of());
        return disk;
    }

    private static void install(Component<MemoryFileSystem> fs, CallContext installer, Set<String> paths) throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(LuaArchitecture.resource("openos.zip")))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) continue;
                String path = entry.getName();
                if (!paths.isEmpty() && !paths.contains(path)) continue;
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
    }
}
