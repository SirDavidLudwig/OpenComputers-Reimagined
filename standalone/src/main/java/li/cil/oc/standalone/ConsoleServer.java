package li.cil.oc.standalone;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.runtime.Machine;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

final class ConsoleServer implements AutoCloseable {
    private static final Map<String, String> ASSETS = Map.of(
            "/", "text/html", "/app.js", "text/javascript", "/style.css", "text/css");
    private final Gson json = new Gson();
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform()
            .name("OpenComputers console").daemon().factory());
    private final HttpServer server;
    private final Computer pc;
    private final URI url;

    static ConsoleServer start(Path folder) throws Exception {
        return start(folder, false);
    }

    static ConsoleServer start(Path folder, boolean openOS) throws Exception {
        return start(folder, openOS, null);
    }

    static ConsoleServer start(Path folder, boolean openOS, Integer distance) throws Exception {
        return start(folder, openOS, distance, false);
    }

    static ConsoleServer start(Path folder, boolean openOS, Integer distance, boolean relay) throws Exception {
        if (relay && !Integer.valueOf(0).equals(distance)) throw new IllegalArgumentException("Relay needs two wired computers");
        if (distance != null && distance < 0) throw new IllegalArgumentException("Negative distance");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Computer pc = null, peer = null;
        try {
            pc = Computer.open(folder, openOS);
            if (distance != null) peer = Computer.open(folder.resolve("peer"), openOS, pc, distance);
            if (relay) peer.insertRelay(pc);
            return new ConsoleServer(server, pc, peer);
        } catch (Exception failure) {
            server.stop(0);
            try (var first = pc; var second = peer) { throw failure; }
        }
    }

    private final Computer peer;
    private final URI peerUrl;

    private ConsoleServer(HttpServer server, Computer pc, Computer peer) {
        this.server = server;
        this.pc = pc;
        this.peer = peer;
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/#";
        url = URI.create(base + UUID.randomUUID());
        peerUrl = peer == null ? null : URI.create(base + UUID.randomUUID());
        schedule(pc);
        if (peer != null) schedule(peer);
        server.createContext("/", this::serve);
        server.start();
    }

    private void schedule(Computer computer) {
        computer.runAsync(worker, task -> {
            if (!clock.isShutdown()) clock.execute(task);
        });
        clock.scheduleWithFixedDelay(computer::tick, 0, 50, TimeUnit.MILLISECONDS);
    }

    URI url() { return url; }
    URI peerUrl() { return peerUrl; }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Referrer-Policy", "no-referrer");
            var request = exchange.getRequestHeaders();
            String origin = request.getFirst("Origin");
            if (!url.getAuthority().equals(request.getFirst("Host")) ||
                    (origin != null && !origin.equals("http://" + url.getAuthority()))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String asset = ASSETS.get(path);
            if (path.startsWith("/sounds/") && path.matches("/sounds/(computer_running|floppy_(insert|eject|access[1-6])|hdd_access[1-7])[.]ogg"))
                asset = "audio/ogg";
            if (asset != null) {
                if (!exchange.getRequestMethod().equals("GET")) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                try (var in = getClass().getResourceAsStream(path.equals("/") ? "/index.html" : path)) {
                    if (in == null) exchange.sendResponseHeaders(404, -1);
                    else {
                        if (asset.equals("audio/ogg")) headers.set("Cache-Control", "private, max-age=3600");
                        reply(exchange, asset, in.readAllBytes());
                    }
                }
                return;
            }
            String method = switch (path) {
                case "/state" -> "GET";
                case "/raid", "/hardware", "/screens", "/display", "/floppy", "/external", "/power", "/energy", "/paste", "/down", "/up" -> "POST";
                default -> null;
            };
            if (method == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            String auth = request.getFirst("Authorization");
            Computer target;
            if (("Bearer " + url.getFragment()).equals(auth)) target = pc;
            else if (peerUrl != null && ("Bearer " + peerUrl.getFragment()).equals(auth)) target = peer;
            else {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            if (!exchange.getRequestMethod().equals(method)) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(4097);
            if (body.length > 4096) {
                exchange.sendResponseHeaders(413, -1);
                return;
            }
            try {
                String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
                String query = exchange.getRequestURI().getRawQuery();
                var view = clock.submit(() -> handle(target, path, query, text)).get();
                if (view == null) exchange.sendResponseHeaders(204, -1);
                else reply(exchange, "application/json", json.toJson(view).getBytes(UTF_8));
            } catch (CharacterCodingException e) {
                exchange.sendResponseHeaders(400, -1);
            } catch (ExecutionException e) {
                int status = switch (e.getCause()) {
                    case IllegalArgumentException _ -> 400;
                    case IllegalStateException _ -> 409;
                    default -> 500;
                };
                exchange.sendResponseHeaders(status, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exchange.sendResponseHeaders(503, -1);
            }
        }
    }

    private static void reply(HttpExchange exchange, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }

    private record Run(String text, int fg, int bg) {}
    private record View(String address, Machine.State state, long uptime, String error,
                        Map<UUID, String> devices, Map<Integer, UUID> screens, int selected, int maxScreens,
                        int screenTier, int gpuTier, int width, int height,
                        int depth, boolean on, List<List<Run>> rows, boolean openOS, UUID diskAddress,
                        String hardware, Map<UUID, String> modems, Map<Integer, UUID> drives, String floppy, UUID floppyAddress,
                        String external, UUID externalAddress, UUID temporaryAddress,
                        double energy, double capacity, double supply, boolean unlimited, Computer.Activity activity, RaidRack.View raid) {}

    private static double energyValue(String text) {
        if (!text.matches("\\d{1,7}(\\.\\d{1,6})?")) throw new IllegalArgumentException();
        return Double.parseDouble(text);
    }

    private View handle(Computer pc, String path, String query, String text) throws IOException {
        if (!path.equals("/down") && !path.equals("/up") && !path.equals("/paste")) pc.awaitExecution();
        switch (path) {
            case "/power" -> pc.power(text);
            case "/raid" -> pc.raid(text);
            case "/hardware" -> pc.configure(text);
            case "/energy" -> {
                String[] parts = text.split(" ", -1);
                if (parts.length != 3 || !(parts[2].equals("true") || parts[2].equals("false"))) {
                    throw new IllegalArgumentException();
                }
                pc.configureEnergy(energyValue(parts[0]), energyValue(parts[1]), Boolean.parseBoolean(parts[2]));
            }
            case "/paste" -> pc.paste(text);
            case "/floppy" -> pc.floppy(text);
            case "/external" -> pc.external(text);
            case "/screens" -> {
                String[] parts = text.split(" ", -1);
                if (parts.length != 2) throw new IllegalArgumentException();
                int slot = Integer.parseInt(parts[1]);
                switch (parts[0]) {
                    case "add" -> pc.addScreen(slot);
                    case "remove" -> pc.removeScreen(slot);
                    default -> throw new IllegalArgumentException();
                }
            }
            case "/display" -> {
                String[] parts = text.split(" ", -1);
                if (parts.length != 2 && parts.length != 3) throw new IllegalArgumentException();
                int slot = parts.length == 3 ? Integer.parseInt(parts[0]) : 1;
                pc.display(slot, Integer.parseInt(parts[parts.length - 2]), Integer.parseInt(parts[parts.length - 1]));
            }
            case "/down", "/up" -> {
                String[] parts = text.split(" ", -1);
                if (parts.length != 2) throw new IllegalArgumentException();
                int character = Integer.parseInt(parts[0]);
                int code = Integer.parseInt(parts[1]);
                if (!Character.isValidCodePoint(character) || character >= 0xd800 && character <= 0xdfff ||
                        code < 0 || code > 255) throw new IllegalArgumentException();
                pc.key(path.equals("/down"), character, code);
            }
            case "/state" -> {
                var screens = pc.screenAddresses();
                int slot = 1;
                if (query != null) {
                    if (!query.startsWith("screen=")) throw new IllegalArgumentException();
                    slot = Integer.parseInt(query.substring("screen=".length()));
                    if (slot < 1 || slot > Computer.MAX_SCREENS) throw new IllegalArgumentException();
                    if (!screens.containsKey(slot)) slot = 1; // Removed in another tab.
                }
                var screen = pc.screen(slot);
                boolean on = screen.isOn() && (pc.running() ||
                        pc.state() == Machine.State.CRASHED && screen.showingError());
                return new View(pc.address(), pc.state(), pc.uptime(), pc.error(), pc.devices(),
                        screens, slot, Computer.MAX_SCREENS, pc.screenTier(slot), pc.gpuTier(), screen.viewportWidth(), screen.viewportHeight(), screen.depth(), on, on ? rows(screen) : List.of(),
                        pc.openOS, pc.diskAddress, pc.hardware(), pc.modemNames(), pc.driveAddresses(), pc.openOS ? pc.floppy() : null,
                        pc.floppyAddress(), pc.openOS ? pc.external() : null, pc.externalAddress(),
                        pc.temporaryAddress(), pc.energy(), pc.capacity(), pc.supply(), pc.unlimited(), pc.activity(), pc.raidView());
            }
            default -> throw new IllegalArgumentException();
        }
        return null;
    }

    private static List<List<Run>> rows(TextScreen screen) {
        var rows = new ArrayList<List<Run>>();
        for (int y = 1; y <= screen.viewportHeight(); y++) {
            var row = new ArrayList<Run>();
            for (int x = 1; x <= screen.viewportWidth();) {
                var cell = screen.cell(x, y);
                var text = new StringBuilder();
                while (x <= screen.viewportWidth()) {
                    var next = screen.cell(x, y);
                    if (cell.foreground() != next.foreground() || cell.background() != next.background()) break;
                    text.appendCodePoint(next.codePoint());
                    x++;
                }
                row.add(new Run(text.toString(), cell.foreground(), cell.background()));
            }
            rows.add(row);
        }
        return rows;
    }

    @Override
    public void close() throws Exception {
        server.stop(0);
        clock.shutdown();
        clock.close();
        try (worker; pc; peer) {}
    }
}
