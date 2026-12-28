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
public final class WiredModem implements Component.Detachable {
    private static final int MAX_BYTES = 8192;
    private static final int MAX_PARTS = 8;
    private static final int MAX_PORTS = 16;
    public static final ComponentType<WiredModem> TYPE = new ComponentType<>("modem", Map.of(
            "isWired", new Callback<>("Wired transport", (d,c,a) -> new Object[]{true}),
            "isWireless", new Callback<>("Wireless transport", (d,c,a) -> new Object[]{false}),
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
                    d.send(UUID.fromString(a.checkString(0)), port(a, 1), a, 2)),
            "broadcast", new Callback<>("Send to port on all peers", (d,c,a) -> d.send(null, port(a, 0), a, 1))
    ));

    private final ComponentNetwork.Node node;
    private final Map<Integer, CallContext> ports = new HashMap<>();
    @Override public void detach(CallContext caller) {
        release.accept(caller);
        caller.cancelShutdown(release);
    }

    private final Consumer<CallContext> release = caller -> ports.values().removeIf(owner -> owner == caller);

    public WiredModem(ComponentNetwork.Node node) {
        this.node = Objects.requireNonNull(node);
    }

    private String wakeMessage;
    private boolean fuzzy;

    private Object[] wakeSettings() { return new Object[]{wakeMessage, fuzzy}; }

    private Object[] setWake(Arguments args) {
        var old = wakeSettings();
        String message = args.isDefined(0) ? args.checkString(0) : null;
        if (message != null && message.getBytes(UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("wake message too large");
        fuzzy = args.isDefined(1) ? args.checkBoolean(1) : fuzzy;
        wakeMessage = message;
        return old;
    }

    private void wake(Object[] message) {
        if (wakeMessage == null || message.length < 4 || (!fuzzy && message.length != 4)) return;
        var first = message[3] instanceof byte[] bytes ? new String(bytes, UTF_8) : message[3];
        if (wakeMessage.equals(first)) node.observers().forEach(CallContext::start);
    }

    private static int port(Arguments args, int index) {
        int port = args.checkInteger(index);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("invalid port");
        return port;
    }

    private Object[] open(CallContext caller, int port) {
        if (ports.containsKey(port)) return new Object[]{false};
        if (ports.size() >= MAX_PORTS) return new Object[]{null, "too many open ports"};
        caller.onShutdown(release);
        ports.put(port, caller);
        return new Object[]{true};
    }

    private Object[] send(UUID destination, int port, Arguments args, int offset) {
        int count = args.count() - offset;
        if (count > MAX_PARTS) throw new IllegalArgumentException("too many packet parts");
        Object[] message = new Object[3 + count];
        message[0] = node.address().toString();
        message[1] = port;
        message[2] = 0.0;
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
        node.emitAtPeers(WiredModem.class, peer -> {
            if (destination != null && !destination.equals(peer.node.address())) return false;
            peer.wake(message);
            return peer.ports.containsKey(port);
        }, "modem_message", message);
        return new Object[]{true};
    }

    public int[] openPorts(CallContext owner) {
        return ports.entrySet().stream().filter(e -> e.getValue() == owner).mapToInt(Map.Entry::getKey).toArray();
    }
}
