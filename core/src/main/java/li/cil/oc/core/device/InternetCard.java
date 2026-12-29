package li.cil.oc.core.device;

import li.cil.oc.core.component.*;

import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class InternetCard implements Component.NodeListener, Component.DeviceInfo {
    public interface Access {
        Set<URI> origins();
        Connection open(URI uri, String method, Map<String,String> headers, byte[] body);
    }

    /** Nonblocking host handles. An empty read means pending, null means EOF. */
    public interface Connection {
        boolean connected() throws IOException;
        Object[] response() throws IOException;
        byte[] read(int limit) throws IOException;
        int write(byte[] data) throws IOException;
        void close();
    }

    public static final ComponentType<InternetCard> TYPE = new ComponentType<>("internet",Map.of(
            "isHttpEnabled",new Callback<>("HTTP availability",(d,c,a) -> one(d.enabled(false))),
            "isTcpEnabled",new Callback<>("TCP availability",(d,c,a) -> one(d.enabled(true))),
            "request",new Callback<>("Start HTTP request",(d,c,a) -> d.open(c,a,false)),
            "connect",new Callback<>("Connect TCP socket",(d,c,a) -> d.open(c,a,true)),
            "finishConnect",new Callback<>("Check connection",(d,c,a) -> d.use(a,h -> one(h.connected()))),
            "response",new Callback<>("HTTP status and headers",(d,c,a) -> d.use(a,Connection::response)),
            "read",new Callback<>("Read available bytes",(d,c,a) -> d.use(a,h ->
                    one(h.read(a.isDefined(1) ? Math.clamp(a.checkInteger(1),0,8192) : 8192)))),
            "write",new Callback<>("Write TCP bytes",(d,c,a) -> d.write(a)),
            "close",new Callback<>("Release connection",(d,c,a) -> one(d.close(a.checkString(0))))
    ));

    private final Access access;
    private final Map<String,Connection> handles = new HashMap<>();
    private CallContext owner;
    private final Consumer<CallContext> cleanup = c -> removed();

    public InternetCard(Access access) { this.access = access; }

    private static Object[] one(Object value) { return new Object[]{value}; }
    private static Object[] error(String reason) { return new Object[]{null,reason}; }

    private boolean enabled(boolean tcp) {
        return access.origins().stream().anyMatch(u -> tcp == u.getScheme().equals("tcp"));
    }

    private static String text(Object value) {
        if (value instanceof byte[] bytes) return new String(bytes,UTF_8);
        if (value instanceof String s) return s;
        throw new IllegalArgumentException("invalid header");
    }

    private Object[] open(CallContext caller, Arguments args, boolean tcp) {
        if (!enabled(tcp)) return error("internet access is unavailable");
        if (handles.size() >= 4) return error("too many open connections");
        try {
            String address = args.checkString(0);
            if (address.length() > 8192) return error("address too long");
            if (tcp) address = "tcp://" + address + (args.isDefined(1) ? ":"+args.checkInteger(1) : "");
            URI uri = URI.create(address);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || tcp != "tcp".equalsIgnoreCase(uri.getScheme())
                    || tcp && (!uri.getRawPath().isEmpty() || uri.getRawQuery() != null)
                    || !access.origins().contains(URI.create(uri.getScheme()+"://"+uri.getRawAuthority())))
                return error("address not allowed");

            var headers = new HashMap<String,String>();
            byte[] body = null;
            String method = null;
            if (!tcp) {
                if (args.isDefined(1)) body = args.checkByteArray(1);
                if (body != null && body.length > 1048576) return error("request too large");
                method = args.isDefined(3) ? args.checkString(3) : body == null ? "GET" : "POST";
                if (!Set.of("GET","POST","HEAD","PUT","DELETE","PATCH").contains(method)) return error("invalid HTTP method");
                if (args.isDefined(2)) {
                    int size = 0;
                    for (var entry : args.checkTable(2).entrySet()) {
                        String name = text(entry.getKey()), value = text(entry.getValue());
                        size += name.length()+value.length();
                        if (size > 8192 || headers.size() >= 64 || !name.matches("[a-zA-Z0-9-]+")
                                || !value.matches("[ -~]*") || Set.of("host","connection","upgrade","expect","transfer-encoding",
                                "content-length","proxy-authorization").contains(name.toLowerCase(Locale.ROOT)))
                            return error("invalid HTTP header");
                        headers.put(name,value);
                    }
                }
            }
            String id = (tcp ? "tcp-" : "http-") + UUID.randomUUID();
            var connection = access.open(uri,method,headers,body);
            if (handles.isEmpty()) {
                owner = caller;
                caller.onShutdown(cleanup);
            }
            handles.put(id,connection);
            return one(id);
        } catch (IllegalArgumentException invalid) {
            return error("invalid request");
        }
    }

    private interface Operation { Object[] apply(Connection handle) throws IOException; }

    private Object[] use(Arguments a, Operation operation) {
        String id = a.checkString(0);
        var handle = handles.get(id);
        if (handle == null) return error("closed connection");
        try {
            return operation.apply(handle);
        } catch (IOException failed) {
            close(id);
            return error("connection failed");
        }
    }

    private Object[] write(Arguments a) {
        if (!a.checkString(0).startsWith("tcp-")) return error("not a socket");
        return use(a,h -> one(h.write(a.checkByteArray(1))));
    }

    private boolean close(String id) {
        var handle = handles.remove(id);
        if (handle == null) return false;
        handle.close();
        if (handles.isEmpty()) release();
        return true;
    }

    @Override public void attached() {}
    @Override public void removed() {
        handles.values().forEach(Connection::close);
        handles.clear();
        release();
    }

    private void release() {
        if (owner != null) owner.cancelShutdown(cleanup);
        owner = null;
    }
    @Override public Map<String,String> deviceInfo() {
        return Map.of("class","communication","description","Internet modem","product","SuperLink X-D4NK");
    }
}
