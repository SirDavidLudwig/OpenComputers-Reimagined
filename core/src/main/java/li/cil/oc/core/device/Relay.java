package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.runtime.EnergyBuffer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

public final class Relay implements AutoCloseable, TunnelNetwork.Endpoint, WirelessNetwork.Radio {
    private static final ComponentType<Plug> TYPE = new ComponentType<>("relay", Map.of(
            "getStrength", new Callback<>("Radio transmit range", (p,c,a) -> new Object[]{p.relay.strength}),
            "setStrength", new Callback<>("Set radio range", (p,c,a) -> new Object[]{p.relay.strength(a.checkDouble(0))}),
            "isRepeater", new Callback<>("Repeat incoming radio traffic", (p,c,a) -> new Object[]{p.relay.repeater}),
            "setRepeater", new Callback<>("Toggle radio repeating", (p,c,a) -> new Object[]{p.relay.repeat(a.checkBoolean(0))})
    ));

    private record Plug(Relay relay, int side) implements Packet.Receiver, Component.Port {
        @Override public Object owner() { return relay; }
        @Override public void receive(Packet packet, double distance) { relay.enqueue(side, packet); }
    }

    private final WirelessNetwork air;
    private final WirelessNetwork.Position position;
    private int range;
    private double strength;
    private boolean repeater = true;
    private EnergyBuffer power = new EnergyBuffer();
    private record Pending(int source, Packet packet) {}
    private final ArrayDeque<Pending> queue = new ArrayDeque<>();
    private final Node[] sides = new Node[6];
    private final UUID id;
    private int delay = 5, batch = 1, capacity = 20, cooldown;
    private boolean closed;

    public Relay(ComponentNetwork graph, UUID id, WirelessNetwork air, WirelessNetwork.Position position) {
        while (occupied(graph,id)) id = UUID.randomUUID();
        this.id = id;
        this.air = air;
        this.position = position;
        power.configure(600, 600, true);
        for (int i = 0; i < sides.length; i++) {
            var address = address(id, i);
            var node = sides[i] = graph.addNode(address, NETWORK);
            node.attach(new Component<>(TYPE, new Plug(this, i)), NETWORK);
        }
    }

    private static UUID address(UUID id, int side) {
        return UUID.nameUUIDFromBytes((id + "/" + side).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean occupied(ComponentNetwork graph, UUID id) {
        for (int i = 0; i < 6; i++) if (graph.contains(address(id, i))) return true;
        return false;
    }

    public UUID id() { return id; }
    public Node side(int i) { return sides[i]; }

    public EnergyBuffer power() { return power; }

    private final Packet.History history = new Packet.History();
    private TunnelNetwork links;
    private UUID channel;

    public void link(TunnelNetwork network, UUID channel) {
        if (this.channel != null) links.leave(this.channel, this);
        this.channel = channel;
        links = network;
        if (channel != null && !closed) {
            radio(0);
            network.join(channel, this);
        }
    }

    @Override public void linked(Packet packet) { enqueue(-1, packet); }

    public void radio(int tier) {
        int next = switch (tier) {
            case 0 -> 0;
            case 1 -> Modem.Kind.WIRELESS_1.range;
            case 2 -> Modem.Kind.WIRELESS_2.range;
            default -> throw new IllegalArgumentException("Invalid radio tier");
        };
        if (next != 0 && channel != null) link(links, null);
        if (next == range) return;
        if (range != 0) air.leave(this);
        strength = range = next;
        if (range != 0 && !closed) air.join(this);
    }

    private boolean repeat(boolean enabled) {
        repeater = enabled;
        changed.run();
        return repeater;
    }

    private double strength(double value) {
        if (Double.isNaN(value)) throw new IllegalArgumentException("Invalid strength");
        strength = Math.clamp(value, 0, range);
        changed.run();
        return strength;
    }

    @Override public int range() { return range; }
    @Override public WirelessNetwork.Position position() { return position; }
    @Override public boolean accepts(UUID destination, int port) { return active && !closed && queued() < capacity; }
    @Override public void receive(Packet packet, double distance) { enqueue(-1, packet); }

    private static final int FORMAT = 0x524c5901;
    public byte[] save() {
        try {
            return DeviceImage.encode(FORMAT, out -> {
                out.writeDouble(strength);
                out.writeBoolean(repeater);
                power.write(out);
                out.writeByte(cooldown);
                out.writeByte(queued());
                for (var entry : queue) {
                    out.writeByte(entry.source);
                    entry.packet.write(out);
                }
            });
        } catch (IOException impossible) { throw new UncheckedIOException(impossible); }
    }

    public void restore(byte[] state) throws IOException {
        try (var in = DeviceImage.open(FORMAT, state)) {
            double savedStrength = in.readDouble();
            boolean repeat = in.readBoolean();
            var energy = EnergyBuffer.read(in);
            int ticks = in.readUnsignedByte(), count = in.readUnsignedByte();
            if (!Double.isFinite(savedStrength) || savedStrength < 0 || ticks > 5 || count > 50)
                throw new IOException("Invalid relay state");
            var pending = new ArrayDeque<Pending>();
            for (int i = 0; i < count; i++) {
                int side = in.readByte();
                if (side < -1 || side >= sides.length) throw new IOException("Invalid relay side");
                pending.add(new Pending(side, Packet.read(in)));
            }
            if (in.available() != 0) throw new IOException("Trailing relay data");
            queue.clear();
            queue.addAll(pending);
            cooldown = ticks;
            power = energy;
            strength(savedStrength);
            repeater = repeat;
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid relay packet", invalid); }
    }

    private Runnable changed = () -> {};
    private boolean active = true;
    public void onChanged(Runnable changed) { this.changed = changed; }
    public void active(boolean active) { this.active = active; }

    public void upgrades(int cpu, int ram, int disk) {
        if (cpu < 0 || cpu > 3 || ram < 0 || ram > 6 || disk < 0 || disk > 3)
            throw new IllegalArgumentException("Invalid relay hardware");
        delay = 5 - cpu * 3 / 2;
        batch = 1 + ram;
        capacity = 20 + disk * 10;
        cooldown = Math.min(cooldown, delay);
    }

    public int queued() { return queue.size(); }
    public int delay() { return delay; }
    public int batch() { return batch; }
    public int capacity() { return capacity; }

    private void enqueue(int side, Packet packet) {
        if (!active || closed || packet.hops() == 0 || queued() >= capacity || !history.first(packet, id)) return;
        if (queue.isEmpty()) cooldown = delay;
        queue.add(new Pending(side, packet.hop()));
        changed.run();
    }

    public int tick() {
        if (closed || !active || queue.isEmpty()) return 0;
        changed.run();
        if (--cooldown > 0) return 0;
        cooldown = delay;
        int count = Math.min(batch, queued());
        for (int i = 0; i < count && !closed; i++) {
            var entry = queue.remove();
            for (int j = 0; j < sides.length && !closed; j++)
                if (j != entry.source) entry.packet.wire(sides[j]);
            if (!closed && strength > 0 && (entry.source >= 0 || repeater) && power.consume(strength * 0.05))
                air.send(this, strength, entry.packet);
            if (!closed && channel != null && entry.source >= 0 && power.consume(TunnelNetwork.cost(entry.packet)))
                links.send(channel, this, entry.packet);
        }
        return count;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (channel != null) links.leave(channel, this);
        if (range != 0) air.leave(this);
        for (var side : sides) side.remove();
    }
}
