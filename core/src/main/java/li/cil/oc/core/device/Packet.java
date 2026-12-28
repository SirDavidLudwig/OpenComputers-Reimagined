package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.network.ComponentNetwork.Node;

import li.cil.oc.core.runtime.Signal;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/** All routes of one transmission share delivery history, but have separate hop budgets. */
record Packet(UUID destination, int port, Object[] data, int size, int hops, Set<UUID> visited) {
    static final int MAX_BYTES = 8192;
    static final int MAX_PARTS = 8;
    static final int HOPS = 5;

    interface Receiver {
        void receive(Packet packet, double distance);
    }

    static Packet create(UUID source, UUID destination, int port, Arguments args, int offset) {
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
        var packet = new Packet(destination, port, message, MAX_BYTES - remaining, HOPS, new LinkedHashSet<>());
        packet.visit(source);
        return packet;
    }

    boolean visit(UUID id) { return visited.add(id); }
    Packet hop() { return new Packet(destination, port, data, size, hops - 1, visited); }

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
        // Bound checkpoint size even for a broadcast on a very large network.
        out.writeShort(Math.min(visited.size(), 256));
        int count = 0;
        for (var address : visited) {
            if (count++ == 256) break;
            out.writeLong(address.getMostSignificantBits());
            out.writeLong(address.getLeastSignificantBits());
        }
    }

    static Packet read(DataInputStream in) throws IOException {
        int hops = in.readUnsignedByte();
        String target = in.readUTF();
        var args = Signal.read(in, MAX_BYTES).arguments();
        int port = args.checkInteger(1);
        if (hops >= HOPS || port < 0 || port > 65535 || args.count() < 3) throw new IOException("Invalid packet");
        var packet = create(UUID.fromString(args.checkString(0)), target.isEmpty() ? null : UUID.fromString(target), port, args, 3);
        int count = in.readUnsignedShort();
        if (count > 256) throw new IOException("Invalid packet history");
        for (int i=0;i<count;i++) packet.visit(new UUID(in.readLong(), in.readLong()));
        return new Packet(packet.destination, port, packet.data, packet.size, hops, packet.visited);
    }

    void wire(Node source) {
        for (var peer : source.peers(Receiver.class)) peer.receive(this, 0);
    }
}
