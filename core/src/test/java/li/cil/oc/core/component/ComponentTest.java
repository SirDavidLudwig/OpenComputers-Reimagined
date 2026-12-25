package li.cil.oc.core.component;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ComponentTest {
    private static final ComponentType<AtomicReference<String>> TYPE = new ComponentType<>("drive", Map.of(
            "getLabel", new Callback<>("function():string", 32, Callback.Access.METHOD,
                    (label, caller, args) -> new Object[]{label.get()}),
            "setLabel", new Callback<>("function(value:string):string", (label, caller, args) -> {
                label.set(args.checkAny(0) == null ? null : args.checkString(0));
                return new Object[]{label.get()};
            })));

    private final Component<AtomicReference<String>> drive = new Component<>(TYPE, new AtomicReference<>("old"));

    @Test
    void onlyExplicitlyDeclaredMethodsAreVisible() {
        var methods = drive.type().methods();
        assertEquals("drive", drive.type().name());
        assertEquals(Set.of("getLabel", "setLabel"), methods.keySet());
        assertEquals("function():string", methods.get("getLabel").doc());
        assertTrue(methods.get("getLabel").direct());
        assertEquals(32, methods.get("getLabel").directLimit());
        assertFalse(methods.get("setLabel").direct());
        assertThrows(NoSuchMethodException.class, () -> drive.invoke("toString", CALLER));
        assertThrows(NoSuchMethodException.class, () -> drive.invoke("getClass", CALLER));
    }

    @Test
    void driveReturnsTheUpdatedLabelAndRejectsInvalidWrites() throws Exception {
        assertArrayEquals(new Object[]{"old"}, drive.invoke("getLabel", CALLER));
        assertArrayEquals(new Object[]{"new"}, drive.invoke("setLabel", CALLER, "new"));
        assertArrayEquals(new Object[]{"new"}, drive.invoke("getLabel", CALLER));
        assertThrows(IllegalArgumentException.class, () -> drive.invoke("setLabel", CALLER, 42));
        assertThrows(IllegalArgumentException.class, () -> drive.invoke("setLabel", CALLER));
        assertArrayEquals(new Object[]{"new"}, drive.invoke("getLabel", CALLER));
        assertArrayEquals(new Object[]{null}, drive.invoke("setLabel", CALLER, (Object) null));
        assertArrayEquals(new Object[]{null}, drive.invoke("getLabel", CALLER));
    }

    @Test
    void anAliasCanShareTheOriginalCallbackAndAllItsReturnValues() throws Exception {
        var resolution = new Callback<int[]>("function():number,number",
                (size, caller, args) -> new Object[]{size[0], size[1]});
        var type = new ComponentType<>("gpu", Map.of("getResolution", resolution, "resolution", resolution));
        var gpu = new Component<>(type, new int[]{80, 25});
        assertArrayEquals(new Object[]{80, 25}, gpu.invoke("getResolution", CALLER));
        assertArrayEquals(new Object[]{80, 25}, gpu.invoke("resolution", CALLER));
    }

    @Test
    void keepsNoResultsNilAndOperationalFailuresDistinct() throws Exception {
        var failure = new IOException("disk removed");
        var type = new ComponentType<String>("disk", Map.of(
                "noop", new Callback<>("", (disk, caller, args) -> null),
                "nil", new Callback<>("", (disk, caller, args) -> new Object[]{null}),
                "read", new Callback<>("", (disk, caller, args) -> new Object[]{null, "not found"}),
                "write", new Callback<>("", (disk, caller, args) -> { throw failure; })));
        var disk = new Component<>(type, "test");
        assertEquals(0, disk.invoke("noop", CALLER).length);
        assertArrayEquals(new Object[]{null}, disk.invoke("nil", CALLER));
        assertArrayEquals(new Object[]{null, "not found"}, disk.invoke("read", CALLER));
        assertSame(failure, assertThrows(IOException.class, () -> disk.invoke("write", CALLER)));
    }

    @Test
    void snapshotsTheContractAndPassesTheCallerAtInvocation() throws Exception {
        var methods = new HashMap<String, Callback<String>>();
        methods.put("label", new Callback<>("", 0, Callback.Access.GETTER_SETTER,
                (device, caller, args) -> new Object[]{caller.signal("read", device)}));
        var type = new ComponentType<>("disk", methods);
        methods.clear();
        assertEquals(Callback.Access.GETTER_SETTER, type.methods().get("label").access());
        assertThrows(UnsupportedOperationException.class, () -> type.methods().clear());
        var disk = new Component<>(type, "example");
        assertArrayEquals(new Object[]{true}, disk.invoke("label", CALLER));
        assertArrayEquals(new Object[]{false}, disk.invoke("label", (name, args) -> false));
    }

    @Test
    void rejectsInvalidDefinitions() {
        assertThrows(IllegalArgumentException.class, () -> new ComponentType<>(" ", Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new ComponentType<>("drive", Map.of("", TYPE.methods().get("getLabel"))));
        assertThrows(IllegalArgumentException.class, () ->
                new Callback<>("", -1, Callback.Access.METHOD, (device, caller, args) -> null));
        assertThrows(NullPointerException.class, () -> new Component<>(TYPE, null));
    }

    private static final CallContext CALLER = (name, args) -> {
        assertEquals("read", name);
        assertArrayEquals(new Object[]{"example"}, args);
        return true;
    };
}
