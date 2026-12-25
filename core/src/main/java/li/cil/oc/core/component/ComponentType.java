package li.cil.oc.core.component;

import java.util.Map;

/** The guest-visible contract shared by host implementations of T. */
public record ComponentType<T>(String name, Map<String, Callback<T>> methods) {
    public ComponentType {
        if (name.isBlank()) throw new IllegalArgumentException("Blank component name");
        methods = Map.copyOf(methods);
        if (methods.keySet().stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Blank callback name on " + name);
        }
    }
}
