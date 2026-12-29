package li.cil.oc;

import com.sun.net.httpserver.HttpServer;
import li.cil.oc.core.device.InternetCard;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.world.level.block.entity.InternetAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class InternetAccessTest {
    private final CallContext guest = (n,a) -> true;
    private final byte[] payload = new byte[]{0,1,-1,4};
    private Component<InternetCard> card;

    private byte[] read(Object id) throws Exception {
        var result = new ByteArrayOutputStream();
        while (true) {
            var chunk = card.invoke("read",guest,id,2);
            if (chunk[0] == null) {
                assertEquals(1,chunk.length);
                return result.toByteArray();
            }
            var data = (byte[])chunk[0];
            assertTrue(data.length <= 2);
            if (data.length == 0) Thread.sleep(2);
            result.write(data);
        }
    }

    @Test void httpOnlyAllowsConfiguredOriginAndDoesNotFollowRedirects() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String origin = "http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/echo", exchange -> {
            var bytes = exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("X-Test",exchange.getRequestHeaders().getFirst("X-Test"));
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("POST") ? 201 : 405,bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location","/echo");
            exchange.sendResponseHeaders(302,-1);
            exchange.close();
        });
        server.start();
        try (var access = new InternetAccess(origin)) {
            card = new Component<>(InternetCard.TYPE,new InternetCard(access));
            assertEquals(true,card.invoke("isHttpEnabled",guest)[0]);
            assertEquals(false,card.invoke("isTcpEnabled",guest)[0]);
            for (String url : new String[]{"file:///tmp/","http://127.0.0.1/",origin+"@localhost",origin+".invalid",origin.replace("http","https")})
                assertNull(card.invoke("request",guest,url)[0]);
            assertNull(card.invoke("connect",guest,"127.0.0.1",server.getAddress().getPort())[0]);
            var id = card.invoke("request",guest,origin+"/echo",payload,Map.of("X-Test","ok"))[0];
            assertArrayEquals(payload,read(id));
            var response = card.invoke("response",guest,id);
            assertEquals(201,response[0]);
            assertEquals(java.util.List.of("ok"),((Map<?,?>)response[2]).get("x-test"));
            card.invoke("close",guest,id);
            assertNull(card.invoke("read",guest,id)[0]);
            var redirect = card.invoke("request",guest,origin+"/redirect")[0];
            assertEquals(0,read(redirect).length);
            assertEquals(302,card.invoke("response",guest,redirect)[0]);
            card.device().removed();
        } finally { server.stop(0); }
    }

    @Test void tcpRoundTripAndUnplug() throws Exception {
        try (var listener = new ServerSocket()) {
            listener.bind(new InetSocketAddress("127.0.0.1",0));
            listener.setSoTimeout(5000);
            String address="127.0.0.1:"+listener.getLocalPort();
            try (var access = new InternetAccess("tcp://"+address)) {
                card = new Component<>(InternetCard.TYPE,new InternetCard(access));
                assertNull(card.invoke("request",guest,"http://"+address)[0]);
                assertNull(card.invoke("connect",guest,address+"/path")[0]);
                var id=card.invoke("connect",guest,address)[0];
                try (var peer=listener.accept()) {
                    peer.setSoTimeout(5000);
                    while (!Boolean.TRUE.equals(card.invoke("finishConnect",guest,id)[0])) Thread.sleep(2);
                    assertEquals(payload.length,card.invoke("write",guest,id,payload)[0]);
                    assertArrayEquals(payload,peer.getInputStream().readNBytes(payload.length));
                    peer.getOutputStream().write(payload);
                    peer.shutdownOutput();
                    assertArrayEquals(payload,read(id));
                    card.device().removed();
                    assertEquals(-1,peer.getInputStream().read());
                }
            }
        }
    }
}
