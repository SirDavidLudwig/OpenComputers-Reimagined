package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.io.IOException;
import java.util.UUID;
import java.util.HashMap;
import java.util.List;

/** A floppy presents a single managed filesystem to the guest. */
public final class FloppyDisk {
    public static final int CAPACITY = 512 * 1024;

    /** Write protection belongs to the media, independent of any open descriptors. */
    public static final ComponentType<MemoryFileSystem> READ_ONLY;
    static {
        var methods = new HashMap<>(MemoryFileSystem.TYPE.methods());
        var denied = new Callback<MemoryFileSystem>("Write-protected floppy", (d,c,a) ->
                new Object[]{null, "filesystem is read-only"});
        for (var name : List.of("setLabel", "write", "makeDirectory", "remove", "rename"))
            methods.put(name, denied);
        methods.put("isRemovable", new Callback<>("Removable media", 64, Callback.Access.METHOD,
                (d,c,a) -> new Object[]{true}));
        methods.put("isReadOnly", new Callback<>("Write protection", 64, Callback.Access.METHOD,
                (d,c,a) -> new Object[]{true}));
        // Bundled media has no physical sectors, but its reads still consume floppy bandwidth.
        for (String name : List.of("read", "seek")) {
            var method = methods.get(name);
            methods.put(name, new Callback<>(method.doc(), DrivePerformance.FLOPPY.fileReads(),
                    method.access(), (d,c,a) -> {
                        var result = method.handler().call(d,c,a);
                        if (name.equals("read") && result[0] instanceof byte[]) c.diskAccess(true);
                        return result;
                    }));
        }
        var open = methods.get("open");
        methods.put("open", new Callback<>("Open for reading", open.directLimit(), open.access(), (d,c,a) -> {
            if (a.isDefined(1) && !a.checkString(1).matches("rb?")) return denied.handler().call(d,c,a);
            return open.handler().call(d,c,a);
        }));
        READ_ONLY = new ComponentType<>("filesystem", methods);
    }

    private final Drive drive;
    private final MemoryFileSystem files;

    /** Mount OCF1, formatting only completely empty media. */
    public FloppyDisk(BlockDevice medium) throws IOException {
        if (medium.capacity() != CAPACITY) throw new IOException("Expected a 512 KiB floppy");
        drive = new Drive(medium, DrivePerformance.FLOPPY);
        MemoryFileSystem disk;
        try {
            disk = MemoryFileSystem.mount(medium);
        } catch (IOException invalid) {
            try {
                disk = MemoryFileSystem.format(medium, "Floppy", false);
                disk.flush();
            } catch (IllegalArgumentException occupied) {
                throw invalid;
            }
        }
        files = disk;
        files.attach(drive, 1);
    }

    public MemoryFileSystem filesystem() { return files; }
    public UUID address() { return files.volumeId(); }
    public int headPosition() { return drive.headPosition(); }
    public void restoreHeadPosition(int position) { drive.restoreHeadPosition(position); }
    public void flush() { files.flush(); }
}
