package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.util.Map;
import java.util.UUID;

import static java.util.Map.entry;

public final class GraphicsCard {
    public static final ComponentType<GraphicsCard> TYPE = new ComponentType<>("gpu", Map.ofEntries(
            entry("bind", new Callback<>("Select a visible screen", (d,c,a) -> d.bind(c, a.checkString(0)))),
            entry("getScreen", new Callback<>("Bound screen address", (d,c,a) ->
                    d.screen(c) == null ? unbound() : new Object[]{d.address.toString()})),
            entry("maxResolution", operation("Maximum dimensions", (s,a) -> new Object[]{s.maxWidth, s.maxHeight})),
            entry("getResolution", operation("Current dimensions", (s,a) -> new Object[]{s.width, s.height})),
            entry("setResolution", operation("Resize", (s,a) ->
                    new Object[]{s.resize(a.checkInteger(0), a.checkInteger(1))})),
            entry("getForeground", operation("Text RGB", (s,a) -> new Object[]{s.foreground, false})),
            entry("getBackground", operation("Background RGB", (s,a) -> new Object[]{s.background, false})),
            entry("setForeground", operation("Set text RGB", (s,a) -> color(s, a, true))),
            entry("setBackground", operation("Set background RGB", (s,a) -> color(s, a, false))),
            entry("get", operation("Read cell", (s,a) -> {
                var cell = s.cell(a.checkInteger(0), a.checkInteger(1));
                return new Object[]{Character.toString(cell.codePoint()), cell.foreground(), cell.background()};
            })),
            entry("set", operation("Write text", (s,a) -> {
                s.set(a.checkInteger(0), a.checkInteger(1), a.checkString(2), a.isDefined(3) && a.checkBoolean(3));
                return new Object[]{true};
            })),
            entry("fill", operation("Paint rectangle", (s,a) -> {
                s.fill(a.checkInteger(0), a.checkInteger(1), a.checkInteger(2), a.checkInteger(3), a.checkString(4));
                return new Object[]{true};
            })),
            entry("copy", operation("Copy rectangle by offset", (s,a) -> {
                s.copy(a.checkInteger(0), a.checkInteger(1), a.checkInteger(2), a.checkInteger(3),
                        a.checkInteger(4), a.checkInteger(5));
                return new Object[]{true};
            }))
    ));

    private UUID address;

    private Object[] bind(CallContext caller, String id) {
        var target = UUID.fromString(id);
        if (!(caller.device(target) instanceof TextScreen)) return new Object[]{null, "no such screen"};
        address = target;
        return new Object[]{true};
    }

    private TextScreen screen(CallContext caller) {
        return address != null && caller.device(address) instanceof TextScreen screen ? screen : null;
    }

    private static Object[] unbound() { return new Object[]{null, "no screen"}; }

    private static Callback<GraphicsCard> operation(String doc, java.util.function.BiFunction<TextScreen, Arguments, Object[]> op) {
        return new Callback<>(doc, 16, Callback.Access.METHOD, (gpu, caller, args) -> {
            var screen = gpu.screen(caller);
            return screen == null ? unbound() : op.apply(screen, args);
        });
    }

    private static Object[] color(TextScreen screen, Arguments args, boolean foreground) {
        int value = args.checkInteger(0);
        if (value < 0 || value > 0xffffff) throw new IllegalArgumentException("invalid RGB");
        if (args.isDefined(1) && args.checkBoolean(1)) throw new IllegalArgumentException("palette unavailable");
        int previous = foreground ? screen.foreground : screen.background;
        if (foreground) screen.foreground = value;
        else screen.background = value;
        return new Object[]{previous, false};
    }
}
