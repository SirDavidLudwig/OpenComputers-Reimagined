package li.cil.oc.core.component;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** The component types a host can create, independent of installed or reachable hardware. */
public final class ComponentRegistry {
    private final Map<String, Supplier<Component<?>>> factories;

    private ComponentRegistry(Builder builder) {
        factories = Map.copyOf(builder.factories);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Set<String> ids() {
        return factories.keySet();
    }

    public Component<?> create(String id) {
        var factory = factories.get(id);
        if (factory == null) throw new NoSuchElementException("No such component ID: " + id);
        return factory.get();
    }

    public static final class Builder {
        private final Map<String, Supplier<Component<?>>> factories = new HashMap<>();

        private Builder() {}

        public <T> Builder register(ComponentType<T> type, Supplier<? extends T> factory) {
            return register(type.name(), type, factory);
        }

        /** Several hardware IDs can share a guest name. Factories supply fresh state per installation. */
        public <T> Builder register(String id, ComponentType<T> type, Supplier<? extends T> factory) {
            if (id.isBlank()) throw new IllegalArgumentException("Blank component ID");
            Objects.requireNonNull(type);
            Objects.requireNonNull(factory);
            if (factories.putIfAbsent(id, () -> new Component<>(type, factory.get())) != null) {
                throw new IllegalArgumentException("Duplicate component ID: " + id);
            }
            return this;
        }

        public ComponentRegistry build() {
            return new ComponentRegistry(this);
        }
    }
}
