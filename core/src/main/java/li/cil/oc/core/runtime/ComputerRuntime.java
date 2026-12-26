package li.cil.oc.core.runtime;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.ComponentRegistry;
import li.cil.oc.core.network.ComponentNetwork;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.SequencedSet;
import java.util.UUID;

/** Runtime-local wiring with immutable host configuration and factories. */
public final class ComputerRuntime {
    private final ComponentNetwork network;
    private final RuntimeHost host;
    private final ComputerConfig config;
    private final ComponentRegistry components;
    private final SequencedMap<String, Architecture.Factory> architectures;

    private ComputerRuntime(Builder builder) {
        host = builder.host;
        network = Objects.requireNonNull(host.componentNetwork());
        config = builder.config;
        components = builder.components;
        architectures = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(builder.architectures));
    }

    public static Builder builder(RuntimeHost host) {
        return new Builder(host);
    }

    public ComputerConfig config() {
        return config;
    }

    public ComponentRegistry components() {
        return components;
    }

    public ComponentNetwork network() {
        return network;
    }

    public SequencedSet<String> architectures() {
        return architectures.sequencedKeySet();
    }

    public Architecture openArchitecture(String name, UUID computer, CallContext caller) throws Exception {
        var factory = factory(name);
        var context = new ExecutionContext(host, computer, name, caller, config);
        return Objects.requireNonNull(factory.open(context), "Architecture factory returned null");
    }

    public Machine createMachine(String name, UUID computer) {
        return createMachine(name, computer, MachineHardware.DEFAULT);
    }

    public Machine createMachine(String name, UUID computer, MachineHardware hardware) {
        return new Machine(host, name, factory(name), network, computer, config,
                Objects.requireNonNull(hardware));
    }

    private Architecture.Factory factory(String name) {
        var factory = architectures.get(Objects.requireNonNull(name));
        if (factory == null) throw new NoSuchElementException("Unknown architecture: " + name);
        return factory;
    }

    public static final class Builder {
        private final RuntimeHost host;
        private ComputerConfig config = ComputerConfig.DEFAULT;
        private ComponentRegistry components = ComponentRegistry.builder().build();
        private final SequencedMap<String, Architecture.Factory> architectures = new LinkedHashMap<>();

        private Builder(RuntimeHost host) {
            this.host = Objects.requireNonNull(host);
        }

        public Builder config(ComputerConfig config) {
            this.config = Objects.requireNonNull(config);
            return this;
        }

        public Builder components(ComponentRegistry components) {
            this.components = Objects.requireNonNull(components);
            return this;
        }

        public Builder architecture(String name, Architecture.Factory factory) {
            if (name.isBlank()) throw new IllegalArgumentException("Blank architecture name");
            if (architectures.putIfAbsent(name, Objects.requireNonNull(factory)) != null) {
                throw new IllegalArgumentException("Duplicate architecture: " + name);
            }
            return this;
        }

        public ComputerRuntime build() {
            return new ComputerRuntime(this);
        }
    }
}
