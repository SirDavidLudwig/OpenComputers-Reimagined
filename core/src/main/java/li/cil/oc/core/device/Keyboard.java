package li.cil.oc.core.device;

import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork;

import java.util.Map;
import java.util.Objects;

/** Send host input through the node on which this keyboard is installed. */
public record Keyboard(ComponentNetwork.Node node) {
    public static final ComponentType<Keyboard> TYPE = new ComponentType<>("keyboard", Map.of());

    public Keyboard { Objects.requireNonNull(node); }

    public void keyDown(int character, int keyCode) { node.emit("key_down", character, keyCode); }
    public void keyUp(int character, int keyCode) { node.emit("key_up", character, keyCode); }
    public void paste(String text) { node.emit("clipboard", Objects.requireNonNull(text)); }
}
