package li.cil.oc.core.device;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RadioTest {
    @Test void hostCanRegisterAndRemoveReceivers() throws Exception {
        var air = new WirelessNetwork();
        int[] hits = {0};
        class Host implements WirelessNetwork.Radio {
            final int x;
            Host(int x) { this.x = x; }
            public WirelessNetwork.Position position() { return new WirelessNetwork.Position(x,0,0); }
            public int range() { return 3; }
            public boolean accepts(java.util.UUID id,int port) { return id==null; }
            public void receive(Packet packet,double distance) { hits[0]++; }
        }
        var receiver = new Host(3);
        var packet = Packet.create(java.util.UUID.randomUUID(),null,1,new li.cil.oc.core.component.Arguments("nanomachines"),0);
        air.join(receiver);
        air.send(new Host(-1),5,packet);
        assertEquals(0,hits[0]);
        air.send(new Host(0),5,packet);
        assertEquals(1,hits[0]);
        air.leave(receiver);
        air.send(new Host(0),5,packet);
        assertEquals(1,hits[0]);
    }
}
