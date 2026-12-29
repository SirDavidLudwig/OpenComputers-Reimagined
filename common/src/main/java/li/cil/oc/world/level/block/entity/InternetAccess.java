package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.device.InternetCard;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Per-level client. Only operator-selected origins are reachable, with no redirects or system proxy. */
public final class InternetAccess implements InternetCard.Access, AutoCloseable {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private final Set<URI> origins;
    private final HttpClient client;

    public InternetAccess(String allowed) {
        var values = new HashSet<URI>();
        for (String entry : allowed.split(",")) {
            if (entry.isBlank()) continue;
            try {
                var uri = URI.create(entry.strip());
                if (uri.getHost() == null || uri.getUserInfo() != null || !uri.getRawPath().isEmpty()
                        || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() > 65535
                        || uri.getPort() == 0 || uri.getRawAuthority().endsWith(":")) continue;
                if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())
                        || "tcp".equals(uri.getScheme()) && uri.getPort() > 0) values.add(uri);
            } catch (IllegalArgumentException ignored) { /* Invalid entries grant no access. */ }
        }
        origins = Set.copyOf(values);
        client = origins.stream().anyMatch(uri -> !"tcp".equals(uri.getScheme()))
                ? HttpClient.newBuilder().connectTimeout(TIMEOUT).proxy(HttpClient.Builder.NO_PROXY)
                    .followRedirects(HttpClient.Redirect.NEVER).build() : null;
    }

    @Override public Set<URI> origins() { return origins; }
    @Override public void close() { if (client != null) client.shutdownNow(); }

    @Override public InternetCard.Connection open(URI uri, String method, Map<String,String> headers, byte[] body) {
        if (method == null) return new Socket(uri);
        var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT);
        headers.forEach(request::header);
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body);
        return new Request(client,request.method(method,publisher).build());
    }

    private static final class Socket implements InternetCard.Connection {
        private final Thread worker;
        private volatile SocketChannel channel;
        private volatile boolean connected, failed, closed;

        Socket(URI uri) {
            worker = Thread.startVirtualThread(() -> {
                try {
                    channel = SocketChannel.open();
                    if (closed) { channel.close(); return; }
                    channel.socket().connect(new InetSocketAddress(uri.getHost(),uri.getPort()),(int)TIMEOUT.toMillis());
                    channel.configureBlocking(false);
                    connected = true;
                } catch (IOException | RuntimeException failure) {
                    failed = true;
                }
            });
        }

        @Override public boolean connected() throws IOException {
            if (failed) throw new IOException();
            return connected;
        }

        @Override public Object[] response() { return new Object[]{null,"not an HTTP request"}; }

        @Override public byte[] read(int limit) throws IOException {
            if (!connected()) return new byte[0];
            var bytes = ByteBuffer.allocate(limit);
            int count = channel.read(bytes);
            return count < 0 ? null : Arrays.copyOf(bytes.array(),count);
        }

        @Override public int write(byte[] data) throws IOException {
            return connected() ? channel.write(ByteBuffer.wrap(data,0,Math.min(data.length,8192))) : 0;
        }

        @Override public void close() {
            closed = true;
            worker.interrupt();
            if (channel != null) {
                try { channel.close(); }
                catch (IOException failure) { li.cil.oc.OpenComputers.LOGGER.warn("Closing guest socket",failure); }
            }
        }
    }

    private static final class Request implements InternetCard.Connection {
        private final ArrayBlockingQueue<ByteBuffer> chunks = new ArrayBlockingQueue<>(4);
        private final Thread worker;
        private volatile Object[] response;
        private volatile boolean done, failed;

        Request(HttpClient client,HttpRequest request) {
            worker = Thread.startVirtualThread(() -> {
                try {
                    var reply = client.send(request,HttpResponse.BodyHandlers.ofInputStream());
                    try (var stream = reply.body()) {
                        response = new Object[]{reply.statusCode(),"",reply.headers().map()};
                        while (!Thread.currentThread().isInterrupted()) {
                            byte[] bytes = new byte[8192];
                            int count = stream.read(bytes);
                            if (count == -1) break;
                            if (!chunks.offer(ByteBuffer.wrap(bytes,0,count),30,TimeUnit.SECONDS)) throw new IOException();
                        }
                    }
                    done = true;
                } catch (IOException | InterruptedException | RuntimeException failure) {
                    failed = true;
                }
            });
        }

        @Override public boolean connected() throws IOException {
            if (failed) throw new IOException();
            return response != null;
        }

        @Override public Object[] response() throws IOException {
            return connected() ? response : new Object[]{null};
        }

        @Override public byte[] read(int limit) throws IOException {
            if (!connected()) return new byte[0];
            boolean complete = done;
            var chunk = chunks.peek();
            if (chunk == null) return complete ? null : new byte[0];
            byte[] bytes = new byte[Math.min(limit,chunk.remaining())];
            chunk.get(bytes);
            if (!chunk.hasRemaining()) chunks.remove();
            return bytes;
        }

        @Override public int write(byte[] data) throws IOException { throw new IOException("read only"); }
        @Override public void close() { worker.interrupt(); }
    }
}
