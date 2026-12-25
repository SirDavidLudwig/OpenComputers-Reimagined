package li.cil.oc.standalone;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleServerTest {
    @TempDir Path folder;

    @Test
    void limitsAccessAndForwardsInputAndPowerToTheLiveMachine() throws Exception {
        try (var server = ConsoleServer.start(folder); var client = HttpClient.newHttpClient()) {
            var link = server.url();
            assertEquals("127.0.0.1", link.getHost());
            var home = link.resolve("/");
            var token = "Bearer " + link.getFragment();
            var html = request(client, home, null, null);
            assertEquals(200, html.statusCode());
            assertFalse(html.body().contains(link.getFragment()));
            assertTrue(html.body().contains("OpenComputers"));
            assertTrue(request(client, home.resolve("app.js"), null, null).body().contains("fetch("));
            assertEquals(200, request(client, home.resolve("style.css"), null, null).statusCode());
            assertEquals(404, request(client, home.resolve("computer.bin"), null, null).statusCode());
            var state = home.resolve("state");
            assertEquals(403, request(client, state, null, null).statusCode());
            assertEquals(403, request(client, home.resolve("power"), "Bearer wrong", "stop").statusCode());
            var otherSite = HttpRequest.newBuilder(home.resolve("power")).header("Authorization", token)
                    .header("Origin", "https://other.invalid").POST(HttpRequest.BodyPublishers.ofString("stop")).build();
            assertEquals(403, client.send(otherSite, HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals(405, request(client, home.resolve("power"), token, null).statusCode());
            assertEquals(400, request(client, home.resolve("power"), token, "delete").statusCode());
            assertEquals(400, request(client, home.resolve("down"), token, "99999999 -1").statusCode());
            assertEquals(413, request(client, home.resolve("paste"), token, "x".repeat(4097)).statusCode());
            assertEquals(204, request(client, home.resolve("paste"), token, "7*13").statusCode());
            assertEquals(204, request(client, home.resolve("down"), token, "13 28").statusCode());
            assertEquals(204, request(client, home.resolve("up"), token, "13 28").statusCode());
            long deadline = System.nanoTime() + 10_000_000_000L;
            while (true) {
                var response = request(client, state, token, null);
                assertEquals(200, response.statusCode());
                var view = JsonParser.parseString(response.body()).getAsJsonObject();
                assertEquals(6, view.getAsJsonObject("devices").size());
                assertEquals("", view.get("error").getAsString());
                var rows = view.getAsJsonArray("rows");
                if (rows != null && rows.toString().contains("\"text\":\"91")) break;
                assertTrue(System.nanoTime() < deadline, response.body());
                Thread.sleep(100);
            }
            var display = home.resolve("display");
            assertEquals(403, request(client, display, null, "1 3").statusCode());
            assertEquals(400, request(client, display, token, "0 2").statusCode());
            assertEquals(400, request(client, display, token, "1").statusCode());
            assertEquals(204, request(client, display, token, "1 3").statusCode());
            var changed = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertEquals(1, changed.get("screenTier").getAsInt());
            assertEquals(3, changed.get("gpuTier").getAsInt());
            assertEquals(1, changed.get("depth").getAsInt());
            assertEquals(204, request(client, home.resolve("power"), token, "stop").statusCode());
            assertTrue(request(client, state, token, null).body().contains("STOPPED"));
            assertEquals(409, request(client, home.resolve("paste"), token, "no").statusCode());
            assertEquals(204, request(client, home.resolve("power"), token, "start").statusCode());
        }
        try (var pc = Computer.open(folder)) {
            assertTrue(pc.running());
        }
    }

    private static HttpResponse<String> request(HttpClient client, URI uri, String auth, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri);
        if (auth != null) request.header("Authorization", auth);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
