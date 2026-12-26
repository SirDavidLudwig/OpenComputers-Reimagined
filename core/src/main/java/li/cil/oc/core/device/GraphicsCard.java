package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

import static java.util.Map.entry;

public final class GraphicsCard implements Callback.DirectCost, Component.DeviceInfo, Component.Detachable, Component.StopListener {
    public static final ComponentType<GraphicsCard> TYPE = new ComponentType<>("gpu", Map.ofEntries(
            entry("getActiveBuffer", direct("Selected page (zero is the screen)", (g,c,a) -> new Object[]{g.active})),
            entry("setActiveBuffer", direct("Select a page and return the previous index", (g,c,a) -> g.select(a.checkInteger(0)))),
            entry("buffers", direct("Allocated page indices", (g,c,a) -> new Object[]{List.copyOf(g.pages.keySet())})),
            entry("allocateBuffer", direct("Allocate a page in video RAM", GraphicsCard::allocate)),
            entry("freeBuffer", direct("Release a page", (g,c,a) -> g.free(optional(a, 0, g.active)))),
            entry("freeAllBuffers", direct("Release all pages", (g,c,a) -> new Object[]{g.clear()})),
            entry("totalMemory", direct("Video RAM in cells", (g,c,a) -> new Object[]{g.capacity()})),
            entry("freeMemory", direct("Unallocated cells", (g,c,a) -> new Object[]{g.capacity() - g.used})),
            entry("getBufferSize", direct("Dimensions of the requested page", (g,c,a) -> {
                int index = optional(a, 0, g.active);
                return g.withPage(index, c, a, (gpu,s,caller,args) -> new Object[]{s.width, s.height});
            })),
            entry("bitblt", direct("Copy a rectangle between pages", GraphicsCard::bitblt)),
            entry("bind", new Callback<>("Select a visible screen", (d,c,a) -> {
                // Lua next(component.list("screen")) also passes the device type. Only false opts out.
                boolean reset = !a.isDefined(1) || !Boolean.FALSE.equals(a.checkAny(1));
                return d.bind(c, a.checkString(0), reset);
            })),
            entry("getScreen", new Callback<>("Bound screen address", Integer.MAX_VALUE, Callback.Access.METHOD, (d,c,a) ->
                    d.withPage(0, c, a, (gpu,s,caller,args) -> new Object[]{gpu.address.toString()}))),
            entry("maxResolution", operation("Maximum dimensions", (g,s,c,a) ->
                    g.active == 0 ? new Object[]{g.width(s), g.height(s)} : new Object[]{s.width, s.height})),
            entry("getResolution", operation("Current dimensions", (g,s,c,a) -> new Object[]{s.width, s.height})),
            entry("getViewport", operation("Visible dimensions", (g,s,c,a) ->
                    new Object[]{s.viewportWidth(), s.viewportHeight()})),
            entry("setViewport", direct("Crop the visible area", (g,c,a) -> g.resize(c, a, true))),
            entry("setResolution", direct("Resize", (g,c,a) -> g.resize(c, a, false))),
            entry("maxDepth", operation("Maximum color depth", (g,s,c,a) -> new Object[]{g.depth(s)})),
            entry("getDepth", operation("Current color depth", (g,s,c,a) -> new Object[]{s.depth()})),
            entry("setDepth", operation(16, 16, 16, "Change color depth", (g,s,c,a) -> {
                int depth = a.checkInteger(0);
                if (depth > g.depth(s)) throw new IllegalArgumentException("unsupported depth");
                return new Object[]{s.setDepth(depth)};
            })),
            entry("getPaletteColor", operation("Read palette RGB", (g,s,c,a) ->
                    new Object[]{s.colors.palette(a.checkInteger(0))})),
            entry("setPaletteColor", operation(2, 8, 16, "Change palette RGB", (g,s,c,a) ->
                    new Object[]{s.setPalette(a.checkInteger(0), a.checkInteger(1))})),
            entry("getForeground", operation("Text RGB", (g,s,c,a) -> selected(s.foreground))),
            entry("getBackground", operation("Background RGB", (g,s,c,a) -> selected(s.background))),
            entry("setForeground", operation(32, 64, 128, "Set text RGB", (g,s,c,a) -> color(s, a, true))),
            entry("setBackground", operation(32, 64, 128, "Set background RGB", (g,s,c,a) -> color(s, a, false))),
            entry("get", operation("Read cell", (g,s,c,a) -> {
                var cell = s.stored(a.checkInteger(0), a.checkInteger(1));
                int fg = cell.foreground(), bg = cell.background();
                String text = Character.toString(cell.codePoint());
                if (s.depth() == 24) return new Object[]{text, fg, bg};
                return new Object[]{text, s.colors.rgb(fg), s.colors.rgb(bg),
                        fg < 0 ? ~fg : null, bg < 0 ? ~bg : null};
            })),
            entry("set", operation(64, 128, 256, "Write text", (g,s,c,a) -> {
                int x = a.checkInteger(0), y = a.checkInteger(1);
                String text = a.checkString(2);
                boolean vertical = a.isDefined(3) && a.checkBoolean(3);
                int n = text.codePointCount(0, text.length());
                var area = s.clip(x, y, vertical ? 1 : n, vertical ? n : 1);
                return draw(c, g.active, area, 2, () -> s.set(x, y, text, vertical));
            })),
            entry("fill", operation(32, 64, 128, "Paint rectangle", (g,s,c,a) -> {
                var area = s.clip(a.checkInteger(0), a.checkInteger(1), a.checkInteger(2), a.checkInteger(3));
                String text = a.checkString(4);
                if (text.codePointCount(0, text.length()) != 1) throw new IllegalArgumentException("expected one character");
                int cp = text.codePointAt(0);
                return draw(c, g.active, area, cp == ' ' ? 0.1 : 1, () -> s.fill(area, cp));
            })),
            entry("copy", operation(16, 32, 64, "Copy rectangle by offset", (g,s,c,a) -> {
                int x = a.checkInteger(0), y = a.checkInteger(1), w = a.checkInteger(2), h = a.checkInteger(3);
                int dx = a.checkInteger(4), dy = a.checkInteger(5);
                var area = s.clip(s, x, y, w, h, dx, dy);
                return draw(c, g.active, area, 0.25, () -> s.copy(s, area, dx, dy));
            }))
    ));

    private final DisplayTier tier;
    private UUID address;
    private final Map<Integer, TextScreen> pages = new TreeMap<>();
    @Override public void detach(CallContext caller) {
        release.accept(caller);
        caller.cancelShutdown(release);
        address = null;
    }

    private final Consumer<CallContext> release = caller -> clear();
    private int active;
    private int used;
    private int next = 1;

    public GraphicsCard() { tier = null; }

    public GraphicsCard(DisplayTier tier) { this.tier = java.util.Objects.requireNonNull(tier); }

    private static Callback<GraphicsCard> direct(String doc, Callback.Handler<GraphicsCard> handler) {
        return new Callback<>(doc, 64, Callback.Access.METHOD, handler);
    }

    private static int optional(Arguments args, int index, int fallback) {
        return args.isDefined(index) ? args.checkInteger(index) : fallback;
    }

    private DisplayTier memoryTier() { return tier == null ? DisplayTier.THREE : tier; }

    @Override
    public Map<String, String> deviceInfo() {
        var rates = new java.util.StringJoiner("/");
        for (var name : List.of("setBackground", "setForeground", "setPaletteColor", "set", "copy", "fill")) {
            rates.add(Integer.toString(20 * TYPE.methods().get(name).deviceLimit().applyAsInt(this)));
        }
        return Map.of("class", "display", "description", "Graphics controller",
                "vendor", "MightyPirates GmbH & Co. KG",
                "product", tier == null ? "True color GPU" : "MPG" + (tier.ordinal() + 1) + "000 GTZ",
                "capacity", Integer.toString(memoryTier().width * memoryTier().height),
                "width", Integer.toString(tier == null ? 24 : tier.depth), "clock", rates.toString());
    }

    private int capacity() {
        var t = memoryTier();
        return t.width * t.height * (t.ordinal() + 1);
    }

    private TextScreen page(CallContext caller, int index) {
        if (index != 0) return pages.get(index);
        return address != null && caller.device(address) instanceof TextScreen s ? s : null;
    }

    private static Object[] missing(int index) {
        return index == 0 ? unbound() : new Object[]{null, "invalid buffer index"};
    }

    private Object[] select(int index) {
        if (index != 0 && !pages.containsKey(index)) return missing(index);
        int previous = active;
        active = index;
        return new Object[]{previous};
    }

    private Object[] allocate(CallContext caller, Arguments args) {
        int w = optional(args, 0, memoryTier().width);
        int h = optional(args, 1, memoryTier().height);
        if (w <= 0 || h <= 0) return new Object[]{null, "invalid page dimensions: must be greater than zero"};
        if ((long) w * h > capacity() - used) return new Object[]{null, "not enough video memory"};
        caller.onShutdown(release);
        int index = next;
        pages.put(index, new TextScreen(w, h, tier == null ? 24 : tier.depth));
        used += w * h;
        while (pages.containsKey(next)) next++;
        return new Object[]{index};
    }

    @Override
    public double directCost(String method, Arguments args, double standard) {
        if (method.equals("bitblt")) {
            if (optional(args, 0, 0) != 0) return 0;
            var source = pages.get(optional(args, 5, active));
            if (source == null) return 0;
            if (!source.dirty) return 0.001;
            var t = memoryTier();
            return (0.5 * (1 << t.ordinal())) * source.width * source.height / (t.width * t.height);
        }
        return switch (method) {
            case "set", "fill", "copy", "setBackground", "setForeground", "setPaletteColor" ->
                    active == 0 ? standard : 0;
            default -> standard;
        };
    }

    /** The original GPU charges the requested area before clipping. VRAM writes are free. */
    private static Object[] draw(CallContext caller, int page, TextScreen.Area area, double rate, Runnable operation) {
        long cells = area.requestedCells();
        if (page == 0 && cells > 0 && !caller.consumeEnergy(rate * cells / TextScreen.BASIC_CELLS)) {
            return new Object[]{null, "not enough energy"};
        }
        if (!area.empty()) operation.run();
        return new Object[]{true};
    }

    private Object[] bitblt(CallContext caller, Arguments args) {
        int dst = optional(args, 0, 0);
        var target = page(caller, dst);
        if (target == null) return missing(dst);
        int src = optional(args, 5, active);
        var source = src == dst ? target : page(caller, src);
        if (source == null) return missing(src);
        var shared = dst == 0 ? target : source;
        synchronized (shared) {
            if ((dst == 0 || src == 0) && !supports(shared)) return unbound();
            int x = optional(args, 6, 1);
            int y = optional(args, 7, 1);
            long dx = (long) optional(args, 1, 1) - x;
            long dy = (long) optional(args, 2, 1) - y;
            var area = target.clip(source, x, y, optional(args, 3, target.width), optional(args, 4, target.height), dx, dy);
            return draw(caller, dst, area, 0.25 / 15, () -> {
                target.copy(source, area, dx, dy);
                if (src != 0 && dst == 0) source.dirty = false;
            });
        }
    }

    private Object[] free(int index) {
        var page = pages.remove(index);
        if (page == null) return new Object[]{null, "no buffer at index"};
        if (active == index) active = 0;
        used -= page.width * page.height;
        next = Math.min(index, next);
        return new Object[]{true};
    }

    private int clear() {
        int count = pages.size();
        pages.clear();
        next = 1;
        active = used = 0;
        return count;
    }

    /** Persist the binding even when the screen is temporarily unreachable. */
    public UUID binding() { return address; }

    /** A host checkpoint can load before the screen. All operations still check live visibility. */
    public void restoreBinding(UUID screen) { address = screen; }

    public void writePages(DataOutputStream out) throws IOException {
        out.writeInt(active);
        out.writeInt(pages.size());
        for (var entry : pages.entrySet()) {
            out.writeInt(entry.getKey());
            out.writeBoolean(entry.getValue().dirty);
            entry.getValue().write(out);
        }
    }

    public void readPages(CallContext caller, DataInputStream in) throws IOException {
        int selected = in.readInt();
        int count = in.readInt();
        if (count < 0 || count > capacity()) throw new IOException("Invalid page count");
        var restored = new TreeMap<Integer, TextScreen>();
        int cells = 0;
        for (int i = 0; i < count; i++) {
            int index = in.readInt();
            if (index < 1 || index > capacity() || restored.containsKey(index)) throw new IOException("Invalid page index");
            boolean dirty = in.readBoolean();
            var page = TextScreen.readPage(in, capacity() - cells, tier == null ? 24 : tier.depth);
            page.dirty = dirty;
            restored.put(index, page);
            cells += page.width * page.height;
        }
        if (selected != 0 && !restored.containsKey(selected)) throw new IOException("Invalid active page");
        if (!restored.isEmpty()) caller.onShutdown(release);
        clear();
        pages.putAll(restored);
        active = selected;
        used = cells;
        while (pages.containsKey(next)) next++;
    }

    private int width(TextScreen s) { return tier == null ? s.maxWidth : Math.min(s.maxWidth, tier.width); }
    private int height(TextScreen s) { return tier == null ? s.maxHeight : Math.min(s.maxHeight, tier.height); }
    private int depth(TextScreen s) { return tier == null ? s.maxDepth : Math.min(s.maxDepth, tier.depth); }

    private boolean supports(int w, int h) {
        return tier == null || (w <= tier.width && h <= tier.width && (long) w * h <= tier.width * tier.height);
    }

    private Object[] resize(CallContext caller, Arguments args, boolean viewport) {
        int w = args.checkInteger(0);
        int h = args.checkInteger(1);
        if (active != 0) return new Object[]{false};
        return withPage(0, caller, args, (gpu,s,c,a) -> {
            if (!supports(w, h)) throw new IllegalArgumentException("unsupported resolution");
            boolean changed = viewport ? s.viewport(w, h) : s.resize(w, h);
            if (changed) caller.emitFrom(address, "screen_resized", w, h);
            return new Object[]{changed};
        });
    }

    private Object[] bind(CallContext caller, String id, boolean reset) {
        var target = UUID.fromString(id);
        if (!(caller.device(target) instanceof TextScreen s)) return new Object[]{null, "no such screen"};
        synchronized (s) {
            boolean resized = (reset || !supports(s.width, s.height)) && s.resize(width(s), height(s));
            if (reset || s.depth() > depth(s)) s.setDepth(depth(s));
            if (reset) {
                s.foreground = 0xffffff;
                s.background = 0;
            }
            if (reset || !target.equals(address)) pages.values().forEach(page -> page.dirty = true);
            address = target;
            if (resized) caller.emitFrom(address, "screen_resized", s.width, s.height);
            return new Object[]{true};
        }
    }

    @Override public void stopped(CallContext caller, String error) {
        if (address == null || !(caller.device(address) instanceof TextScreen screen)) return;
        String message = switch (error) {
            case null -> null;
            case "no RAM" -> "No RAM is installed in the computer.";
            case "no CPU" -> "No CPU is installed in the computer.";
            case "too many components" -> "Too many components connected to the computer.";
            case "not enough memory" -> "Out of memory.";
            case "not enough energy" -> "Not enough energy.";
            default -> error;
        };
        screen.stopped(width(screen), height(screen), depth(screen), message);
    }

    // A different card can switch this screen to a mode the bound card cannot drive.
    private boolean supports(TextScreen screen) {
        return supports(screen.width, screen.height) && screen.depth() <= depth(screen);
    }

    private static Object[] unbound() { return new Object[]{null, "no screen"}; }

    @FunctionalInterface
    private interface Operation {
        Object[] apply(GraphicsCard gpu, TextScreen screen, CallContext caller, Arguments args);
    }

    private static Callback<GraphicsCard> operation(String doc, Operation op) {
        return new Callback<>(doc, Integer.MAX_VALUE, Callback.Access.METHOD, onPage(op));
    }

    private static Callback<GraphicsCard> operation(int one, int two, int three, String doc, Operation op) {
        return new Callback<>(doc, 16, Callback.Access.METHOD, onPage((gpu, page, caller, args) -> {
            var result = op.apply(gpu, page, caller, args);
            if (gpu.active != 0) page.dirty = true;
            return result;
        }), gpu -> switch (gpu.tier) {
            case ONE -> one;
            case TWO -> two;
            case THREE -> three;
            case null -> 16; // Custom untiered displays retain the original rate.
        });
    }

    private static Callback.Handler<GraphicsCard> onPage(Operation op) {
        return (gpu, caller, args) -> gpu.withPage(gpu.active, caller, args, op);
    }

    private Object[] withPage(int index, CallContext caller, Arguments args, Operation op) {
        var screen = page(caller, index);
        if (screen == null) return missing(index);
        synchronized (screen) {
            if (index == 0 && !supports(screen)) return unbound();
            return op.apply(this, screen, caller, args);
        }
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
