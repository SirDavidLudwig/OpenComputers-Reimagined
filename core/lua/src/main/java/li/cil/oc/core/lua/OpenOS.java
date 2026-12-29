package li.cil.oc.core.lua;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.device.FloppyDisk;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Install the bundled distribution on a fresh, private virtual drive. */
public final class OpenOS {
    private OpenOS() {}

    /** Update the stock disk BIOS at cold boot. Only explicit installer insertion selects a floppy. */
    public static void prepareBoot(Eeprom chip, UUID installer) throws Exception {
        var rom = new Component<>(Eeprom.TYPE, chip);
        CallContext host = (name, args) -> false;
        var code = (byte[]) rom.invoke("get", host)[0];
        var source = new String(code, UTF_8).replace("\r\n", "\n");
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(UTF_8)));
        boolean v3 = hash.equals("88c03e1791c09674dd78559592ab39002b5d73560ae1968abedecea13894de93");
        if (!v3 && installer == null) return;
        boolean v1 = hash.equals("09e681ab21d829324a443b02a2f1108846cc1c188b74d6f0fb00b89812bdfd60");
        boolean v2 = hash.equals("2dd6e5be3e6b3c23cf684aa8c3c514bca6e979faaede0348b6b53b807543af2a");
        var bios = LuaArchitecture.diskFirmware();
        if (v1 || v2 || v3) {
            if (rom.invoke("set", host, bios).length != 0) {
                if (v1) throw new IOException("Locked legacy EEPROM cannot boot a hard drive");
                // Locked v2/v3 chips understand plain addresses only.
                if (installer != null) rom.invoke("setData", host, installer.toString());
                return;
            }
        } else if (!source.equals(new String(bios, UTF_8).replace("\r\n", "\n"))) return;
        if (installer != null) rom.invoke("setData", host, "!" + installer);
    }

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
        return installer(Map.of());
    }

    public static Component<MemoryFileSystem> installer(Map<String, byte[]> extraFiles) throws Exception {
        return software("OpenOS Installer",disk(FloppyDisk.CAPACITY),extraFiles);
    }

    public static Component<MemoryFileSystem> software(String label, Map<String, byte[]> files) throws Exception {
        return software(label,new MemoryFileSystem(FloppyDisk.CAPACITY),files);
    }

    private static Component<MemoryFileSystem> software(String label, MemoryFileSystem disk, Map<String, byte[]> extraFiles) throws Exception {
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        CallContext installer = (name, args) -> false;
        fs.invoke("setLabel", installer, label);
        for (var file : extraFiles.entrySet()) write(fs, installer, file.getKey(), file.getValue());
        return FloppyDisk.readOnly(disk);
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
                write(fs, installer, path, zip.readAllBytes());
            }
        }
        if (!Boolean.TRUE.equals(fs.invoke("exists", installer, "init.lua")[0])) {
            throw new IOException("Missing OpenOS init.lua");
        }
    }

    private static void write(Component<MemoryFileSystem> fs, CallContext installer, String path, byte[] contents)
            throws Exception {
        int slash = path.lastIndexOf('/');
        if (slash >= 0) fs.invoke("makeDirectory", installer, path.substring(0, slash));
        var handle = fs.invoke("open", installer, path, "w")[0];
        if (handle == null) throw new IOException("Cannot create " + path);
        try {
            if (!Boolean.TRUE.equals(fs.invoke("write", installer, handle, contents)[0])) {
                throw new IOException("Cannot write " + path);
            }
        } finally {
            fs.invoke("close", installer, handle);
        }
    }
}
