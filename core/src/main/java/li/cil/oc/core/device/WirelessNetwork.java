package li.cil.oc.core.device;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Radio medium shared by hosts in one world on the same simulation thread. */
public final class WirelessNetwork {
    @FunctionalInterface public interface Hardness { double at(int x, int y, int z); }

    private final Hardness hardness;
    public WirelessNetwork() { this(null); }
    public WirelessNetwork(Hardness hardness) { this.hardness = hardness; }

    public record Position(int x, int y, int z) {
        private Cell cell() { return new Cell(x >> 7, z >> 7); }
    }

    private record Cell(int x, int z) {}
    private final Map<Cell, Set<Modem>> cells = new HashMap<>();

    void join(Modem modem) {
        cells.computeIfAbsent(modem.position.cell(), key -> new LinkedHashSet<>()).add(modem);
    }

    void leave(Modem modem) {
        var key = modem.position.cell();
        var radios = cells.get(key);
        if (radios != null && radios.remove(modem) && radios.isEmpty()) cells.remove(key);
    }

    // Trace between block centers. Crossing a corner enters the diagonal voxel only.
    private boolean clear(Position from, Position to, double remaining) {
        if (hardness == null) return true;
        int x = from.x, y = from.y, z = from.z;
        int dx = to.x - x, dy = to.y - y, dz = to.z - z;
        while (true) {
            double tx = dx == 0 ? Double.POSITIVE_INFINITY : (Math.abs(x - from.x) + 0.5) / Math.abs(dx);
            double ty = dy == 0 ? Double.POSITIVE_INFINITY : (Math.abs(y - from.y) + 0.5) / Math.abs(dy);
            double tz = dz == 0 ? Double.POSITIVE_INFINITY : (Math.abs(z - from.z) + 0.5) / Math.abs(dz);
            double next = Math.min(tx, Math.min(ty, tz));
            if (tx == next) x += Integer.signum(dx);
            if (ty == next) y += Integer.signum(dy);
            if (tz == next) z += Integer.signum(dz);
            if (x == to.x && y == to.y && z == to.z) return true;
            double cost = hardness.at(x, y, z);
            if (!(cost >= 0) || (remaining -= cost) <= 0) return false;
        }
    }

    void route(Modem sender, double strength, UUID destination, int port, Map<Modem, Double> routes) {
        var from = sender.position;
        var center = from.cell();
        int radius = (int) Math.ceil(strength / 128);
        for (int x = center.x - radius; x <= center.x + radius; x++) {
            for (int z = center.z - radius; z <= center.z + radius; z++) {
                var radios = cells.get(new Cell(x, z));
                if (radios == null) continue;
                for (var peer : radios) {
                    if (peer == sender || routes.containsKey(peer) || !peer.accepts(destination, port)) continue;
                    var to = peer.position;
                    double dx = (double) to.x - from.x, dy = (double) to.y - from.y, dz = (double) to.z - from.z;
                    double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (distance > 0 && distance <= peer.kind.range && distance - 1 < strength
                            && clear(from, to, strength - (distance - 1)))
                        routes.put(peer, distance);
                }
            }
        }
    }
}
