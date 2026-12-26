package li.cil.oc.core.device;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.CRC32;

import static li.cil.oc.core.device.Drive.SECTOR;

/** OCF1's live index. File payloads stay on the medium, even while rearranging extents. */
final class VolumeStorage {
    private final BlockDevice device;
    private final Block[] slots;
    private int free = 1;
    private final ByteBuffer zero = ByteBuffer.allocate(SECTOR);
    private final ByteBuffer scratch = ByteBuffer.allocate(SECTOR);

    VolumeStorage(BlockDevice device) {
        this.device = device;
        slots = new Block[device.capacity() / SECTOR];
    }

    ByteBuffer read(int offset, int size) {
        var result = ByteBuffer.allocate(size);
        device.read(offset, result);
        return result.flip();
    }

    void write(int offset, ByteBuffer bytes) {
        device.write(offset, bytes);
    }

    int checksum() {
        var crc = new CRC32();
        for (int start = 0; start < device.capacity(); start += SECTOR) {
            device.read(start, scratch.clear());
            crc.update(scratch.flip().position(start == 0 ? 8 : 0));
        }
        return (int) crc.getValue();
    }

    // Skip untouched sectors so clearing a sparse volume does not allocate its holes.
    void clearFrom(int offset, boolean force) {
        for (; offset < device.capacity(); offset += SECTOR) {
            device.read(offset, scratch.clear());
            if (scratch.flip().equals(zero.clear())) continue;
            if (!force) throw new IllegalArgumentException("non-empty range, use force to erase");
            device.write(offset, zero.clear());
        }
    }

    private static final class Block {
        int slot;
        Block(int slot) { this.slot = slot; }
    }

    final class Contents {
        private final ArrayList<Block> blocks = new ArrayList<>();
        private int length;

        Contents(int offset, int size) {
            length = size;
            for (int n = 0; n < size; n += SECTOR) {
                int slot = (offset + n) / SECTOR;
                blocks.add(slots[slot] = new Block(slot));
            }
        }

        int length() { return length; }

        void truncate() {
            for (var block : blocks) {
                slots[block.slot] = null;
                free = Math.min(free, block.slot);
            }
            blocks.clear();
            length = 0;
        }

        void transfer(int offset, byte[] bytes, boolean writing) {
            int end = offset + bytes.length;
            if (writing && end > length) {
                while (blocks.size() * SECTOR < end) {
                    while (slots[free] != null) free++;
                    device.write(free * SECTOR, zero.clear());
                    blocks.add(slots[free] = new Block(free));
                }
                length = end;
            }
            for (int pos = offset; pos < end;) {
                int within = pos % SECTOR;
                int size = Math.min(end - pos, SECTOR - within);
                int address = blocks.get(pos / SECTOR).slot * SECTOR + within;
                var part = ByteBuffer.wrap(bytes, pos - offset, size);
                if (writing) device.write(address, part);
                else device.read(address, part);
                pos += size;
            }
        }

        // A destination may still belong to a different open file. Swap it into our vacated slot.
        void place(int offset) {
            int target = offset / SECTOR;
            for (var block : blocks) {
                int old = block.slot;
                if (old != target) {
                    var other = slots[target];
                    if (other != null) device.read(target * SECTOR, scratch.clear());
                    device.write(target * SECTOR, read(old * SECTOR, SECTOR));
                    if (other != null) {
                        device.write(old * SECTOR, scratch.flip());
                        other.slot = old;
                    }
                    slots[old] = other;
                    slots[target] = block;
                    block.slot = target;
                    free = Math.min(free, old);
                }
                target++;
            }
        }
    }
}
