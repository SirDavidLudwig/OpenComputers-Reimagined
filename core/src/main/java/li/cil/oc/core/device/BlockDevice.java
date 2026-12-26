package li.cil.oc.core.device;

import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;

/** Fixed-size medium addressed by zero-based byte offset. Transfers consume the buffer's remaining bytes. */
public interface BlockDevice {
    int capacity();
    void read(int offset, ByteBuffer target);
    void write(int offset, ByteBuffer source);

    /** Share the writable window without changing the backing buffer's position or limit. */
    static BlockDevice wrap(ByteBuffer buffer) {
        if (buffer.isReadOnly()) throw new ReadOnlyBufferException();
        var data = buffer.slice();
        return new BlockDevice() {
            @Override public int capacity() { return data.capacity(); }
            @Override public void read(int offset, ByteBuffer target) {
                target.put(data.slice(offset, target.remaining()));
            }
            @Override public void write(int offset, ByteBuffer source) {
                data.slice(offset, source.remaining()).put(source);
            }
        };
    }
}
