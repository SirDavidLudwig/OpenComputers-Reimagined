package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static org.junit.jupiter.api.Assertions.*;

class MicrocontrollerTest {
    @Test void isolateFacesAndRoutePackets() throws Exception {
        var graph = new ComponentNetwork();
        var host = new Microcontroller.Host() {
            boolean powered;
            public boolean powered() { return powered; }
            public boolean toggle() { powered = !powered; return true; }
            public String error() { return ""; }
            public void setChanged() {}
        };
        var inside = graph.addNode(NETWORK);
        var device = new Microcontroller(graph,UUID.randomUUID(),host,inside,2,63);
        var calls = graph.addComputer(UUID.randomUUID(),(n,a)->true);
        calls.connect(inside);
        var log = new ArrayList<Integer>();
        var outside = graph.addNode(NETWORK);
        for (int i : new int[]{1,3,6}) {
            var receiver = graph.addNode(NETWORK);
            receiver.attach(new Component<>(new ComponentType<Packet.Receiver>("probe", Map.of()),
                    (p,d) -> log.add(i)),NETWORK);
            receiver.connect(i==6 ? inside : device.side(i));
            if (i==1) outside.connect(receiver);
        }
        var id = inside.address();
        assertTrue(calls.components().containsValue("microcontroller"));
        assertEquals(1,calls.components().values().stream().filter("probe"::equals).count());
        assertEquals(true,calls.invoke(id,"start")[0]);
        assertEquals(false,calls.invoke(id,"start")[0]);
        assertEquals(true,calls.invoke(id,"setSideOpen",1,false)[0]);
        assertThrows(IllegalArgumentException.class,()->calls.invoke(id,"isSideOpen",2));
        var packet = Packet.create(UUID.randomUUID(),null,22,new Arguments(),0);
        var source = graph.addNode(NETWORK);
        source.connect(inside);
        packet.wire(source);
        assertEquals(java.util.Set.of(3,6),java.util.Set.copyOf(log));
        log.clear();
        outside.connect(device.side(1));
        Packet.create(UUID.randomUUID(),null,22,new Arguments(),0).wire(outside);
        assertEquals(java.util.List.of(1,6),log.stream().sorted().toList());
        assertFalse(device.side(3).connected().contains(inside));
        device.close();
        assertEquals(1,outside.peers(Packet.Receiver.class).size());
    }
}
