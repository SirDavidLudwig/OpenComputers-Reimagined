package li.cil.oc.core.component;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ComponentRegistryTest {
    private interface Redstone {
        int getInput(int side);
    }

    private static final ComponentType<Redstone> REDSTONE = new ComponentType<>("redstone", Map.of(
            "getInput", new Callback<>("function(side:number):number",
                    (port, caller, args) -> new Object[]{port.getInput(args.checkInteger(0))})));
    private static final CallContext CALLER = (name, args) -> false;

    @Test
    void hostsCanReplaceOrOmitAnImplementationWithoutChangingTheContract() throws Exception {
        var first = ComponentRegistry.builder().register(REDSTONE, () -> side -> side + 1).build();
        var second = ComponentRegistry.builder().register(REDSTONE, () -> side -> 15).build();
        var empty = ComponentRegistry.builder().build();

        assertEquals(Set.of("redstone"), first.ids());
        var port = first.create("redstone");
        assertSame(REDSTONE, port.type());
        assertArrayEquals(new Object[]{4}, port.invoke("getInput", CALLER, 3.0));
        assertArrayEquals(new Object[]{15}, second.create("redstone").invoke("getInput", CALLER, 3));
        assertThrows(NoSuchElementException.class, () -> empty.create("redstone"));
    }

    @Test
    void wiredAndWirelessCardsShareTheModemNameButExposeDifferentMethods() throws Exception {
        var wirelessFlag = new Callback<Boolean>("function():boolean",
                (wireless, caller, args) -> new Object[]{wireless});
        var wired = new ComponentType<Boolean>("modem", Map.of("isWireless", wirelessFlag));
        var wireless = new ComponentType<Boolean>("modem", Map.of(
                "isWireless", wirelessFlag,
                "getStrength", new Callback<>("", (device, caller, args) -> new Object[]{10})));
        var registry = ComponentRegistry.builder()
                .register("wired_card", wired, () -> false)
                .register("wireless_card", wireless, () -> true)
                .build();
        assertEquals(Set.of("wired_card", "wireless_card"), registry.ids());
        assertThrows(NoSuchElementException.class, () -> registry.create("modem"));
        var a = registry.create("wired_card");
        var b = registry.create("wireless_card");
        assertEquals("modem", a.type().name());
        assertEquals("modem", b.type().name());
        assertArrayEquals(new Object[]{false}, a.invoke("isWireless", CALLER));
        assertArrayEquals(new Object[]{true}, b.invoke("isWireless", CALLER));
        assertThrows(NoSuchMethodException.class, () -> a.invoke("getStrength", CALLER));
        assertArrayEquals(new Object[]{10}, b.invoke("getStrength", CALLER));
    }

    @Test
    void createsFreshHardwareOnlyWhenRequested() throws Exception {
        var created = new AtomicInteger();
        var counter = new ComponentType<AtomicInteger>("counter", Map.of(
                "increment", new Callback<>("", (state, caller, args) -> new Object[]{state.incrementAndGet()})));
        var registry = ComponentRegistry.builder().register(counter, () -> {
            created.incrementAndGet();
            return new AtomicInteger();
        }).build();
        assertEquals(0, created.get());
        var a = registry.create("counter");
        var b = registry.create("counter");
        assertEquals(2, created.get());
        assertArrayEquals(new Object[]{1}, a.invoke("increment", CALLER));
        assertArrayEquals(new Object[]{2}, a.invoke("increment", CALLER));
        assertArrayEquals(new Object[]{1}, b.invoke("increment", CALLER));
    }

    @Test
    void rejectsDuplicateNamesAndKeepsPublishedRegistriesStable() {
        var builder = ComponentRegistry.builder().register(REDSTONE, () -> side -> 0);
        var conflicting = new ComponentType<String>("redstone", Map.of());
        assertThrows(IllegalArgumentException.class, () -> builder.register(conflicting, () -> "wrong type"));
        var registry = builder.build();
        builder.register(new ComponentType<String>("other", Map.of()), () -> "other");
        assertSame(REDSTONE, registry.create("redstone").type());
        assertEquals(Set.of("redstone"), registry.ids());
        assertThrows(UnsupportedOperationException.class, () -> registry.ids().clear());
        assertThrows(NoSuchElementException.class, () -> registry.create("other"));
    }

    @Test
    void rejectsMissingFactoriesAndDevices() {
        var builder = ComponentRegistry.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.register(" ", REDSTONE, () -> side -> 0));
        assertThrows(NullPointerException.class, () -> builder.register(REDSTONE, null));
        var registry = builder.register(REDSTONE, () -> null).build();
        assertThrows(NullPointerException.class, () -> registry.create("redstone"));
    }
}
