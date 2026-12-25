package li.cil.oc.core.lua;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.MachineHardware;
import li.cil.oc.core.runtime.RuntimeHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static li.cil.oc.core.runtime.Machine.State.*;
import static li.cil.oc.core.runtime.MachineHardware.Cpu.*;
import static li.cil.oc.core.runtime.MachineHardware.Ram.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class LuaLimitsTest {
    private ComputerRuntime runtime = runtime(ComputerConfig.DEFAULT);

    private ComputerRuntime runtime(ComputerConfig config) {
        return ComputerRuntime.builder(new RuntimeHost() {
            public long worldTime() { return 0; }
            public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
            public void save(UUID computer, String architecture, byte[] data) { fail(); }
        }).config(config).architecture("lua", LuaArchitecture::new).build();
    }

    private Machine boot(MachineHardware hardware, String source) throws Exception {
        var pc = runtime.createMachine("lua", UUID.randomUUID(), hardware);
        var chip = new Component<>(Eeprom.TYPE, new Eeprom());
        chip.invoke("set", pc, source);
        var node = runtime.network().addNode(Visibility.NETWORK);
        node.attach(chip, Visibility.NEIGHBORS);
        pc.node().connect(node);
        assertTrue(pc.start());
        return pc;
    }

    private static int run(Machine pc, int limit) {
        int ticks = 0;
        while (ticks < limit && (pc.state() == RUNNING || pc.state() == SLEEPING)) {
            pc.tick();
            ticks++;
        }
        return ticks;
    }

    private static void stopped(Machine pc, int limit) {
        run(pc, limit);
        assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
    }

    @Test
    void oversizedCopiesCannotEscapeThroughSignalsOrComponentArguments() throws Exception {
        try (var pc = boot(new MachineHardware(TWO, K192), """
                local value = string.rep("x", 60000)
                local payload = {value, value, value, value}
                local ok, result = pcall(computer.pushSignal, "bad", payload)
                assert(not ok or not result)
                local chip = component.proxy(...)
                local ok, reason = pcall(chip.get, payload)
                assert(not ok and reason:find("not enough memory"))
                assert(computer.pushSignal("ok", 42))
                local name, n = computer.pullSignal(0)
                assert(name == "ok" and n == 42)
                """)) {
            stopped(pc, 20);
        }
    }

    @Test
    void largeComponentResultsFailInsideTheProtectedCall() throws Exception {
        try (var pc = boot(new MachineHardware(ONE, K192), """
                local card = component.proxy(component.list("card")())
                local ok, reason = pcall(card.read)
                assert(not ok and reason:find("not enough memory"))
                assert(component.proxy(...).getSize() == 4096)
                """)) {
            var type = new ComponentType<byte[]>("card", Map.of("read", new Callback<>("Read", (d,c,a) ->
                    new Object[]{java.util.List.of(d, d, d)})));
            var node = runtime.network().addNode(Visibility.NETWORK);
            node.attach(new Component<>(type, new byte[70000]), Visibility.NEIGHBORS);
            pc.node().connect(node);
            stopped(pc, 20);
        }
    }

    @Test
    void signalsMustFitTheRemainingGuestMemory() throws Exception {
        try (var pc = boot(new MachineHardware(ONE, K192), """
                local s = string.rep("s", 120000)
                local name, bytes = computer.pullSignal()
                assert(#s + #bytes == 240000)
                """)) {
            run(pc, 10);
            assertEquals(SLEEPING, pc.state());
            assertTrue(pc.signal("large", new byte[120000]));
            run(pc, 10);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("not enough memory"));
        }
    }

    @Test
    void expandingBinaryStringsAndFormattedOutputMustFit() throws Exception {
        exhausted("local s = string.rep('x', 70000); local t = string.format('%s%s%s',s,s,s)");
        exhausted("local s = string.rep('x', 70000); local t = string.pack('zzz',s,s,s)");
    }

    @Test
    void bulkLibraryOperationsCannotBypassCapacity() throws Exception {
        exhausted("local t = table.create(30000)");
        exhausted("local t = string.pack('c200000', '')");
        exhausted("local s = string.rep('x', 500); local t = string.gsub(s, '.', s)");
        exhausted("local s = string.rep('x', 500); local t = s:gsub('.', function() return s end)");
        exhausted("local s = string.rep('x', 500); local t = s:gsub('.', {x=s})");
        exhausted("local s = string.rep('x', 500); local t = s:gsub('.', string.rep('%0', 500))");
        exhausted("tostring = function() return '' end; local s = string.rep('x', 200000)");
        exhausted("local t = table.move({}, 1, 99999, 2)");
        exhausted("local t = table.move({}, '4', '30000', 2)");
    }

    @Test
    void storedCoroutinesRetainClosedOverDataBeforeTheirFirstResume() throws Exception {
        exhausted("""
                local t = {}
                local function make()
                  local s = string.rep('x', 70000)
                  return coroutine.create(function() return s end)
                end
                for i=1,3 do t[i] = make() end
                computer.pullSignal()
                """);
    }

    @Test
    void validLibraryCallsAndProtectedAllocationFailuresCanContinue() throws Exception {
        try (var pc = boot(new MachineHardware(TWO, K192), """
                assert(not pcall(string.rep, 'x', 300000))
                assert(('x'):rep(3, '-') == 'x-x-x')
                assert(string.pack("c4", "test") == "test")
                assert(string.pack("z", "abc") == "abc"..string.char(0))
                assert(table.concat({3,4,5}, "-", 2) == "4-5")
                assert(string.gsub("abc", "(.)", "%1%1") == "aabbcc")
                assert(string.gsub("abc", ".", {a="1", b="2"}) == "12c")
                assert(string.gsub("abc", ".", function(c) return c:upper() end) == "ABC")
                assert(string.gsub(string.rep('x', 1000), 'z', string.rep('y', 1000)) == string.rep('x', 1000))
                assert(string.rep(9, "3") == "999")
                local s = string.rep("x", 70000)
                assert(string.format("%%%.2s%.1s%.1s", s,s,s) == "%xxxx")
                assert(string.pack("c70000", s) == s)
                """)) {
            stopped(pc, 40);
        }
    }

    @Test
    void guestMemoryTracksReachableDataWithoutDoubleCountingOrChargingOtherMachines() throws Exception {
        try (var pc = boot(new MachineHardware(TWO, K192, K256), """
                assert(computer.totalMemory() == 448 * 1024)
                local before = computer.freeMemory()
                assert(before > 300000 and before <= computer.totalMemory())
                local function allocate()
                  local s = string.rep("x", 65536)
                  local t = {s, s}
                  t.self = t
                  return function() return t end
                end
                local hold = allocate()
                computer.pullSignal(0)
                local used = before - computer.freeMemory()
                assert(used >= 65536 and used < 70000, tostring(used))
                hold = nil
                computer.pullSignal(0)
                assert(computer.freeMemory() > before - 2048)
                """);
             var other = boot(new MachineHardware(TWO, K192), """
                assert(computer.totalMemory() == 196608)
                assert(computer.freeMemory() > 180000)
                """)) {
            run(pc, 3);
            stopped(other, 20);
            stopped(pc, 20);
        }
    }

    private void exhausted(String code) throws Exception {
        try (var pc = boot(new MachineHardware(ONE, K192), code)) {
            run(pc, 90);
            assertEquals(CRASHED, pc.state(), code);
            assertTrue(pc.lastError().getMessage().contains("not enough memory"), pc.lastError().toString());
            assertFalse(pc.signal("stale"));
        }
    }

    @Test
    void enforcesLiveTablesStacksAndSuspendedCoroutines() throws Exception {
        exhausted("local t = {}; for i=1,30000 do t[i]=i end; computer.pullSignal()");
        exhausted("local t = {}; for i=1,10000 do t[i]={} end; computer.pullSignal()");
        exhausted("""
                local threads = {}
                for i = 1, 3 do
                  threads[i] = coroutine.create(function()
                    local s = string.rep("x", 80000)
                    coroutine.yield()
                    return s
                  end)
                  assert(coroutine.resume(threads[i]))
                end
                computer.pullSignal()
                """);
    }

    @Test
    void rejectsOversizedResultsBeforeYieldAndReclaimsShortLivedAllocations() throws Exception {
        exhausted("local s = string.rep('x', 200000)");
        exhausted("local s = ('x'):rep(100000, 'ab')");
        exhausted("local s = 'a'; for i=1,18 do s=s..s end");
        exhausted("local s = string.rep('x', 2000); local a = {}; for i=1,100 do a[i]=s end; local b=table.concat(a)");
        exhausted("local s = table.unpack({}, 1, 30000)");
        try (var pc = boot(new MachineHardware(ONE, K192), """
                local function transient() return #string.rep("x", 80000) end
                for i = 1, 100 do assert(transient() == 80000) end
                """)) {
            stopped(pc, 40);
        }
    }

    @Test
    void runtimeCanSetAShorterYieldTimeout() throws Exception {
        runtime = runtime(new ComputerConfig(1, 256, 3));
        try (var pc = boot(MachineHardware.DEFAULT, "while true do end")) {
            run(pc, 7);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"));
        }
        assertThrows(IllegalArgumentException.class, () -> new ComputerConfig(1, 256, 0));
    }

    @Test
    void fasterProcessorsFinishIdenticalWorkInFewerTicks() throws Exception {
        String work = "local x = 0; for i = 1, 150000 do x = x + 1 end; assert(x == 150000)";
        try (var low = boot(new MachineHardware(ONE, K512), work);
             var mid = boot(new MachineHardware(TWO, K512), work);
             var high = boot(new MachineHardware(THREE, K512), work)) {
            int slow = run(low, 100), normal = run(mid, 100), fast = run(high, 100);
            assertTrue(slow > normal && normal > fast, slow + "/" + normal + "/" + fast);
            for (var pc : java.util.List.of(low, mid, high)) assertEquals(STOPPED, pc.state());
        }
    }

    @Test
    void forcedSlicesAndChildYieldsDoNotResetTheWatchdog() throws Exception {
        for (var loop : new String[]{
                "while true do end",
                "local c = coroutine.create(function() while true do coroutine.yield() end end); while true do coroutine.resume(c) end",
                "while true do pcall(function() while true do end end) end",
                "local c = coroutine.create(function() while true do end end); while true do coroutine.resume(c) end"}) {
            try (var pc = boot(MachineHardware.DEFAULT, loop)) {
                run(pc, 100);
                assertEquals(RUNNING, pc.state());
                run(pc, 15);
                assertEquals(CRASHED, pc.state(), loop);
                assertTrue(pc.lastError().getMessage().contains("too long without yielding"));
                assertTrue(pc.start());
                run(pc, 10);
                assertEquals(RUNNING, pc.state());
            }
        }
    }

    @Test
    void genuineWaitsAndSynchronizedCallsResetTheDeadline() throws Exception {
        try (var pc = boot(MachineHardware.DEFAULT, """
                local chip = component.proxy(...)
                for n = 1, 6 do
                  for i = 1, 600000 do end
                  if n % 2 == 0 then computer.pullSignal(0) else chip.getData() end
                end
                """)) {
            stopped(pc, 500);
        }
    }
}
