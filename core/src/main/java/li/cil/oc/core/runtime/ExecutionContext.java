package li.cil.oc.core.runtime;

import li.cil.oc.core.component.CallContext;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Services bound to one computer and architecture. */
public final class ExecutionContext implements CallContext {
    private final RuntimeHost host;
    private final UUID computer;
    private final String architecture;
    private final CallContext caller;

    ExecutionContext(RuntimeHost host, UUID computer, String architecture, CallContext caller) {
        this.host = host;
        this.computer = Objects.requireNonNull(computer);
        this.architecture = architecture;
        this.caller = Objects.requireNonNull(caller);
    }

    public long worldTime() {
        return host.worldTime();
    }

    public Optional<byte[]> load() throws IOException {
        return host.load(computer, architecture).map(byte[]::clone);
    }

    public void save(byte[] data) throws IOException {
        host.save(computer, architecture, data.clone());
    }

    @Override
    public boolean signal(String name, Object... args) {
        return caller.signal(name, args);
    }
}
