package li.cil.oc.standalone;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleServerTest {
    @TempDir Path folder;

    @Test
    void publishesBoundedSpeakerHistoryAndBundledSounds() throws Exception {
        try (var server = ConsoleServer.start(folder); var client = HttpClient.newHttpClient()) {
            var home = server.url().resolve("/");
            var token = "Bearer " + server.url().getFragment();
            assertEquals(200, request(client, home.resolve("sounds/hdd_access1.ogg"), null, null).statusCode());
            assertEquals(404, request(client, home.resolve("sounds/missing.ogg"), null, null).statusCode());
            request(client, home.resolve("paste"), token, "for i=1,12 do computer.beep(440+i,0.05) end");
            request(client, home.resolve("down"), token, "13 28");
            for (int i=0; i<100; i++) {
                var state = JsonParser.parseString(request(client, home.resolve("state"), token, null).body()).getAsJsonObject();
                var feedback = state.getAsJsonObject("activity");
                assertNotNull(feedback);
                if (feedback.get("sequence").getAsLong() == 12) {
                    var tones = feedback.getAsJsonArray("tones");
                    assertEquals(8, tones.size());
                    assertEquals(452, tones.get(7).getAsJsonObject().get("frequency").getAsInt());
                    var again = JsonParser.parseString(request(client, home.resolve("state"), token, null).body()).getAsJsonObject();
                    assertEquals(feedback, again.get("activity"));
                    return;
                }
                Thread.sleep(100);
            }
            fail("No speaker events");
        }
    }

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
            assertEquals(204, request(client, home.resolve("paste"), token, "gpu.setViewport(15, 4)").statusCode());
            assertEquals(204, request(client, home.resolve("down"), token, "13 28").statusCode());
            assertEquals(204, request(client, home.resolve("up"), token, "13 28").statusCode());
            deadline = System.nanoTime() + 5_000_000_000L;
            while (true) {
                var view = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
                if (view.get("width").getAsInt() == 15) {
                    assertEquals(4, view.get("height").getAsInt());
                    assertEquals(4, view.getAsJsonArray("rows").size());
                    for (var row : view.getAsJsonArray("rows")) {
                        var line = new StringBuilder();
                        for (var run : row.getAsJsonArray()) line.append(run.getAsJsonObject().get("text").getAsString());
                        assertEquals(15, line.codePointCount(0, line.length()));
                    }
                    break;
                }
                assertTrue(System.nanoTime() < deadline, "Viewport still " + view.get("width"));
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

    @Test
    void managesRaidBaysOnlyWithAuthorization() throws Exception {
        try (var server = ConsoleServer.start(folder, true); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var path = home.resolve("/raid");
            assertEquals(403, request(client, path, null, "connect").statusCode());
            assertEquals(204, request(client, path, token, "connect").statusCode());
            assertEquals(400, request(client, path, token, "new 7 1").statusCode());
            assertEquals(204, request(client, path, token, "new 1 2").statusCode());
            var rack = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body())
                    .getAsJsonObject().getAsJsonObject("raid");
            assertEquals(2097152, rack.getAsJsonArray("disks").get(0).getAsJsonObject().get("capacity").getAsInt());
            assertEquals(204, request(client, path, token, "eject 1").statusCode());
        }
    }

    @Test
    void swapsFloppiesOnAnAuthorizedOpenOSMachine() throws Exception {
        try (var server = ConsoleServer.start(folder, true); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var external = home.resolve("/external");
            assertEquals(403, request(client, external, null, "data").statusCode());
            assertEquals(400, request(client, external, token, "other").statusCode());
            assertEquals(204, request(client, external, token, "data").statusCode());
            var shared = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
            assertEquals("data", shared.get("external").getAsString());
            assertTrue(shared.getAsJsonObject("devices").toString().contains("disk_drive"));
            assertNotEquals(shared.get("externalAddress"), shared.get("floppyAddress"));
            assertEquals(204, request(client, external, token, "disconnected").statusCode());
            var floppy = home.resolve("/floppy");
            var state = home.resolve("/state");
            var live = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertTrue(live.has("temporaryAddress"));
            var temporary = live.get("temporaryAddress").getAsString();
            assertEquals("filesystem", live.getAsJsonObject("devices").get(temporary).getAsString());
            assertNotEquals(temporary, live.get("floppyAddress").getAsString());
            assertEquals(204, request(client, floppy, token, "empty").statusCode());
            assertEquals(204, request(client, floppy, token, "installer").statusCode());
            assertEquals(204, request(client, home.resolve("/power"), token, "stop").statusCode());
            assertEquals(403, request(client, floppy, null, "empty").statusCode());
            assertEquals(405, request(client, floppy, token, null).statusCode());
            assertEquals(400, request(client, floppy, token, "other").statusCode());
            var initial = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertEquals("installer", initial.get("floppy").getAsString());
            for (String disk : new String[]{"empty", "data", "installer"}) {
                assertEquals(204, request(client, floppy, token, disk).statusCode());
                var view = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
                assertEquals(disk, view.get("floppy").getAsString());
                assertEquals("STOPPED", view.get("state").getAsString());
                if (disk.equals("empty")) {
                    assertFalse(view.has("floppyAddress"));
                } else {
                    var address = view.get("floppyAddress").getAsString();
                    assertEquals("filesystem", view.getAsJsonObject("devices").get(address).getAsString());
                }
            }
        }
    }

    @Test
    void basicConsoleHasNoFloppySlot() throws Exception {
        try (var server = ConsoleServer.start(folder); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            assertEquals(400, request(client, home.resolve("/floppy"), token, "data").statusCode());
            var view = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
            assertFalse(view.has("floppy"));
            assertFalse(view.has("floppyAddress"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void configuresPowerWithoutAllowingDirectCharging(boolean openOS) throws Exception {
        try (var server = ConsoleServer.start(folder, openOS); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var endpoint = home.resolve("/energy");
            var state = home.resolve("/state");
            assertEquals(403, request(client, endpoint, null, "600 0 false").statusCode());
            assertEquals(405, request(client, endpoint, token, null).statusCode());
            var initial = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertTrue(initial.get("unlimited").getAsBoolean());
            assertEquals(500, initial.get("capacity").getAsDouble());
            assertEquals(1, initial.get("supply").getAsDouble());
            assertEquals(500, initial.get("energy").getAsDouble());

            assertEquals(204, request(client, endpoint, token, "600 0 false").statusCode());
            var live = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertFalse(live.get("unlimited").getAsBoolean());
            assertEquals(600, live.get("capacity").getAsDouble());
            assertEquals(0, live.get("supply").getAsDouble());
            double stored = live.get("energy").getAsDouble();
            assertTrue(stored > 0 && stored <= 500);
            assertTrue(live.get("on").getAsBoolean());

            assertEquals(204, request(client, home.resolve("/power"), token, "stop").statusCode());
            var stopped = JsonParser.parseString(request(client, state, token, null).body());
            for (var bad : new String[]{"10 1", "10 1 true 5", "10 1 yes", "0 1 false", "10 -1 true",
                    "NaN 1 true", "10 Infinity true", "10 1e-999 true", "1.0000001 0 true",
                    "1000001 0 true", "1 1000001 false"}) {
                assertEquals(400, request(client, endpoint, token, bad).statusCode(), bad);
            }
            assertEquals(stopped, JsonParser.parseString(request(client, state, token, null).body()));
            assertEquals(204, request(client, endpoint, token, "512.5 0.000001 true").statusCode());
            var saved = JsonParser.parseString(request(client, state, token, null).body()).getAsJsonObject();
            assertEquals("STOPPED", saved.get("state").getAsString());
            assertTrue(saved.get("unlimited").getAsBoolean());
            assertEquals(512.5, saved.get("capacity").getAsDouble());
            assertEquals(0.000001, saved.get("supply").getAsDouble());
        }
    }

    @Test
    void selectsOnlyTheRequestedScreenAndProtectsHardwareOperations() throws Exception {
        try (var server = ConsoleServer.start(folder); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var screens = home.resolve("/screens");
            assertEquals(403, request(client, screens, null, "add 2").statusCode());
            for (String bad : new String[]{"remove 1", "add 9", "add", "bad 2", "add 2 3"}) {
                assertEquals(400, request(client, screens, token, bad).statusCode());
            }
            assertEquals(204, request(client, screens, token, "add 2").statusCode());
            assertEquals(400, request(client, screens, token, "add 2").statusCode());
            assertEquals(204, request(client, home.resolve("/display"), token, "2 1 2").statusCode());
            var second = home.resolve("/state?screen=2");
            var view = JsonParser.parseString(request(client, second, token, null).body()).getAsJsonObject();
            assertEquals(2, view.get("selected").getAsInt());
            assertEquals(1, view.get("screenTier").getAsInt());
            assertEquals(50, view.get("width").getAsInt());
            assertEquals(2, view.getAsJsonObject("screens").size());
            var first = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
            assertEquals(1, first.get("selected").getAsInt());
            assertEquals(2, first.get("screenTier").getAsInt());
            assertEquals(400, request(client, home.resolve("/state?screen=0"), token, null).statusCode());
            assertEquals(204, request(client, screens, token, "remove 2").statusCode());
            var fallback = JsonParser.parseString(request(client, second, token, null).body()).getAsJsonObject();
            assertEquals(1, fallback.get("selected").getAsInt());
            assertEquals(1, fallback.getAsJsonObject("screens").size());
        }
    }

    @Test
    void fatalRamRemovalReturnsTheCrashFrameWhileTheComputerIsHalted() throws Exception {
        try (var server = ConsoleServer.start(folder,true); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            assertEquals(204, request(client, home.resolve("/hardware"), token, "3 TWO - - 2 1 1 1 0").statusCode());
            var view = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
            assertEquals("CRASHED", view.get("state").getAsString());
            assertTrue(view.get("on").getAsBoolean());
            var rows = view.getAsJsonArray("rows");
            assertTrue(rows.toString().contains("Unrecoverable Error"));
            assertEquals(255, rows.get(0).getAsJsonArray().get(0).getAsJsonObject().get("bg").getAsInt());
        }
    }

    @Test void pairUsesSeparatePrivateLinksAndSaves() throws Exception {
        try (var server = ConsoleServer.start(folder, false, 12); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var peer = server.peerUrl();
            assertNotNull(peer);
            assertNotEquals(home.getFragment(), peer.getFragment());
            String local = "Bearer " + home.getFragment(), remote = "Bearer " + peer.getFragment();
            assertEquals(204, request(client, peer.resolve("/power"), remote, "stop").statusCode());
            var a = JsonParser.parseString(request(client, home.resolve("/state"), local, null).body()).getAsJsonObject();
            var b = JsonParser.parseString(request(client, peer.resolve("/state"), remote, null).body()).getAsJsonObject();
            assertNotEquals(a.get("address"), b.get("address"));
            assertNotEquals("STOPPED", a.get("state").getAsString());
            assertEquals("STOPPED", b.get("state").getAsString());
        }
        assertTrue(java.nio.file.Files.isRegularFile(folder.resolve("peer/computer.bin")));
    }

    @Test void browserOffersBothRadioTiersAndMixedCards() throws Exception {
        try (var server = ConsoleServer.start(folder); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var script = request(client, home.resolve("/app.js"), null, null).body();
            for (String cards : java.util.List.of("radio1", "radio2", "linked", "wired+radio2", "radio1+radio2")) {
                assertTrue(script.contains("\"" + cards + "\""), cards);
                var selection = "3 TWO K512 K512 2 " + cards + " 1 1 0";
                assertEquals(204, request(client, home.resolve("/hardware"), token, selection).statusCode());
                var state = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
                assertEquals(selection, state.get("hardware").getAsString());
            }
        }
    }

    @Test
    void hardwareEditsAreAuthorizedAndOnlyCaseChangesRequireShutdown() throws Exception {
        try (var server = ConsoleServer.start(folder, true); var client = HttpClient.newHttpClient()) {
            var home = server.url();
            var token = "Bearer " + home.getFragment();
            var endpoint = home.resolve("/hardware");
            String parts = "3 THREE K768 - 3 0 2 3 1";
            assertEquals(403, request(client, endpoint, null, parts).statusCode());
            assertEquals(405, request(client, endpoint, token, null).statusCode());
            assertEquals(409, request(client, endpoint, token, "4 TWO K512 - 2 1 1 1 0").statusCode());
            assertEquals(204, request(client, endpoint, token, "3 TWO K512 - 2 1 1 1 0").statusCode());
            assertEquals(204, request(client, home.resolve("/power"), token, "stop").statusCode());
            for (String bad : new String[]{"", parts + " 1", "4 ONE K9 - 1 1 1 1 0", "2 TWO K512 - 1 1 1 1 0",
                    "3 ONE K192 - 1 -1 1 1 0", "3 ONE K192 - 1 0 0 4 1", "1 THREE K768 - 3 0 1 1 0"}) {
                assertEquals(400, request(client, endpoint, token, bad).statusCode(), bad);
            }
            assertEquals(204, request(client, endpoint, token, parts).statusCode());
            var view = JsonParser.parseString(request(client, home.resolve("/state"), token, null).body()).getAsJsonObject();
            assertEquals(parts, view.get("hardware").getAsString());
            var drives = view.getAsJsonObject("drives");
            assertEquals(2, drives.size());
            assertEquals("drive", view.getAsJsonObject("devices").get(drives.get("3").getAsString()).getAsString());
            assertEquals("STOPPED", view.get("state").getAsString());
            assertFalse(view.get("devices").toString().contains("modem"));
        }
    }

    private static HttpResponse<String> request(HttpClient client, URI uri, String auth, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri);
        if (auth != null) request.header("Authorization", auth);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
