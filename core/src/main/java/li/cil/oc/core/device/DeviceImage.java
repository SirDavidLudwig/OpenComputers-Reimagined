package li.cil.oc.core.device;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;

/** Versioned device data with a trailing CRC for accidental corruption. */
public final class DeviceImage {
    private DeviceImage() {}
    @FunctionalInterface
    public interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    public static byte[] encode(int format, Writer writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var crc = new CRC32();
        var out = new DataOutputStream(new CheckedOutputStream(bytes, crc));
        out.writeInt(format);
        writer.write(out);
        out.writeInt((int) crc.getValue());
        return bytes.toByteArray();
    }

    public static DataInputStream open(int format, byte[] image) throws IOException {
        int length = image.length - Integer.BYTES;
        if (length < Integer.BYTES) throw new IOException("Truncated device image");
        var crc = new CRC32();
        crc.update(image, 0, length);
        if ((int) crc.getValue() != ByteBuffer.wrap(image).getInt(length)) throw new IOException("Damaged device image");
        var in = new DataInputStream(new ByteArrayInputStream(image, 0, length));
        if (in.readInt() != format) throw new IOException("Unknown device image format");
        return in;
    }

    public static byte[] read(DataInputStream in, int length, int limit) throws IOException {
        if (length < 0 || length > limit || length > in.available()) throw new IOException("Invalid data length");
        return in.readNBytes(length);
    }
}
