package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.util.Map;
import java.util.UUID;

import static java.util.Map.entry;

public final class GraphicsCard {
    private static final Callback<GraphicsCard> RESOLUTION =
            operation("Current dimensions", (g,s,a) -> new Object[]{s.width, s.height});

    public static final ComponentType<GraphicsCard> TYPE = new ComponentType<>("gpu", Map.ofEntries(
            entry("bind", new Callback<>("Select a visible screen", (d,c,a) -> {
                // Lua next(component.list("screen")) also passes the device type. Only false opts out.
                boolean reset = !a.isDefined(1) || !Boolean.FALSE.equals(a.checkAny(1));
                return d.bind(c, a.checkString(0), reset);
            })),
            entry("getScreen", new Callback<>("Bound screen address", 64, Callback.Access.METHOD, (d,c,a) ->
                    d.screen(c) == null ? unbound() : new Object[]{d.address.toString()})),
            entry("maxResolution", operation("Maximum dimensions", (g,s,a) -> new Object[]{g.width(s), g.height(s)})),
            entry("getResolution", RESOLUTION),
            entry("getViewport", RESOLUTION),
            entry("setResolution", operation("Resize", (g,s,a) ->
                    new Object[]{g.resize(s, a.checkInteger(0), a.checkInteger(1))})),
            entry("maxDepth", operation("Maximum color depth", (g,s,a) -> new Object[]{g.depth(s)})),
            entry("getDepth", operation("Current color depth", (g,s,a) -> new Object[]{s.depth()})),
            entry("setDepth", operation("Change color depth", (g,s,a) -> {
                int depth = a.checkInteger(0);
                if (depth > g.depth(s)) throw new IllegalArgumentException("unsupported depth");
                return new Object[]{s.setDepth(depth)};
            })),
            entry("getPaletteColor", operation("Read palette RGB", (g,s,a) ->
                    new Object[]{s.colors.palette(a.checkInteger(0))})),
            entry("setPaletteColor", operation(2, 8, 16, "Change palette RGB", (g,s,a) ->
                    new Object[]{s.colors.setPalette(a.checkInteger(0), a.checkInteger(1))})),
            entry("getForeground", operation("Text RGB", (g,s,a) -> selected(s.foreground))),
            entry("getBackground", operation("Background RGB", (g,s,a) -> selected(s.background))),
            entry("setForeground", operation(32, 64, 128, "Set text RGB", (g,s,a) -> color(s, a, true))),
            entry("setBackground", operation(32, 64, 128, "Set background RGB", (g,s,a) -> color(s, a, false))),
            entry("get", operation("Read cell", (g,s,a) -> {
                var cell = s.stored(a.checkInteger(0), a.checkInteger(1));
                int fg = cell.foreground(), bg = cell.background();
                String text = Character.toString(cell.codePoint());
                if (s.depth() == 24) return new Object[]{text, fg, bg};
                return new Object[]{text, s.colors.rgb(fg), s.colors.rgb(bg),
                        fg < 0 ? ~fg : null, bg < 0 ? ~bg : null};
            })),
            entry("set", operation(64, 128, 256, "Write text", (g,s,a) -> {
                s.set(a.checkInteger(0), a.checkInteger(1), a.checkString(2), a.isDefined(3) && a.checkBoolean(3));
                return new Object[]{true};
            })),
            entry("fill", operation(32, 64, 128, "Paint rectangle", (g,s,a) -> {
                s.fill(a.checkInteger(0), a.checkInteger(1), a.checkInteger(2), a.checkInteger(3), a.checkString(4));
                return new Object[]{true};
            })),
            entry("copy", operation(16, 32, 64, "Copy rectangle by offset", (g,s,a) -> {
                s.copy(a.checkInteger(0), a.checkInteger(1), a.checkInteger(2), a.checkInteger(3),
                        a.checkInteger(4), a.checkInteger(5));
                return new Object[]{true};
            }))
    ));

    private final DisplayTier tier;
    private UUID address;

    public GraphicsCard() { tier = null; }

    public GraphicsCard(DisplayTier tier) { this.tier = java.util.Objects.requireNonNull(tier); }

    private int width(TextScreen s) { return tier == null ? s.maxWidth : Math.min(s.maxWidth, tier.width); }
    private int height(TextScreen s) { return tier == null ? s.maxHeight : Math.min(s.maxHeight, tier.height); }
    private int depth(TextScreen s) { return tier == null ? s.maxDepth : Math.min(s.maxDepth, tier.depth); }

    private boolean resize(TextScreen s, int width, int height) {
        if (width > width(s) || height > height(s)) throw new IllegalArgumentException("unsupported resolution");
        return s.resize(width, height);
    }

    private Object[] bind(CallContext caller, String id, boolean reset) {
        var target = UUID.fromString(id);
        if (!(caller.device(target) instanceof TextScreen s)) return new Object[]{null, "no such screen"};
        if (reset || s.width > width(s) || s.height > height(s)) s.resize(width(s), height(s));
        if (reset || s.depth() > depth(s)) s.setDepth(depth(s));
        if (reset) {
            s.foreground = 0xffffff;
            s.background = 0;
        }
        address = target;
        return new Object[]{true};
    }

    private TextScreen screen(CallContext caller) {
        if (address == null || !(caller.device(address) instanceof TextScreen s)) return null;
        // A different card can switch this screen to a mode the bound card cannot drive.
        if (s.width > width(s) || s.height > height(s) || s.depth() > depth(s)) return null;
        return s;
    }

    private static Object[] unbound() { return new Object[]{null, "no screen"}; }

    @FunctionalInterface
    private interface Operation {
        Object[] apply(GraphicsCard gpu, TextScreen screen, Arguments args);
    }

    private static Callback<GraphicsCard> operation(String doc, Operation op) {
        return new Callback<>(doc, 16, Callback.Access.METHOD, onScreen(op));
    }

    private static Callback<GraphicsCard> operation(int one, int two, int three, String doc, Operation op) {
        return new Callback<>(doc, 16, Callback.Access.METHOD, onScreen(op), gpu -> switch (gpu.tier) {
            case ONE -> one;
            case TWO -> two;
            case THREE -> three;
            case null -> 16; // Custom untiered displays retain the original rate.
        });
    }

    private static Callback.Handler<GraphicsCard> onScreen(Operation op) {
        return (gpu, caller, args) -> {
            var screen = gpu.screen(caller);
            return screen == null ? unbound() : op.apply(gpu, screen, args);
        };
    }

    private static Object[] selected(int value) {
        return new Object[]{value < 0 ? ~value : value, value < 0};
    }

    private static Object[] color(TextScreen screen, Arguments args, boolean foreground) {
        int value = screen.colors.checked(args.checkInteger(0), args.isDefined(1) && args.checkBoolean(1));
        int previous = foreground ? screen.foreground : screen.background;
        if (foreground) screen.foreground = value;
        else screen.background = value;
        if (screen.depth() == 24) return new Object[]{previous, false};
        return new Object[]{screen.colors.rgb(previous), previous < 0 ? ~previous : null};
    }
}
