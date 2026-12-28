package li.cil.oc.core.device;

import li.cil.oc.core.network.ComponentNetwork.Node;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** One directory per server across dimensions. Only loaded endpoints participate. */
public final class TunnelNetwork {
    interface Endpoint { void linked(Packet packet); }

    private final Map<UUID, Set<Endpoint>> channels = new HashMap<>();

    public Modem attach(Node node, UUID channel) {
        return Modem.tunnel(node, this, Objects.requireNonNull(channel));
    }

    void join(UUID channel, Endpoint endpoint) {
        channels.computeIfAbsent(channel, key -> new LinkedHashSet<>()).add(endpoint);
    }

    void leave(UUID channel, Endpoint endpoint) {
        var peers = channels.get(channel);
        if (peers != null && peers.remove(endpoint) && peers.isEmpty()) channels.remove(channel);
    }

    void send(UUID channel, Endpoint sender, Packet packet) {
        var peers = channels.get(channel);
        if (peers == null) return;
        for (var peer : List.copyOf(peers))
            if (peer != sender && peers.contains(peer)) peer.linked(packet);
    }

    static double cost(Packet packet) { return 100 + packet.size() / 32.0; }
}
