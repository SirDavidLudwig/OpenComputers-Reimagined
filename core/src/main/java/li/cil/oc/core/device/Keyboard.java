package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;

import java.util.Map;
import java.util.Objects;

/** Send host input through the node on which this keyboard is installed. */
public record Keyboard(ComponentNetwork.Node node, CallContext receiver) {
    public static final ComponentType<Keyboard> TYPE = new ComponentType<>("keyboard", Map.of());

    public Keyboard(ComponentNetwork.Node node) { this(node, null); }

    public Keyboard { Objects.requireNonNull(node); }

    // Private hosts can queue input directly while a worker owns the component graph.
    private void emit(String name, Object... args) {
        if (receiver == null) {
            node.emit(name, args);
            return;
        }
        var event = new Object[args.length + 1];
        event[0] = node.address().toString();
        System.arraycopy(args, 0, event, 1, args.length);
        receiver.signal(name, event);
    }

    public void keyDown(int character, int keyCode) { emit("key_down", character, keyCode); }
    public void keyUp(int character, int keyCode) { emit("key_up", character, keyCode); }
    public void paste(String text) { emit("clipboard", Objects.requireNonNull(text)); }
}
