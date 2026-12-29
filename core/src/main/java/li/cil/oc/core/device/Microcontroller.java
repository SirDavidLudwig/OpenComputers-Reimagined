package li.cil.oc.core.device;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;
import li.cil.oc.core.network.ComponentNetwork.Node;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

public final class Microcontroller implements AutoCloseable {
    public interface Host {
        boolean powered();
        boolean toggle();
        String error();
        void setChanged();
    }

    private static final ComponentType<Plug> TYPE = new ComponentType<>("microcontroller",Map.of(
            "start", new Callback<>("Start the controller",(p,c,a) -> new Object[]{!p.controller.host.powered() && p.controller.host.toggle()}),
            "stop", new Callback<>("Stop the controller",(p,c,a) -> new Object[]{p.controller.host.powered() && p.controller.host.toggle()}),
            "isRunning", new Callback<>("Power state",(p,c,a) -> new Object[]{p.controller.host.powered()}),
            "lastError", new Callback<>("Last crash",(p,c,a) -> new Object[]{p.controller.host.error()}),
            "isSideOpen", new Callback<>("Outgoing packets enabled",(p,c,a) -> new Object[]{p.controller.open(a.checkInteger(0))}),
            "setSideOpen", new Callback<>("Enable outgoing packets",(p,c,a) -> {
                var device = p.controller;
                int side = a.checkInteger(0);
                boolean previous = device.open(side);
                if (a.checkBoolean(1) != previous) {
                    device.mask ^= 1 << side;
                    device.host.setChanged();
                }
                return new Object[]{previous};
            })));

    private record Plug(Microcontroller controller, int side) implements Component.Port, Packet.Receiver {
        @Override public Object owner() { return controller; }
        @Override public void receive(Packet packet, double distance) { controller.route(side,packet); }
    }

    private final Node[] sides = new Node[6];
    private final Node inside;
    private final Host host;
    private final UUID id;
    private final Packet.History history = new Packet.History();
    private final int front;
    private int mask;

    public Microcontroller(ComponentNetwork graph, UUID id, Host host, Node inside, int front, int mask) {
        this.id = id;
        this.host = host;
        this.inside = inside;
        this.front = front;
        this.mask = mask & 63;
        inside.attach(new Component<>(TYPE,new Plug(this,-1)),NETWORK);
        for (int i=0; i<6; i++) {
            var address = UUID.nameUUIDFromBytes((id + "/face/" + i).getBytes(StandardCharsets.UTF_8));
            sides[i] = graph.addNode(graph.contains(address) ? UUID.randomUUID() : address,NETWORK);
            sides[i].attach(new Component<>(TYPE,new Plug(this,i)),NETWORK);
        }
    }

    private void route(int source, Packet packet) {
        if (source == front || packet.hops() == 0 || !history.first(packet,id)) return;
        if (source >= 0) packet.hop().wire(inside);
        else for (int i=0; i<6; i++) if (i != front && open(i)) packet.hop().wire(sides[i]);
    }

    private boolean open(int side) {
        if (side < 0 || side > 5 || side == front) throw new IllegalArgumentException("invalid side");
        return (mask & (1 << side)) != 0;
    }

    public int mask() { return mask; }
    public Node side(int index) { return sides[index]; }

    @Override public void close() {
        for (var side : sides) side.remove();
    }
}
