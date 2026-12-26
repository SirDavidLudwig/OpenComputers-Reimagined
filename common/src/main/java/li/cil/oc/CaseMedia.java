package li.cil.oc;

import li.cil.oc.core.device.DiskStore;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

final class CaseMedia implements AutoCloseable {
    final ByteBuffer bytes;
    private final DiskStore store;
    private final FileChannel lock;

    CaseMedia(Path folder, UUID id, int capacity, boolean fresh) throws IOException {
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Invalid disk folder");
        String name = id + ".ocdisk";
        store = new DiskStore(folder, capacity, name);
        lock = FileChannel.open(folder.resolve(id + ".lock"), CREATE, WRITE, NOFOLLOW_LINKS);
        try {
            // Lock a separate file because commits replace the disk itself.
            try {
                if (lock.tryLock() == null) throw new IOException("Disk in use");
            } catch (OverlappingFileLockException busy) {
                throw new IOException("Disk in use", busy);
            }
            if (fresh ? Files.exists(folder.resolve(name), NOFOLLOW_LINKS)
                    : !Files.isRegularFile(folder.resolve(name), NOFOLLOW_LINKS))
                throw new IOException("Missing or invalid disk");
            bytes = store.load(null);
            if (fresh) save();
        } catch (IOException | RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    void save() throws IOException {
        store.stage(bytes);
        store.commit();
    }

    @Override public void close() throws IOException {
        try (lock) { store.close(); }
    }
}
