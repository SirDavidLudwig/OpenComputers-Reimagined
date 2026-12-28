package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Attach on a network-reachable node with neighbor-only component visibility. */
public sealed class Modem implements Component.Shared, Component.NodeListener,
        Component.DeviceInfo permits WiredModem {
    private static final int MAX_BYTES = 8192;
    private static final int MAX_PARTS = 8;

    public static final ComponentType<Modem> TYPE = new ComponentType<>("modem", Map.of(
            "isWired", new Callback<>("Wired transport", (d,c,a) -> new Object[]{d.kind != Kind.WIRELESS_1}),
            "isWireless", new Callback<>("Wireless transport", (d,c,a) -> new Object[]{d.kind != Kind.WIRED}),
            "getWakeMessage", new Callback<>("Wake message and fuzzy matching", (d,c,a) -> d.wakeSettings()),
            "setWakeMessage", new Callback<>("Replace or clear the wake message", (d,c,a) -> d.setWake(a)),
            "maxPacketSize", new Callback<>("Payload byte limit", (d,c,a) -> new Object[]{MAX_BYTES}),
            "open", new Callback<>("Listen on a port", (d,c,a) -> d.open(c, port(a, 0))),
            "isOpen", new Callback<>("Check listener", (d,c,a) -> new Object[]{d.ports.containsKey(port(a, 0))}),
            "close", new Callback<>("Close one port or all", (d,c,a) -> {
                if (a.count() > 0) return new Object[]{d.ports.remove(port(a, 0)) != null};
                boolean changed = !d.ports.isEmpty();
                d.ports.clear();
                return new Object[]{changed};
            }),
            "send", new Callback<>("Send to address and port", (d,c,a) ->
                    d.send(c, UUID.fromString(a.checkString(0)), port(a, 1), a, 2)),
            "broadcast", new Callback<>("Send to port on all peers", (d,c,a) -> d.send(c, null, port(a, 0), a, 1))
    ));

    private static final ComponentType<Modem> RADIO;
    static {
        var methods = new HashMap<>(TYPE.methods());
        methods.put("getStrength", new Callback<>("Transmit range", (d,c,a) -> new Object[]{d.strength}));
        methods.put("setStrength", new Callback<>("Set transmit range", (d,c,a) -> {
            double strength = a.checkDouble(0);
            if (Double.isNaN(strength)) throw new IllegalArgumentException("invalid strength");
            d.strength = Math.clamp(strength, 0, d.kind.range);
            d.save();
            return new Object[]{d.strength};
        }));
        RADIO = new ComponentType<>("modem", methods);
    }

    public enum Kind {
        WIRED(0, 16), WIRELESS_1(16, 1), WIRELESS_2(400, 16);
        final int range, ports;
        Kind(int range, int ports) { this.range = range; this.ports = ports; }
    }

    final Kind kind;
    final WirelessNetwork.Position position;
    private final WirelessNetwork air;
    private double strength;
    private boolean removed;

    public static Modem attach(ComponentNetwork.Node node, Kind kind, WirelessNetwork air, WirelessNetwork.Position position) {
        var modem = new Modem(node, kind, air, position);
        node.attach(new Component<>(kind == Kind.WIRED ? TYPE : RADIO, modem), li.cil.oc.core.network.Visibility.NEIGHBORS);
        return modem;
    }

    private final ComponentNetwork.Node node;
    private final Map<Integer, CallContext> ports = new HashMap<>();
    @Override public void detach(CallContext caller) {
        release.accept(caller);
        caller.cancelShutdown(release);
    }

    private final Consumer<CallContext> release = caller -> ports.values().removeIf(owner -> owner == caller);

    Modem(ComponentNetwork.Node node) {
        this(node, Kind.WIRED, null, null);
    }

    private Modem(ComponentNetwork.Node node, Kind kind, WirelessNetwork air, WirelessNetwork.Position position) {
        this.node = Objects.requireNonNull(node);
        this.kind = kind;
        strength = kind.range;
        this.air = kind == Kind.WIRED ? null : Objects.requireNonNull(air);
        this.position = kind == Kind.WIRED ? null : Objects.requireNonNull(position);
    }

    @Override public Map<String, String> deviceInfo() {
        return Map.of("class", "network", "description", air == null ? "Ethernet controller" : "Wireless ethernet controller",
                "vendor", "MightyPirates GmbH & Co. KG", "product", switch (kind) {
                    case WIRED -> "42i520 (MPN-01)";
                    case WIRELESS_1 -> "39i110 (LPPW-01)";
                    case WIRELESS_2 -> "62i230 (MPW-01)";
                }, "version", kind == Kind.WIRELESS_2 ? "2.0" : "1.0",
                "size", Integer.toString(kind.ports), "capacity", Integer.toString(MAX_BYTES),
                "width", Integer.toString(air == null ? MAX_PARTS : kind.range));
    }

    @Override public void attached() {
        if (air != null) air.join(this);
    }

    @Override public void removed() {
        removed = true;
        if (air != null) air.leave(this);
    }

    public record Settings(double strength, String wakeMessage, boolean fuzzy) {
        public Settings {
            if (!Double.isFinite(strength) || strength < 0) throw new IllegalArgumentException("invalid strength");
            if (wakeMessage != null && wakeMessage.getBytes(UTF_8).length > MAX_BYTES)
                throw new IllegalArgumentException("wake message too large");
        }
    }
    public Settings settings() { return new Settings(strength, wakeMessage, fuzzy); }

    public interface Host {
        default boolean active() { return true; }
        default void save(Settings settings) {}
        void wake();
    }

    public void configure(Settings settings, Host host) {
        this.host = Objects.requireNonNull(host);
        strength = Math.min(kind.range, settings.strength);
        wakeMessage = settings.wakeMessage;
        fuzzy = settings.fuzzy;
    }

    private void save() {
        if (host != null) host.save(settings());
    }

    private Host host;
    private String wakeMessage;
    private boolean fuzzy;

    private Object[] wakeSettings() { return new Object[]{wakeMessage, fuzzy}; }

    private Object[] setWake(Arguments args) {
        var old = wakeSettings();
        String message = args.isDefined(0) ? args.checkString(0) : null;
        var next = new Settings(strength, message, args.isDefined(1) ? args.checkBoolean(1) : fuzzy);
        fuzzy = next.fuzzy;
        wakeMessage = next.wakeMessage;
        if (host != null) host.save(next);
        return old;
    }

    private void wake(Object[] message) {
        if (wakeMessage == null || message.length < 4 || (!fuzzy && message.length != 4)) return;
        var first = message[3] instanceof byte[] bytes ? new String(bytes, UTF_8) : message[3];
        if (!wakeMessage.equals(first)) return;
        if (host != null) host.wake();
        else node.observers().forEach(CallContext::start);
    }

    private static int port(Arguments args, int index) {
        int port = args.checkInteger(index);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("invalid port");
        return port;
    }

    private Object[] open(CallContext caller, int port) {
        if (ports.containsKey(port)) return new Object[]{false};
        if (ports.size() >= kind.ports) return new Object[]{null, "too many open ports"};
        caller.onShutdown(release);
        ports.put(port, caller);
        return new Object[]{true};
    }

    private Object[] send(CallContext caller, UUID destination, int port, Arguments args, int offset) {
        int count = args.count() - offset;
        if (count > MAX_PARTS) throw new IllegalArgumentException("too many packet parts");
        Object[] message = new Object[3 + count];
        message[0] = node.address().toString();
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
            message[3 + i] = value;
        }
        if (strength > 0 && !caller.consumeEnergy(strength * 0.05))
            return new Object[]{null, "not enough energy"};

        // Prefer a cable when both transports reach the same card.
        var routes = new java.util.LinkedHashMap<Modem, Double>();
        if (kind != Kind.WIRELESS_1) {
            for (var peer : node.peers(Modem.class)) {
                if (peer.kind != Kind.WIRELESS_1 && peer.accepts(destination, port)) routes.put(peer, 0.0);
            }
        }
        if (strength > 0) air.route(this, strength, destination, port, routes);
        for (var route : routes.entrySet()) {
            var peer = route.getKey();
            if (peer.removed) continue;
            message[2] = route.getValue();
            if (peer.ports.containsKey(port)) peer.node.emit("modem_message", message);
            if (!peer.removed) peer.wake(message);
        }
        return new Object[]{true};
    }

    boolean accepts(UUID destination, int port) {
        return (destination == null || destination.equals(node.address()))
                && (ports.containsKey(port) || wakeMessage != null) && (host == null || host.active());
    }

    public int[] openPorts(CallContext owner) {
        return ports.entrySet().stream().filter(e -> e.getValue() == owner).mapToInt(Map.Entry::getKey).toArray();
    }
}
