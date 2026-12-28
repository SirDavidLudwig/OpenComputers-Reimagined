package li.cil.oc.core.runtime;

import li.cil.oc.core.device.*;
import li.cil.oc.core.network.ComponentNetwork;
import org.junit.jupiter.api.Test;

import java.util.*;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static org.junit.jupiter.api.Assertions.*;

class RelayTest {
    final ComponentNetwork graph = new ComponentNetwork();
    final WirelessNetwork air = new WirelessNetwork();
    final class Station {
        final ComponentNetwork.Node node = graph.addNode(NETWORK);
        final List<Signal> received = new ArrayList<>();
        final ComponentNetwork.Node pc = graph.addComputer(UUID.randomUUID(), (event,args) -> {
            if (event.equals("modem_message")) received.add(Signal.snapshot(event, args));
            return true;
        });
        Station() throws Exception { this(Modem.Kind.WIRED, 0); }
        Station(Modem.Kind kind, int x) throws Exception {
            Modem.attach(node, kind, air, new WirelessNetwork.Position(x,0,0));
            pc.connect(node);
            pc.invoke(node.address(), "open", 7);
        }
        void send(Object arg) throws Exception { pc.invoke(node.address(), "broadcast", 7, arg); }
    }

    Relay relay() {
        return new Relay(graph, UUID.randomUUID(), air, new WirelessNetwork.Position(15,0,0));
    }

    @Test void separatesNetworksPreservesSenderAndForwardsOnlyAfterFiveTicks() throws Exception {
        var a = new Station();
        var b = new Station();
        var c = new Station();
        var r = relay();
        a.pc.connect(r.side(0));
        b.pc.connect(r.side(1));
        c.pc.connect(r.side(2));
        assertFalse(a.pc.canReach(b.pc.address()));
        byte[] payload = {42};
        a.pc.invoke(a.node.address(),"send",b.node.address().toString(),7,payload);
        payload[0] = 0;
        for (int i = 0; i < 4; i++) r.tick();
        assertTrue(b.received.isEmpty());
        r.tick();
        assertEquals(1,b.received.size());
        var args = b.received.getFirst().arguments();
        assertEquals(a.node.address().toString(),args.checkString(1));
        assertEquals(42,args.checkByteArray(4)[0]);
        assertTrue(c.received.isEmpty());
    }

    @Test void bridgesRadioInBothDirectionsAndDebitsOnlyRadioTransmissions() throws Exception {
        var near = new Station(Modem.Kind.WIRELESS_1,0);
        var far = new Station(Modem.Kind.WIRELESS_1,30);
        var left = new Station();
        var right = new Station();
        var r = relay();
        r.radio(1);
        left.pc.connect(r.side(0));
        right.pc.connect(r.side(3));
        var address = r.side(0).address();
        r.power().configure(600,0.8,false);
        left.send("from cable");
        for (int i=0;i<5;i++) r.tick();
        assertEquals(0,r.power().stored());
        assertEquals(15,near.received.getFirst().arguments().checkDouble(3));
        assertEquals(1,far.received.size());
        left.send("no charge");
        for (int i=0;i<5;i++) r.tick();
        assertEquals(1,far.received.size());
        assertEquals(2,right.received.size());
        r.power().charge(2);
        near.send("repeat");
        for (int i=0;i<5;i++) r.tick();
        assertEquals(2,far.received.size());
        assertEquals(1,near.received.size());
        assertEquals(false,left.pc.invoke(address,"setRepeater", false)[0]);
        near.send("only cable");
        for (int i=0;i<5;i++) r.tick();
        assertEquals(2,far.received.size());
        assertEquals(4,right.received.size());
        assertEquals(16.0,left.pc.invoke(address,"setStrength", 400)[0]);
        r.radio(0);
        near.send("unplugged");
        assertEquals(0,r.queued());
        r.close();
        assertFalse(left.pc.canReach(address));
    }

    @Test void resumePreservesQueueOrderCooldownRepeaterAndPower() throws Exception {
        var a = new Station();
        var b = new Station();
        var r = relay();
        r.radio(2);
        r.power().configure(600,51,false);
        a.pc.connect(r.side(0));
        a.pc.invoke(r.side(0).address(),"setStrength", 90);
        a.pc.invoke(r.side(0).address(),"setRepeater",false);
        a.send("first");
        a.send("second");
        r.tick();
        var state = r.save();
        r.close();
        var loaded = relay();
        loaded.radio(2);
        loaded.restore(state);
        b.pc.connect(loaded.side(1));
        assertEquals(90.0,b.pc.invoke(loaded.side(1).address(),"getStrength")[0]);
        assertEquals(false,b.pc.invoke(loaded.side(1).address(),"isRepeater")[0]);
        for(int i=0;i<3;i++) loaded.tick();
        assertTrue(b.received.isEmpty());
        loaded.tick();
        assertEquals("first",b.received.getFirst().arguments().checkString(4));
        assertEquals(46.5,loaded.power().stored());
        assertThrows(java.io.IOException.class, () -> loaded.restore(Arrays.copyOf(state,state.length-1)));
        assertEquals(1,loaded.queued());
        for(int i=0;i<5;i++) loaded.tick();
        assertEquals("second",b.received.getLast().arguments().checkString(4));
    }

    @Test void linkedPairsCrossWorldsButNeverLeakToOtherChannelsOrWires() throws Exception {
        var links = new TunnelNetwork();
        var channel = UUID.randomUUID();
        var a = graph.addNode(NETWORK);
        var other = new ComponentNetwork();
        var b = other.addNode(NETWORK);
        var c = other.addNode(NETWORK);
        var sender = graph.addComputer(UUID.randomUUID(),(name,args) -> true);
        var events = new ArrayList<Signal>();
        var receiver = other.addComputer(UUID.randomUUID(),(name,args) -> {
            if (name.equals("modem_message")) events.add(Signal.snapshot(name,args));
            return true;
        });
        links.attach(a,channel);
        links.attach(b,channel);
        links.attach(c,UUID.randomUUID());
        sender.connect(a);
        receiver.connect(b);
        receiver.connect(c);
        assertEquals("tunnel",sender.type(a.address()).name());
        assertEquals(channel.toString(),sender.invoke(a.address(),"getChannel")[0]);
        sender.invoke(a.address(),"send", "hello");
        assertEquals(1,events.size());
        var args = events.getFirst().arguments();
        assertEquals(0,args.checkInteger(2));
        assertEquals("hello",args.checkString(4));
        b.remove();
        sender.invoke(a.address(),"send",42);
        assertEquals(1,events.size());
        assertThrows(IllegalArgumentException.class, () -> sender.invoke(a.address(),"send",new byte[8193]));
    }

    @Test void linkedRelaysChargeForSendingAndPreservePorts() throws Exception {
        var a = new Station();
        var b = new Station();
        var left = relay();
        var right = relay();
        a.pc.connect(left.side(0));
        b.pc.connect(right.side(1));
        var links = new TunnelNetwork();
        var channel = UUID.randomUUID();
        left.link(links,channel);
        right.link(links,channel);
        left.power().configure(600,101,false);
        for (int i=0;i<2;i++) {
            a.send("x".repeat(32));
            for(int j=0;j<5;j++) left.tick();
            for(int j=0;j<5;j++) right.tick();
        }
        assertEquals(1,b.received.size());
        assertEquals(0,left.power().stored());
        assertEquals(0,left.queued());
        assertEquals(7,b.received.getFirst().arguments().checkInteger(2));
        left.power().charge(300);
        right.link(links,null);
        a.send("not connected");
        for(int j=0;j<5;j++) left.tick();
        assertEquals(0,right.queued());
    }

    @Test void multiplePlugsOnOneBusCountOnceAndUnloadedRelaysPause() throws Exception {
        var r = relay();
        var a = new Station();
        var b = new Station();
        a.pc.connect(r.side(1));
        a.pc.connect(r.side(0));
        b.pc.connect(r.side(2));
        assertEquals(1,Collections.frequency(a.pc.components().values(), "relay"));
        var dirty = new java.util.concurrent.atomic.AtomicInteger();
        r.onChanged(dirty::incrementAndGet);
        a.send(42);
        assertTrue(dirty.get() > 0);
        r.active(false);
        for (int i=0;i<6;i++) r.tick();
        a.send(43);
        assertEquals(1,r.queued());
        assertTrue(b.received.isEmpty());
        r.active(true);
        a.pc.disconnect(r.side(1));
        assertEquals(1,Collections.frequency(a.pc.components().values(), "relay"));
        for (int i=0;i<5;i++) r.tick();
        assertEquals(1,b.received.size());
    }

    @Test void savedParallelQueuesStillDeliverOnlyOnceAfterReload() throws Exception {
        var a = new Station();
        var b = new Station();
        var first = relay();
        var second = relay();
        a.pc.connect(first.side(0));
        a.pc.connect(second.side(0));
        b.pc.connect(first.side(1));
        b.pc.connect(second.side(1));
        a.send(123);
        first.restore(first.save());
        second.restore(second.save());
        for (int i=0;i<5;i++) { first.tick(); second.tick(); }
        assertEquals(1,b.received.size());
    }

    @Test void clonedRelayGetsIndependentPlugsAndKeepsTheOriginalOnline() throws Exception {
        var id = UUID.randomUUID();
        var original = new Relay(graph,id,air,new WirelessNetwork.Position(0,0,0));
        var copy = new Relay(graph,id,air,new WirelessNetwork.Position(2,0,0));
        assertNotEquals(original.side(0).address(),copy.side(0).address());
        var a = new Station();
        var b = new Station();
        a.pc.connect(original.side(0));
        original.side(1).connect(copy.side(0));
        b.pc.connect(copy.side(1));
        a.send(42);
        for(int i=0;i<10;i++) { original.tick(); copy.tick(); }
        assertEquals(1,b.received.size());
        copy.close();
        assertTrue(a.pc.canReach(original.side(0).address()));
    }

    @Test void boundedFifoAndUpgrades() throws Exception {
        var a = new Station();
        var b = new Station();
        var r = relay();
        a.pc.connect(r.side(2));
        b.pc.connect(r.side(4));
        for (int i = 0; i < 22; i++) a.send(i);
        assertEquals(20,r.queued());
        for (int i = 0; i < 5; i++) r.tick();
        assertEquals(1,b.received.size());
        r.upgrades(3,6,3);
        assertEquals(1,r.delay());
        assertEquals(7,r.batch());
        for (int i = 22; i < 60; i++) a.send(i);
        assertEquals(50,r.queued());
        r.tick();
        assertEquals(8,b.received.size());
        r.upgrades(0,0,0);
        assertEquals(43,r.queued());
        for (int i = 0; i < 215; i++) r.tick();
        assertEquals(51,b.received.size());
        assertEquals(22,b.received.get(20).arguments().checkInteger(4));
    }

    @Test void limitsHopsAndSuppressesCyclesAndParallelCopiesWithoutMergingDistinctSends() throws Exception {
        var a = new Station();
        var b = new Station();
        var c = new Station();
        var chain = new ArrayList<Relay>();
        var last = a.pc;
        for (int i = 0; i < 6; i++) {
            var r = relay();
            last.connect(r.side(0));
            chain.add(r);
            last = r.side(1);
            if (i == 4) last.connect(b.pc);
        }
        last.connect(c.pc);
        var parallel = relay();
        parallel.side(0).connect(a.pc);
        parallel.side(1).connect(chain.getFirst().side(1));
        chain.add(parallel);
        a.send(1);
        a.send(1);
        for (int i = 0; i < 60; i++) chain.forEach(Relay::tick);
        assertEquals(2,b.received.size());
        assertTrue(a.received.isEmpty() && c.received.isEmpty());
        assertTrue(chain.stream().allMatch(r -> r.queued() == 0));
    }

    @Test void secondaryWireOnlyCarriesThisCardsPacketsAndFollowsRemoval() throws Exception {
        var a = new Station();
        var b = new Station();
        var local = new Station();
        local.pc.connect(a.pc);
        var card = (Modem) a.pc.device(a.node.address());
        card.patch(graph, b.pc);
        assertFalse(b.pc.canReach(a.pc.address()));
        assertEquals(Map.of(b.node.address(),"modem"), b.pc.components());
        a.send("out");
        local.send("local");
        b.send("in");
        assertEquals(1, b.received.size());
        assertEquals(2, a.received.size());
        assertEquals(1, local.received.size());
        card.patch(graph, null);
        a.send("unplugged");
        assertEquals(1, b.received.size());
        card.patch(graph, b.pc);
        a.node.remove();
        assertEquals(2, b.pc.connected().size());
    }
}
