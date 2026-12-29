package li.cil.oc.core.device;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static li.cil.oc.core.device.Robot.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class RobotTest implements CallContext {
    record Cell(int x, int y, int z) {
        Cell step(Robot.Direction direction) {
            return switch (direction) {
                case UP -> new Cell(x, y + 1, z);
                case DOWN -> new Cell(x, y - 1, z);
                case NORTH -> new Cell(x, y, z - 1);
                case EAST -> new Cell(x + 1, y, z);
                case SOUTH -> new Cell(x, y, z + 1);
                case WEST -> new Cell(x - 1, y, z);
            };
        }
    }

    static class Cargo implements Robot.Inventory {
        final String[] items = {"stone", "stone", "log", null};
        final int[] counts = {10, 63, 2, 0};
        @Override public int size() { return counts.length; }
        @Override public int count(int slot) { return counts[slot]; }
        @Override public int space(int slot) { return 64 - count(slot); }
        @Override public boolean matches(int from, int to, boolean exact) {
            return java.util.Objects.equals(items[from], items[to]);
        }
        @Override public void transfer(int from, int to, int amount) {
            items[to] = items[from];
            counts[to] += amount;
            counts[from] -= amount;
            if (counts[from] == 0) items[from] = null;
        }
        @Override public void swap(int from, int to) {
            var item = items[from];
            int count = counts[from];
            items[from] = items[to];
            counts[from] = counts[to];
            items[to] = item;
            counts[to] = count;
        }
    }

    static class Grid implements Robot.Host {
        Cargo cargo = new Cargo();
        @Override public Cargo inventory() { return cargo; }

        Robot.Interaction last;

        @Override public Robot.Result interact(Robot.Interaction request) {
            last = request;
            var target = position.step(request.direction());
            if (unloaded.contains(target)) return new Robot.Result(false, "unloaded");
            return switch (request.action()) {
                case PLACE -> {
                    if (!blocks.add(target)) yield new Robot.Result(false, "solid");
                    if (--cargo.counts[request.slot()] == 0) cargo.items[request.slot()] = null;
                    yield new Robot.Result(true, null);
                }
                case USE -> blocks.contains(target) ? new Robot.Result(true, "block_activated")
                        : new Robot.Result(false, null);
                case SWING -> blocks.remove(target) ? new Robot.Result(true, "block")
                        : new Robot.Result(false, "air");
            };
        }

        Cell position = new Cell(0, 0, 0);
        final Set<Cell> blocks = new HashSet<>();
        final Set<Cell> unloaded = new HashSet<>();

        @Override public Robot.Detection detect(Robot.Direction direction) {
            boolean blocked = blocks.contains(position.step(direction));
            return new Robot.Detection(blocked, blocked ? "solid" : "air");
        }

        @Override public boolean move(Robot.Direction direction) {
            var next = position.step(direction);
            if (unloaded.contains(next) || blocks.contains(next)) return false;
            position = next;
            return true;
        }
    }

    private final Grid grid = new Grid();
    private final Robot robot = new Robot(grid, "Scout", NORTH);
    private final Component<Robot> component = new Component<>(Robot.TYPE, robot);
    private int delay;

    @Override public boolean signal(String event, Object... args) { return false; }
    @Override public void pause(int ticks) { delay = ticks; }

    private Object[] call(String method, Object... args) throws Exception {
        delay = 0;
        return component.invoke(method, this, args);
    }

    @Test void restoreKeepsControllerStateAndChargeButUsesTheHostsWorld() throws Exception {
        call("turn", true);
        call("move", 3);
        call("select", 3);
        assertArrayEquals(new Object[]{0xF23030}, call("getLightColor"));
        assertArrayEquals(new Object[]{0x123456}, call("setLightColor", 0x123456));
        assertEquals(2, delay);
        var saved = robot.snapshot();
        var next = new Grid();
        next.position = grid.position;
        var loaded = Robot.restore(next, saved);
        assertEquals(EAST, loaded.facing());
        assertEquals(19982.5, loaded.battery().stored());
        var proxy = new Component<>(Robot.TYPE, loaded);
        assertArrayEquals(new Object[]{"Scout"}, proxy.invoke("name", this));
        assertArrayEquals(new Object[]{0x123456}, proxy.invoke("getLightColor", this));
        assertArrayEquals(new Object[]{3}, proxy.invoke("select", this));
        proxy.invoke("move", this, 3);
        assertEquals(new Cell(2,0,0), next.position);
        assertEquals(new Cell(1,0,0), grid.position);
        saved[4] ^= 1;
        assertThrows(java.io.IOException.class, () -> Robot.restore(next, saved));
        assertThrows(java.io.IOException.class, () -> Robot.restore(next, new byte[0]));
    }

    @Test void snapshotRestoresAnEmptyBattery() throws Exception {
        robot.battery().consume(20000);
        var restored = Robot.restore(grid, robot.snapshot());
        assertEquals(0, restored.battery().stored());
        assertFalse(restored.battery().unlimited());
    }

    @Test void worldInventoryAndToolCallsValidateAndUseRelativeSides() throws Exception {
        assertArrayEquals(new Object[]{null, "no tool equipped"}, call("durability"));
        assertArrayEquals(new Object[]{false}, call("compare", 3, true));
        assertArrayEquals(new Object[]{false}, call("drop", 0, 0));
        assertArrayEquals(new Object[]{false}, call("suck", 1));
        assertEquals(0, delay);
        assertThrows(IllegalArgumentException.class, () -> call("drop", 2));
        assertThrows(IllegalArgumentException.class, () -> call("suck", 4));
        assertThrows(IllegalArgumentException.class, () -> call("compare", 1, "yes"));
    }

    @Test void adjacentTransfersReportActualCountsAndPauseOnlyOnSuccess() throws Exception {
        var proxy = new Component<>(Robot.TYPE, new Robot(new Grid() {
            @Override public Robot.Tool tool() { return new Robot.Tool(3, 4); }
            @Override public int exchange(Robot.Direction side, int slot, int count, boolean drop) {
                assertEquals(EAST, side);
                assertEquals(2, slot);
                assertEquals(drop ? 64 : 5, count);
                return drop ? 1 : 3;
            }
        }, "Scout", EAST));
        assertArrayEquals(new Object[]{0.25}, proxy.invoke("durability", this));
        proxy.invoke("select", this, 3);
        assertArrayEquals(new Object[]{true}, proxy.invoke("drop", this, 3, 500));
        assertEquals(8, delay);
        delay = 0;
        assertArrayEquals(new Object[]{3}, proxy.invoke("suck", this, 3, 5));
        assertEquals(8, delay);
    }

    @Test void selectionMergesSplitsAndSwapsWithoutLosingItems() throws Exception {
        assertArrayEquals(new Object[]{4}, call("inventorySize"));
        assertArrayEquals(new Object[]{1}, call("select"));
        assertArrayEquals(new Object[]{10}, call("count"));
        assertArrayEquals(new Object[]{1}, call("space", 2));
        assertArrayEquals(new Object[]{true}, call("compareTo", 2));
        assertArrayEquals(new Object[]{false}, call("compareTo", 3));
        assertArrayEquals(new Object[]{true}, call("transferTo", 2));
        assertArrayEquals(new Object[]{false}, call("transferTo", 2));
        assertArrayEquals(new Object[]{false}, call("transferTo", 3, 8));
        assertArrayEquals(new Object[]{true}, call("transferTo", 4, 3));
        assertArrayEquals(new Object[]{true}, call("transferTo", 3));
        assertArrayEquals(new int[]{2, 64, 6, 3}, grid.cargo.counts);
        assertArrayEquals(new String[]{"log", "stone", "stone", "stone"}, grid.cargo.items);
        assertArrayEquals(new Object[]{4}, call("select", 4));
        assertThrows(IllegalArgumentException.class, () -> call("select", 0));
        assertThrows(IllegalArgumentException.class, () -> call("transferTo", 5));
        assertArrayEquals(new Object[]{4}, call("select"));
        grid.cargo = null;
        assertArrayEquals(new Object[]{0}, call("inventorySize"));
        assertArrayEquals(new Object[]{0}, call("count"));
        assertArrayEquals(new Object[]{0}, call("space"));
        assertThrows(IllegalArgumentException.class, () -> call("select", 1));
    }

    @Test void actionsUseTheRotatedFaceAndSelectedCargoOnlyOnSuccess() throws Exception {
        call("turn", true);
        call("select", 4);
        assertArrayEquals(new Object[]{null, "nothing selected"}, call("place", 3));
        assertNull(grid.last);
        call("select", 3);
        assertArrayEquals(new Object[]{true}, call("place", 3));
        assertEquals(8, delay);
        assertEquals(Set.of(new Cell(1, 0, 0)), grid.blocks);
        assertArrayEquals(new Object[]{false, "solid"}, call("place", 3));
        assertEquals(0, delay);
        assertArrayEquals(new Object[]{1}, call("count"));
        assertArrayEquals(new Object[]{true, "block_activated"}, call("use", 3, 4, true, 0.25));
        assertEquals(new Robot.Interaction(Robot.Action.USE, EAST, SOUTH, true, 0.25, 2), grid.last);
        assertEquals(8, delay);
        assertArrayEquals(new Object[]{true, "block_activated"}, call("use", 3, null, false, 1.5));
        assertEquals(30, delay);
        assertThrows(IllegalArgumentException.class, () -> call("use", 3, null, false, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> call("swing", 3, 2));
        assertThrows(IllegalArgumentException.class, () -> call("place", 2));
        assertArrayEquals(new Object[]{true, "block"}, call("swing", 3));
        assertEquals(8, delay);
        assertArrayEquals(new Object[]{false, "air"}, call("swing", 3));
        assertEquals(0, delay);
        assertTrue(grid.blocks.isEmpty());
    }

    @Test void localSidesFollowTheRobotAndUseOriginalPowerAndDelays() throws Exception {
        assertEquals(20000, robot.battery().capacity());
        assertFalse(robot.battery().unlimited());
        assertArrayEquals(new Object[]{false, "air"}, call("detect", 3));
        assertArrayEquals(new Object[]{true}, call("turn", true));
        assertEquals(8, delay);
        assertEquals(EAST, robot.facing());
        assertEquals(19997.5, robot.battery().stored());
        assertArrayEquals(new Object[]{true}, call("move", 3));
        assertEquals(8, delay);
        assertEquals(new Cell(1, 0, 0), grid.position);
        assertEquals(19982.5, robot.battery().stored());
        call("move", 1);
        assertEquals(new Cell(1, 1, 0), grid.position);
        call("move", 2);
        call("move", 0);
        assertEquals(new Cell(0, 0, 0), grid.position);
        for (var facing : new Robot.Direction[]{NORTH, WEST, SOUTH, EAST}) {
            call("turn", false);
            assertEquals(facing, robot.facing());
        }
    }

    @Test void movementChecksCanDeferPermissionEventsUntilCommit() throws Exception {
        var mobile = new Robot(new Grid() {
            @Override public Robot.Detection detect(Robot.Direction direction) {
                throw new AssertionError("A move should not also run the guest detect command");
            }

            @Override public Robot.Detection checkMove(Robot.Direction direction) {
                return new Robot.Detection(false, "replaceable");
            }
        }, "Scout", NORTH);
        var proxy = new Component<>(Robot.TYPE, mobile);
        assertArrayEquals(new Object[]{true}, proxy.invoke("move", this, 3));
        assertEquals(19985, mobile.battery().stored());
    }

    @Test void obstructionsAndUnloadedDestinationsNeverConsumePowerOrMove() throws Exception {
        grid.blocks.add(new Cell(0, 0, -1));
        grid.unloaded.add(new Cell(0, 1, 0));
        assertArrayEquals(new Object[]{true, "solid"}, call("detect", 3));
        assertArrayEquals(new Object[]{null, "solid"}, call("move", 3));
        assertEquals(8, delay);
        assertArrayEquals(new Object[]{null, "impossible move"}, call("move", 1));
        assertEquals(8, delay);
        assertEquals(new Cell(0, 0, 0), grid.position);
        assertEquals(20000, robot.battery().stored());
    }

    @Test void aHostExceptionRefundsOnlyTheAttemptedMove() {
        var denied = new Robot(new Grid() {
            @Override public boolean move(Robot.Direction direction) { throw new IllegalStateException("unloaded"); }
        }, "Scout", NORTH);
        denied.battery().consume(100);
        var proxy = new Component<>(Robot.TYPE, denied);
        assertThrows(IllegalStateException.class, () -> proxy.invoke("move", this, 3));
        assertEquals(19900, denied.battery().stored());
    }

    @Test void insufficientPowerAndIllegalInputsLeaveEverythingAlone() throws Exception {
        robot.battery().configure(20000, 2, false);
        assertArrayEquals(new Object[]{null, "not enough energy"}, call("move", 3));
        assertEquals(0, delay);
        assertArrayEquals(new Object[]{null, "not enough energy"}, call("turn", false));
        assertThrows(IllegalArgumentException.class, () -> call("detect", 2));
        for (int side : new int[]{-1, 4, 5, 6}) assertThrows(IllegalArgumentException.class, () -> call("move", side));
        assertThrows(IllegalArgumentException.class, () -> call("turn", 1));
        assertThrows(IllegalArgumentException.class, () -> new Robot(grid, "Scout", UP));
        assertEquals(NORTH, robot.facing());
        assertEquals(new Cell(0, 0, 0), grid.position);
        assertEquals(2, robot.battery().stored());
    }

    @Test void droneActionsAddressAllAbsoluteSides() throws Exception {
        var host = new Grid() {
            @Override public boolean drone() { return true; }
        };
        var agent = new Component<>(Robot.TYPE,new Robot(host,"Bee",SOUTH));
        agent.invoke("place",this,5);
        assertEquals(EAST,host.last.direction());
        assertEquals(16,delay);
        agent.invoke("place",this,2);
        assertEquals(NORTH,host.last.direction());
        assertThrows(IllegalArgumentException.class,() -> agent.invoke("detect",this,6));
    }
}
