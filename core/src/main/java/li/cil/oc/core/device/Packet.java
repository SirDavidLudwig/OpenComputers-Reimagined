package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.Signal;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/** A transmission keeps its identity across routes and independently saved queues. */
public record Packet(UUID destination, int port, Object[] data, int size, int hops, UUID id) {
    static final int MAX_BYTES = 8192;
    static final int MAX_PARTS = 8;
    static final int HOPS = 5;

    interface Receiver {
        void receive(Packet packet, double distance);
    }

    public static Packet create(UUID source, UUID destination, int port, Arguments args, int offset) {
        int count = args.count() - offset;
        if (count > MAX_PARTS) throw new IllegalArgumentException("too many packet parts");
        Object[] message = new Object[3 + count];
        message[0] = source.toString();
        message[1] = port;
        int remaining = MAX_BYTES;
        for (int i = 0; i < count; i++) {
            Object value = args.checkAny(i + offset);
            remaining -= switch (value) {
                case null -> 1;
                case Boolean _ -> 1;
                case Byte _, Short _, Integer _, Long _, Float _, Double _ -> 8;
                case String s -> s.getBytes(UTF_8).length;
                case byte[] b -> b.length;
                default -> throw new IllegalArgumentException("unsupported packet value");
            };
            if (remaining < 0) throw new IllegalArgumentException("packet too large");
            message[3 + i] = value instanceof byte[] bytes ? bytes.clone() : value;
        }
        return new Packet(destination, port, message, MAX_BYTES - remaining, HOPS, UUID.randomUUID());
    }

    static final class History {
        private final LinkedHashSet<UUID> recent = new LinkedHashSet<>();

        boolean first(Packet packet, UUID receiver) {
            if (receiver.toString().equals(packet.data[0]) || !recent.add(packet.id)) return false;
            // Keep memory bounded even on a saturated network. TTL also limits older loops.
            if (recent.size() > 256) recent.removeFirst();
            return true;
        }
    }

    Packet hop() { return new Packet(destination, port, data, size, hops - 1, id); }

    Object[] message(double distance) {
        var copy = data.clone();
        copy[2] = distance;
        for (int i = 3; i < copy.length; i++) if (copy[i] instanceof byte[] bytes) copy[i] = bytes.clone();
        return copy;
    }

    void write(DataOutputStream out) throws IOException {
        out.writeByte(hops);
        out.writeUTF(destination == null ? "" : destination.toString());
        new Signal("packet", new Arguments(data)).write(out);
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    static Packet read(DataInputStream in) throws IOException {
        int hops = in.readUnsignedByte();
        String target = in.readUTF();
        var args = Signal.read(in, MAX_BYTES).arguments();
        int port = args.checkInteger(1);
        if (hops >= HOPS || port < 0 || port > 65535 || args.count() < 3) throw new IOException("Invalid packet");
        var packet = create(UUID.fromString(args.checkString(0)), target.isEmpty() ? null : UUID.fromString(target), port, args, 3);
        return new Packet(packet.destination, port, packet.data, packet.size, hops,
                new UUID(in.readLong(), in.readLong()));
    }

    void wire(Node source) {
        for (var peer : source.peers(Receiver.class)) peer.receive(this, 0);
    }
}
