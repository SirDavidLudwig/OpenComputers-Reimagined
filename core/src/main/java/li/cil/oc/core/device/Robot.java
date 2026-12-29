package li.cil.oc.core.device;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.runtime.EnergyBuffer;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

import static java.util.Map.entry;

/** A mobile controller. All world and inventory operations run on the host thread. */
public final class Robot {
    private static final int FORMAT = 0x52425401; // RBT v1
    private static final double MOVE_COST = 15;
    private static final int ACTION_TICKS = 8;
    public static final double COST_PER_TICK = 0.25;

    public enum Direction {
        NORTH, EAST, SOUTH, WEST, UP, DOWN;

        private static final Direction[] COMPASS = {NORTH, EAST, SOUTH, WEST};

        Direction rotate(int steps) { return COMPASS[Math.floorMod(ordinal() + steps, 4)]; }
    }

    public record Tool(int damage, int maximum) {}
    public record Detection(boolean blocked, String kind) {}
    public enum Action { SWING, USE, PLACE }
    /** Direction and optional face are absolute. Duration is in seconds, slot is zero-based. */
    public record Interaction(Action action, Direction direction, Direction face, boolean sneaky,
                              double duration, int slot) {}
    public record Result(boolean success, String reason) {}

    /** Zero-based slots. The host owns stacks, metadata, and inventory change notifications. */
    public interface Inventory {
        int size();
        int count(int slot);
        int space(int slot);
        boolean matches(int from, int to, boolean exact);
        void transfer(int from, int to, int amount);
        void swap(int from, int to);
    }

    public interface Host {
        default boolean drone() { return false; }
        /** Absent when the chassis has no cargo slots. */
        default Inventory inventory() { return null; }
        default Tool tool() { return null; }
        default boolean compare(Direction direction, int slot, boolean fuzzy) { return false; }
        /** Transfer up to count items and return the amount actually moved. */
        default int exchange(Direction direction, int slot, int count, boolean drop) { return 0; }
        Detection detect(Direction direction);
        /** A host can defer permission events until move commits, avoiding duplicate notifications. */
        default Detection checkMove(Direction direction) { return detect(direction); }
        /** Recheck the destination and move atomically. Leave the world unchanged on rejection. */
        boolean move(Direction direction);
        /** Return null while a multi-tick interaction is still in progress. */
        default Result interact(Interaction request) { return new Result(false, "unsupported"); }
    }

    public static final ComponentType<Robot> TYPE = new ComponentType<>("robot", Map.ofEntries(
            entry("name", new Callback<>("Robot name", (d,c,a) -> new Object[]{d.name})),
            entry("getLightColor", new Callback<>("Activity light RGB", (d,c,a) -> new Object[]{d.lightColor()})),
            entry("setLightColor", new Callback<>("Set activity light RGB", (d,c,a) -> {
                d.color = a.checkInteger(0) & 0xffffff;
                c.pause(2);
                return new Object[]{d.lightColor()};
            })),
            entry("inventorySize", new Callback<>("Cargo slots", (d,c,a) -> new Object[]{d.size()})),
            entry("select", new Callback<>("Get or select a cargo slot", (d,c,a) -> {
                d.selected = d.slot(a);
                return new Object[]{d.selected + 1};
            })),
            entry("count", new Callback<>("Stack size", (d,c,a) -> d.quantity(a, false))),
            entry("space", new Callback<>("Remaining stack space", (d,c,a) -> d.quantity(a, true))),
            entry("compareTo", new Callback<>("Compare with the selected stack", (d,c,a) -> {
                int to = d.checkedSlot(a);
                return new Object[]{d.host.inventory().matches(d.selectedSlot(), to, a.isDefined(1) && a.checkBoolean(1))};
            })),
            entry("transferTo", new Callback<>("Move items from the selected slot", (d,c,a) -> {
                int to = d.checkedSlot(a);
                int amount = a.isDefined(1) ? Math.clamp(a.checkInteger(1), 0, 64) : 64;
                return new Object[]{d.transfer(to, amount)};
            })),
            entry("durability", new Callback<>("Remaining fraction of tool durability", (d,c,a) -> {
                var tool = d.host.tool();
                if (tool == null) return new Object[]{null, "no tool equipped"};
                if (tool.maximum() <= 0) return new Object[]{null, "tool cannot be damaged"};
                return new Object[]{1.0 - (double) tool.damage() / tool.maximum()};
            })),
            entry("compare", new Callback<>("Compare the selected block with the target", (d,c,a) ->
                    new Object[]{d.host.compare(d.side(a, false), d.selectedSlot(), a.isDefined(1) && a.checkBoolean(1))})),
            entry("drop", new Callback<>("Drop items or insert into an inventory", (d,c,a) -> d.exchange(c,a,true))),
            entry("suck", new Callback<>("Collect items or extract from an inventory", (d,c,a) -> d.exchange(c,a,false))),
            entry("swing", new Callback<>("Swing the equipped tool", (d,c,a) -> d.interact(c, a, Action.SWING))),
            entry("use", new Callback<>("Use a tool or activate a target", (d,c,a) -> d.interact(c, a, Action.USE))),
            entry("place", new Callback<>("Place from the selected slot", (d,c,a) -> d.interact(c, a, Action.PLACE))),
            entry("move", new Callback<>("Travel one cell", Robot::move)),
            entry("turn", new Callback<>("Turn clockwise or counterclockwise", Robot::turn)),
            entry("detect", new Callback<>("Inspect an adjacent cell", (d,c,a) -> {
                var target = d.host.detect(d.side(a, false));
                return new Object[]{target.blocked(), target.kind()};
            }))
    ));

    private final Host host;
    private final String name;
    private final EnergyBuffer battery;
    private int color = 0xF23030;
    private Direction facing;
    private int selected;

    public Robot(Host host, String name, Direction facing) {
        this(host, name, facing, new EnergyBuffer());
        battery.configure(20000, 20000, false);
    }

    private Robot(Host host, String name, Direction facing, EnergyBuffer battery) {
        this.host = Objects.requireNonNull(host);
        this.name = Objects.requireNonNull(name);
        this.battery = battery;
        if (facing == Direction.UP || facing == Direction.DOWN) throw new IllegalArgumentException("Invalid facing");
        this.facing = Objects.requireNonNull(facing);
    }

    private int size() {
        var cargo = host.inventory();
        return cargo == null ? 0 : cargo.size();
    }

    public int selectedSlot() {
        selected = Math.clamp(selected, 0, Math.max(0, size() - 1));
        return selected;
    }

    private int checkedSlot(Arguments args) {
        int slot = args.checkInteger(0);
        if (slot < 1 || slot > size()) throw new IllegalArgumentException("invalid slot");
        return slot - 1;
    }

    private int slot(Arguments args) { return args.isDefined(0) ? checkedSlot(args) : selectedSlot(); }

    private Object[] quantity(Arguments args, boolean space) {
        int slot = slot(args);
        if (size() == 0) return new Object[]{0};
        var cargo = host.inventory();
        return new Object[]{space ? cargo.space(slot) : cargo.count(slot)};
    }

    private boolean transfer(int to, int amount) {
        int from = selectedSlot();
        if (from == to || amount == 0) return true;
        var cargo = host.inventory();
        int count = cargo.count(from);
        if (count == 0) return false;
        if (cargo.count(to) > 0 && !cargo.matches(from, to, true)) {
            if (count > amount) return false;
            cargo.swap(from, to);
        } else {
            int moved = Math.min(Math.min(amount, count), cargo.space(to));
            if (moved <= 0) return false;
            cargo.transfer(from, to, moved);
        }
        return true;
    }

    private Direction relative(int side) {
        return switch (side) {
            case 0 -> Direction.DOWN;
            case 1 -> Direction.UP;
            case 2 -> facing.rotate(2);
            case 3 -> facing;
            case 4 -> facing.rotate(1);
            case 5 -> facing.rotate(-1);
            default -> throw new IllegalArgumentException("invalid side");
        };
    }

    private Direction side(Arguments args, boolean movement) {
        int side = args.checkInteger(0);
        var direction = relative(side);
        if (host.drone()) return direction;
        if (side > 3 || side == 2 && !movement) throw new IllegalArgumentException("unsupported side");
        return direction;
    }

    private Object[] exchange(CallContext caller, Arguments args, boolean drop) {
        var direction = side(args, false);
        int count = args.isDefined(1) ? Math.clamp(args.checkInteger(1), 0, 64) : 64;
        if (size() == 0 || count == 0) return new Object[]{false};
        int moved = host.exchange(direction, selectedSlot(), count, drop);
        if (moved > 0) caller.pause(host.drone() ? 2 * ACTION_TICKS : ACTION_TICKS);
        return new Object[]{drop || moved == 0 ? moved > 0 : moved};
    }

    private Object[] interact(CallContext caller, Arguments args, Action action) {
        var direction = side(args, false);
        Direction face = null;
        if (args.isDefined(1)) {
            int side = args.checkInteger(1);
            if (side == (args.checkInteger(0) ^ 1)) throw new IllegalArgumentException("unsupported side");
            face = relative(side);
        }
        boolean sneaky = args.isDefined(2) && args.checkBoolean(2);
        double duration = action == Action.USE && args.isDefined(3) ? args.checkDouble(3) : 0;
        if (!Double.isFinite(duration) || duration < 0) throw new IllegalArgumentException("invalid duration");
        int slot = selectedSlot();
        if (action == Action.PLACE && (size() == 0 || host.inventory().count(slot) == 0))
            return new Object[]{null, "nothing selected"};
        var result = host.interact(new Interaction(action, direction, face, sneaky, duration, slot));
        if (result == null) {
            caller.retryNextTick();
            return new Object[]{false, "in progress"};
        }
        if (result.success()) caller.pause(Math.max(host.drone() ? 2 * ACTION_TICKS : ACTION_TICKS, (int)Math.ceil(duration * 20)));
        return result.reason() == null ? new Object[]{result.success()} : new Object[]{result.success(), result.reason()};
    }

    private Object[] move(CallContext caller, Arguments args) {
        var direction = side(args, true);
        var target = host.checkMove(direction);
        if (target.blocked()) {
            caller.pause(ACTION_TICKS);
            return new Object[]{null, target.kind()};
        }
        if (!battery.consume(MOVE_COST)) return new Object[]{null, "not enough energy"};
        boolean moved = false;
        try {
            moved = host.move(direction);
        } finally {
            if (!moved) battery.charge(MOVE_COST);
        }
        caller.pause(ACTION_TICKS);
        return moved ? new Object[]{true} : new Object[]{null, "impossible move"};
    }

    private Object[] turn(CallContext caller, Arguments args) {
        boolean clockwise = args.checkBoolean(0);
        if (!battery.consume(2.5)) return new Object[]{null, "not enough energy"};
        facing = facing.rotate(clockwise ? 1 : -1);
        caller.pause(ACTION_TICKS);
        return new Object[]{true};
    }

    /** Save beside the machine image. The host saves position and actual inventory contents. */
    public byte[] snapshot() throws IOException {
        return DeviceImage.encode(FORMAT, out -> {
            out.writeUTF(name);
            out.writeByte(facing.ordinal());
            out.writeInt(selectedSlot());
            out.writeInt(color);
            battery.write(out);
        });
    }

    public static Robot restore(Host host, byte[] image) throws IOException {
        var in = DeviceImage.open(FORMAT, image);
        String name = in.readUTF();
        int heading = in.readUnsignedByte(), slot = in.readInt(), color = in.readInt();
        var battery = EnergyBuffer.read(in);
        if (heading >= Direction.COMPASS.length || slot < 0 || (color & ~0xffffff) != 0 || in.available() != 0)
            throw new IOException("Invalid robot image");
        var robot = new Robot(host, name, Direction.COMPASS[heading], battery);
        robot.selected = slot;
        robot.color = color;
        return robot;
    }

    public Direction facing() { return facing; }
    public int lightColor() { return color; }
    public EnergyBuffer battery() { return battery; }
}
