package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InternetCardTest implements InternetCard.Access, CallContext {
    private int opened, closed;
    private final Set<java.util.function.Consumer<CallContext>> hooks = new HashSet<>();
    public void onShutdown(java.util.function.Consumer<CallContext> hook) { hooks.add(hook); }
    public void cancelShutdown(java.util.function.Consumer<CallContext> hook) { hooks.remove(hook); }
    private final Set<URI> allowed = Set.of(URI.create("https://example.test"),URI.create("tcp://example.test:9"));
    private final Component<InternetCard> card = new Component<>(InternetCard.TYPE,new InternetCard(this));
    public boolean signal(String name,Object... args) { return false; }
    public Set<URI> origins() { return allowed; }
    public InternetCard.Connection open(URI uri,String method,Map<String,String> headers,byte[] body) {
        opened++;
        return new InternetCard.Connection() {
            public boolean connected() { return true; }
            public Object[] response() { return new Object[]{200,"OK",Map.of()}; }
            public byte[] read(int limit) { return new byte[limit]; }
            public int write(byte[] data) { return data.length; }
            public void close() { closed++; }
        };
    }

    @Test void cleanupFollowsTheLastHandle() throws Exception {
        var id = card.invoke("connect",this,"example.test:9")[0];
        assertEquals(1,hooks.size());
        card.invoke("close",this,id);
        assertTrue(hooks.isEmpty());
        card.invoke("connect",this,"example.test:9");
        hooks.iterator().next().accept(this);
        assertEquals(2,closed);
        assertTrue(hooks.isEmpty());
        card.invoke("connect",this,"example.test:9");
        card.device().removed();
        assertEquals(3,closed);
        assertTrue(hooks.isEmpty());
    }

    @Test void restrictiveOriginsAndLimits() throws Exception {
        for (String url : new String[]{"http://example.test","https://example.test:99","https://example.test@elsewhere.test",
                "https://example.test.invalid","https://example.test#secret","tcp://example.test:9","bad uri"})
            assertNull(card.invoke("request",this,url)[0]);
        assertNull(card.invoke("connect",this,"example.test:8")[0]);
        assertNull(card.invoke("request",this,"https://example.test",null,Map.of("Host","localhost"))[0]);
        assertEquals(0,opened);
        var ids = new HashSet<Object>();
        for(int i=0;i<4;i++) assertTrue(ids.add(card.invoke("request",this,"https://example.test/a?q=1")[0]));
        assertEquals(4,opened);
        assertNull(card.invoke("connect",this,"example.test",9)[0]);
        var id = ids.iterator().next();
        assertEquals(8192,((byte[])card.invoke("read",this,id,Integer.MAX_VALUE)[0]).length);
        assertEquals(200,card.invoke("response",this,id)[0]);
        assertNull(card.invoke("write",this,id,"foo")[0]);
        card.invoke("close",this,id);
        assertNull(card.invoke("read",this,id)[0]);
        var socket = card.invoke("connect",this,"example.test",9)[0];
        assertNotEquals(socket,id);
        assertEquals(true,card.invoke("finishConnect",this,socket)[0]);
        assertEquals(3,card.invoke("write",this,socket,"foo")[0]);
        card.device().removed();
        card.device().removed();
        assertEquals(opened,closed);
    }
}
