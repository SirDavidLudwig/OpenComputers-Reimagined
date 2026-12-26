package li.cil.oc.standalone;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.CRC32;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.SYNC;

/** The computer's folder lock covers the entire load, stage, checkpoint and commit sequence. */
final class DiskStore {
    private final Path disk;
    private final int capacity;
    private Integer current;
    private Integer staged;
    private boolean committing;

    DiskStore(Path folder, int capacity) {
        disk = folder.resolve("drive.ocdisk");
        this.capacity = capacity;
    }

    static int checksum(byte[] image) {
        var crc = new CRC32();
        crc.update(image);
        return (int) crc.getValue();
    }

    // A pending write is valid only for the disk it was prepared to replace.
    private Path pending() {
        return disk.resolveSibling("drive.ocdisk.pending-" + (current == null ? "new" : Integer.toHexString(current)));
    }

    byte[] load(Integer expectedCrc) throws IOException {
        byte[] image = read(disk);
        current = image == null ? null : checksum(image);
        if (expectedCrc != null && !expectedCrc.equals(current)) {
            // The machine checkpoint may have been published just before an interruption.
            return publish(expectedCrc);
        }
        discardPending();
        return image == null ? new byte[capacity] : image;
    }

    void stage(byte[] image) throws IOException {
        if (image.length != capacity) throw new IOException("Invalid drive image length");
        if (committing) commit(); // Preserve the last published checkpoint before preparing another.
        var existing = verifyCurrent();
        if (staged != null) discardPending(); // The previous machine checkpoint failed to publish.
        if (Arrays.equals(existing, image)) return;
        try (var out = Files.newOutputStream(pending(), CREATE_NEW, SYNC)) {
            staged = checksum(image);
            out.write(image);
        }
    }

    void commit() throws IOException {
        if (staged == null) return;
        committing = true;
        publish(staged);
        staged = null;
        committing = false;
    }

    private byte[] publish(int expectedCrc) throws IOException {
        byte[] image = read(pending());
        if (image == null || checksum(image) != expectedCrc) throw new IOException("Missing or damaged drive image");
        verifyCurrent();
        Files.move(pending(), disk, ATOMIC_MOVE, REPLACE_EXISTING);
        current = expectedCrc;
        return image;
    }

    private byte[] verifyCurrent() throws IOException {
        byte[] image = read(disk);
        if (!Objects.equals(current, image == null ? null : checksum(image)))
            throw new IOException("Drive changed outside this session");
        return image;
    }

    private void discardPending() throws IOException {
        if (regularFile(pending())) Files.delete(pending());
        staged = null;
    }

    private static boolean regularFile(Path path) throws IOException {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false;
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Expected a regular file: " + path);
        return true;
    }

    private byte[] read(Path path) throws IOException {
        if (!regularFile(path)) return null;
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = new byte[capacity];
            if (in.readNBytes(bytes, 0, capacity) != capacity || in.read() != -1)
                throw new IOException("Invalid drive size: " + path);
            return bytes;
        }
    }
}
