package li.cil.oc.core.lua;

import li.cil.oc.core.ComputerConfig;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.MachineHardware;
import li.cil.oc.core.runtime.RuntimeHost;
import li.cil.repack.com.naef.jnlua.LuaState;
import li.cil.repack.com.naef.jnlua.LuaStateFiveThree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.provider.Arguments;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static li.cil.oc.core.runtime.Machine.State.*;
import static li.cil.oc.core.runtime.MachineHardware.Cpu.*;
import static li.cil.oc.core.runtime.MachineHardware.Ram.*;
import static li.cil.repack.com.naef.jnlua.LuaState.Library.*;
import static org.junit.jupiter.api.Assertions.*;

// Guest ticks enforce execution limits. Wall time only guards against a hung interpreter.
@Timeout(60)
class LuaLimitsTest {
    private UUID temporaryDisk;
    private final Thread owner = Thread.currentThread();
    private int timeReads;
    private boolean nativeEngine;
    private NativeLua nativeCpu;
    private ComputerRuntime runtime = runtime(ComputerConfig.DEFAULT);

    private ComputerRuntime runtime(ComputerConfig config) {
        return ComputerRuntime.builder(new RuntimeHost() {
            public long worldTime() {
                assertSame(owner, Thread.currentThread());
                return 20L * ++timeReads;
            }
            public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
            public void save(UUID computer, String architecture, byte[] data) { fail(); }
        }).config(config).architecture("lua", context -> nativeEngine ? (nativeCpu = new NativeLua(context, temporaryDisk)) : new CobaltArchitecture(context, temporaryDisk)).build();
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void oversizedCopiesCannotEscapeThroughSignalsOrComponentArguments(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void largeComponentResultsFailInsideTheProtectedCall(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void runtimeCanSetAShorterYieldTimeout(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        runtime = runtime(new ComputerConfig(1, 256, 3));
        try (var pc = boot(MachineHardware.DEFAULT, "while true do end")) {
            run(pc, 7);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"));
        }
        assertThrows(IllegalArgumentException.class, () -> new ComputerConfig(1, 256, 0));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void fasterProcessorsFinishIdenticalWorkInFewerTicks(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        String work = "local x = 0; for i = 1, 150000 do x = x + 1 end; assert(x == 150000)";
        try (var low = boot(new MachineHardware(ONE, K512), work);
             var mid = boot(new MachineHardware(TWO, K512), work);
             var high = boot(new MachineHardware(THREE, K512), work)) {
            int slow = run(low, 100), normal = run(mid, 100), fast = run(high, 100);
            assertTrue(slow > normal && normal > fast, slow + "/" + normal + "/" + fast);
            for (var pc : java.util.List.of(low, mid, high)) assertEquals(STOPPED, pc.state());
        }
    }

    static Stream<Arguments> patternCalls() {
        return Stream.of("s:find(p)", "s:match(p)", "s:gmatch(p)()", "s:gsub(p, 'ok')")
                .flatMap(call -> Stream.of(false, true).map(nativeEngine -> Arguments.of(nativeEngine, call)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("patternCalls")
    void patternBacktrackingSpendsCpuEvenOnShortInputs(boolean nativeEngine, String call) throws Exception {
        this.nativeEngine = nativeEngine;
        runtime = runtime(new ComputerConfig(1, 256, 2));
        // A finite search that completes quickly even on an unguarded VM.
        try (var pc = boot(new MachineHardware(ONE, K512),
                "local s, p = ('a'):rep(14), ('a?'):rep(12)..'b'; " + call)) {
            run(pc, 15);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"), pc.lastError().toString());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void longPatternSearchesYieldAndResumeWithExactCaptures(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(new MachineHardware(ONE, K512), """
                local s = ("x"):rep(6000) .. " [id=42]!"
                local a, b, id, n = s:find("%f[%[]%[(%a+)=(%d+)%]")
                assert(a == 6002 and b == 6008 and id == "id" and n == "42")
                """)) {
            run(pc, 4);
            assertEquals(RUNNING, pc.state());
            if (nativeEngine) {
                var image = pc.snapshot();
                pc.stop();
                pc.restore(image);
            }
            stopped(pc, 96);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void guardedPatternsKeepLuaSemantics(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(new MachineHardware(TWO, K512), """
                local pad = (" "):rep(512)
                local s = pad .. "ababa (a(b)c) 123 ab"
                assert(s:match("^(a.-b)%1a", 513) == "ab")
                assert(s:match("%b()") == "(a(b)c)")
                assert(s:match("(%d+)%s+%a+$", -6) == "123")
                assert(s:match("()(%a+)%s*$", -2) == #s-1)
                assert(s:find("a(b", 1, true) == 520)
                assert(not s:find("^ab", #s + 2))
                assert(not pcall(string.match, s, "[unfinished"))
                assert(not pcall(string.match, s, "%1"))
                local iter = (pad .. "a12 b34"):gmatch("(%a)(%d+)")
                local a, b = iter()
                assert(a == "a" and b == "12")
                a, b = iter()
                assert(a == "b" and b == "34" and iter() == nil)
                assert((pad .. "^ab"):gmatch("^%a+")() == "^ab")
                local out, count = s:gsub("(%a+)%s*(%d+)", "%%-%0-%2-%1")
                assert(out == s and count == 0)
                out, count = (pad .. "a1b2"):gsub("(%a)(%d)", "%%-%0-%2-%1", 1)
                assert(out == pad .. "%-a1-1-ab2" and count == 1)
                assert((pad .. "a1b2"):gsub("(%a)%d", {a="yes", b=false}) == pad .. "yesb2")
                assert((pad .. "a1b2"):gsub("(%a)(%d)", function(k,v) return v..k end) == pad .. "1a2b")
                assert((pad .. "z"):gsub("^()", "!") == "!" .. pad .. "z")
                assert((pad .. "aa"):gsub("a*$", "-") == pad .. "-")
                assert((pad .. string.char(0) .. "]"):match("%z([]])") == "]")
                """)) {
            stopped(pc, 100);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void largeLiteralCandidatesPayForRepeatedPrefixComparisons(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        runtime = runtime(new ComputerConfig(1, 256, 2));
        try (var pc = boot(new MachineHardware(ONE, K1024), """
                local text = ("a"):rep(20100)
                local needle = ("a"):rep(19999) .. "z"
                assert(not text:find(needle, 1, true))
                """)) {
            run(pc, 14);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"), pc.lastError().toString());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void guardedPatternBoundariesAndInvalidCaptures(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(new MachineHardware(TWO, K512), """
                local s = ("."):rep(512)..")"
                assert(s:find(")") == 513 and s:find(")",1,true) == 513)
                assert(not pcall(string.match, s, ")"))
                assert(not pcall(string.match, s, "%f"))
                if math.tointeger then
                  assert(not pcall(string.find, s, ".", math.huge))
                  assert(not pcall(string.gsub, s, "%s+", "", math.huge))
                end
                assert(not pcall(string.match, s, "%b("))
                local t = ("a"):rep(1500)
                local i,j = (t.."xyz"):find(t.."xyz", 1, true)
                assert(i==1 and j==1503)
                assert((t..t):match("^(a+)%1$") == t)
                assert(s:find("", #s+1) == #s+1)
                """)) {
            stopped(pc, 100);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void simpleLargeSubstitutionIsSlicedWithoutAResultTablePerByte(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(new MachineHardware(ONE, K1024), """
                local s = ("x"):rep(450000)
                local out, count = s:gsub(".", "")
                assert(out == "" and count == #s)
                local t = ("x"):rep(777)
                out, count = t:gsub("x", "%1!", 514)
                assert(out == ("x!"):rep(514)..t:sub(515) and count == 514)
                assert(t:gsub("$","!") == t.."!")
                """)) {
            run(pc, 2);
            assertEquals(RUNNING, pc.state());
            stopped(pc, 50);
        }
    }

    @Test
    void savedIteratorAndReplacementCallbackContinueInsideGuardedPatterns() throws Exception {
        nativeEngine = true;
        try (var pc = boot(MachineHardware.DEFAULT, """
                local words = ((" "):rep(512).."ab cd"):gmatch("(%a+)")
                assert(words() == "ab")
                local s = (" "):rep(512) .. "ab"
                local out = s:gsub("%a+", function(word)
                  computer.pullSignal(1)
                  return word .. words()
                end)
                assert(out == s .. "cd" and words() == nil)
                """)) {
            for (int i=0; i<20 && pc.state()==RUNNING; i++) pc.tick();
            assertEquals(SLEEPING, pc.state(), () -> String.valueOf(pc.lastError()));
            var image = pc.snapshot();
            pc.stop();
            pc.restore(image);
            stopped(pc, 40);
        }
    }

    @Test
    void guestFinalizersCannotRunOutsideHooksDuringCollectionOrCheckpoint() throws Exception {
        nativeEngine = true;
        try (var pc = boot(MachineHardware.DEFAULT, """
                local ran = false
                local function finalize() ran = true end
                local mt = {__gc = finalize, __index = {answer = 42}}
                local t = setmetatable({}, mt)
                assert(getmetatable(t) == mt and t.answer == 42 and mt.__gc == finalize)
                local protected = setmetatable({}, {__metatable = false})
                assert(not pcall(setmetatable, protected, mt) and mt.__gc == finalize)
                t = nil
                computer.freeMemory()
                computer.pullSignal(0)
                assert(not ran, "unmetered guest finalizer")
                """)) {
            run(pc, 2);
            var image = pc.snapshot();
            pc.stop();
            pc.restore(image);
            stopped(pc, 5);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "table.move({}, 1, 20000, 1)",
            "local t = setmetatable({}, {__len = function() return 20000 end}); table.insert(t, 1, 42)",
            "local t = setmetatable({}, {__len = function() return 20000 end}); table.remove(t, 1)",
            "local t = {}; for i=1,1500 do t[i]=1501-i end; table.sort(t)"
    })
    void nativeTableWorkSharesTheInstructionDeadline(String code) throws Exception {
        nativeEngine = true;
        runtime = runtime(new ComputerConfig(1, 256, 1));
        try (var pc = boot(new MachineHardware(ONE, K1024), code)) {
            run(pc, 14);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"), pc.lastError().toString());
        }
    }

    @Test
    void boundedTableOperationsKeepOverlapAndReturnValues() throws Exception {
        nativeEngine = true;
        try (var pc = boot(MachineHardware.DEFAULT, """
                local t = {}
                for i=1,600 do t[i] = i end
                assert(table.move(t, 1, 600, 2) == t and t[1] == 1 and t[601] == 600)
                assert(table.move(t, "2", "601", "1") == t and t[600] == 600)
                local calls = 0
                local virtual = setmetatable({7}, {__metatable=false, __len=function()
                  calls = calls+1
                  return calls == 1 and 1 or 20000
                end})
                table.insert(virtual, 1, 3)
                assert(calls == 1 and virtual[1] == 3 and virtual[2] == 7, "insert read length twice")
                calls = 0
                assert(table.remove(virtual, 1) == 3 and calls == 1, "remove read length twice")
                local copy = table.move(t, 1, 600, 1, {})
                table.insert(copy, 2, "two")
                assert(copy[3] == 2 and #copy == 601 and table.remove(copy, 2) == "two")
                assert(copy[2] == 2 and #copy == 600)
                assert(not pcall(table.move, t, 1, 600, math.maxinteger))
                assert(not pcall(table.move, t, math.mininteger, math.maxinteger, 0))
                assert(not pcall(table.insert, copy, 0, "oops"))
                assert(not pcall(table.remove, copy, 0))
                assert(table.remove(copy, #copy+1) == nil and copy[600] == 600)
                table.sort(copy, function(a,b) return a>b end)
                assert(copy[1] == 600 and copy[600] == 1)
                assert(string.rep("", 10000, "") == "" and string.rep("", 3, "-") == "--")
                assert(not pcall(string.rep, "", 1.5))
                """)) {
            stopped(pc, 40);
        }
    }

    @Test
    void emptyRepetitionDoesNotSendALargeCountToNativeCode() throws Exception {
        assertTrue(NativeLua.available());
        var lua = new LuaStateFiveThree(Integer.MAX_VALUE);
        try {
            for (var lib : java.util.List.of(BASE, COROUTINE, DEBUG, ERIS, MATH, STRING, TABLE, UTF8)) lua.openLib(lib);
            lua.setTop(0);
            // Observe the forwarded count without executing a potentially unbounded C loop.
            lua.load("""
                    local bootstrap, patterns = ...
                    local rep = string.rep
                    string.rep = function(s, n, sep)
                      assert(n < 10000, "large empty repetition reached native code")
                      return rep(s, n, sep)
                    end
                    assert(load(bootstrap))(function() end, "", nil, "key", 1, patterns)
                    assert(string.rep("", math.maxinteger, "") == "")
                    assert(string.rep("", "10000") == "")
                    assert(not pcall(string.rep, "", 1.5))
                    assert(string.rep("", 3, "x") == "xx")
                    """, "=test");
            lua.pushByteArray(LuaArchitecture.resource("native.lua"));
            lua.pushByteArray(LuaArchitecture.resource("patterns.lua"));
            lua.call(2, 0);
        } finally {
            lua.close();
        }
    }

    static Stream<Arguments> watchdogPrograms() {
        return Stream.of(
                "while true do end",
                "for i=1,900000 do coroutine.resume(coroutine.running()) end",
                "local c = coroutine.create(function() while true do coroutine.yield() end end); while true do coroutine.resume(c) end",
                "while true do pcall(function() while true do end end) end",
                "local c = coroutine.create(function() while true do end end); while true do coroutine.resume(c) end")
                .flatMap(loop -> Stream.of(false, true)
                        .map(nativeEngine -> Arguments.of(nativeEngine, loop)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("watchdogPrograms")
    void forcedSlicesAndChildYieldsDoNotResetTheWatchdog(boolean nativeEngine, String loop) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(MachineHardware.DEFAULT, loop)) {
            assertEquals(100, run(pc, 100));
            assertEquals(RUNNING, pc.state());
            run(pc, 15);
            assertEquals(CRASHED, pc.state(), loop);
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"));
            assertTrue(pc.start());
            assertEquals(10, run(pc, 10));
            assertEquals(RUNNING, pc.state());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void genuineWaitsAndSynchronizedCallsResetTheDeadline(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(MachineHardware.DEFAULT, """
                local chip = component.proxy(...)
                for n = 1, 6 do
                  for i = 1, 3000000 do end
                  if n % 2 == 0 then computer.pullSignal(0) else chip.setLabel("test") end
                end
                """)) {
            int elapsed = run(pc, 500);
            assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
            assertTrue(elapsed > 3 * ComputerConfig.DEFAULT.yieldTimeoutTicks(), "work ended after " + elapsed + " ticks");
        }
    }

    private static final Map<String, String> BUILTINS = new java.util.TreeMap<>();

    private static void cases(String prefix, String args, String names) {
        for (String name : names.split(" ")) BUILTINS.put(prefix + name, prefix + name + "(" + args + ")");
    }

    static {
        cases("", "true", "assert type tostring getmetatable");
        cases("", "f", "getfenv pcall");
        cases("", "f,_G", "setfenv");
        cases("", "f,f", "xpcall");
        cases("", "t", "ipairs next pairs rawlen unpack");
        cases("", "t,1", "rawget");
        cases("", "t,1,2", "rawset");
        cases("", "t,{}", "setmetatable");
        cases("", "1,1", "rawequal select");
        cases("", "'1'", "tonumber");
        cases("", "'return 1'", "loadstring load");
        cases("", "1,1,'number'", "checkArg");
        BUILTINS.put("error", "assert(not pcall(error, 'expected'))");
        cases("math.", "1", "abs acos asin atan ceil cos cosh deg exp floor frexp log log10 modf rad random randomseed sin sinh sqrt tan tanh");
        cases("math.", "1,1", "atan2 fmod ldexp max min mod pow");
        cases("bit32.", "1,1", "band bnot bor btest bxor extract arshift lrotate lshift rrotate rshift");
        cases("bit32.", "1,1,1", "replace");
        cases("coroutine.", "f", "create wrap");
        cases("coroutine.", "", "running isyieldable");
        cases("coroutine.", "co", "resume status");
        BUILTINS.put("coroutine.yield", "assert(coroutine.resume(coroutine.create(function() coroutine.yield(1) end)))");
        cases("string.", "'abc'", "byte len lower reverse upper");
        cases("string.", "97", "char");
        cases("string.", "'abc','.'", "find match gmatch gfind");
        cases("string.", "'abc','.', 'x'", "gsub");
        cases("string.", "'%s','abc'", "format");
        cases("string.", "'abc',2", "sub rep");
        cases("string.", "'B'", "packsize");
        cases("string.", "'B',42", "pack");
        cases("string.", "'B','a'", "unpack");
        BUILTINS.put("string.dump", "assert(not pcall(string.dump, f))");
        cases("table.", "t", "concat getn maxn remove sort unpack");
        cases("table.", "t,f", "foreach foreachi");
        cases("table.", "t,4", "insert");
        cases("table.", "t,1,2,2", "move");
        cases("table.", "2,3", "create pack");
        cases("utf8.", "97", "char");
        cases("utf8.", "'abc'", "len codes codepoint");
        cases("utf8.", "'abc',1", "offset");
        cases("os.", "", "clock date time");
        cases("debug.", "", "traceback");
        cases("unicode.", "97", "char");
        cases("unicode.", "'abc'", "upper lower len wlen charWidth isWide");
        cases("unicode.", "'abc',2", "sub wtrunc");
        cases("computer.", "", "address uptime energy maxEnergy tmpAddress totalMemory freeMemory beep getDeviceInfo getProgramLocations shutdown");
        cases("computer.", "'test'", "pushSignal addUser removeUser");
        cases("computer.", "0", "pullSignal");
        cases("component.", "", "list");
        cases("component.", "chip", "type proxy methods");
        cases("component.", "chip,'getSize'", "doc invoke");
    }

    private static Map<String, String> nativeBuiltins() {
        var tests = new java.util.TreeMap<>(BUILTINS);
        tests.keySet().removeIf(n -> n.startsWith("bit32."));
        for (var name : "getfenv setfenv string.dump string.gfind table.getn table.maxn table.create table.foreach table.foreachi math.mod math.atan2 math.cosh math.sinh math.tanh math.pow math.frexp math.ldexp math.log10".split(" ")) tests.remove(name);
        for (var name : "math.tointeger math.type math.ult".split(" ")) tests.put(name, name + "(1,2)");
        return tests;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void cpuSliceStopsBeforeObservingTheHostEvenInAChild(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        temporaryDisk = UUID.randomUUID();
        try (var pc = boot(new MachineHardware(ONE, K512), """
                local start = computer.uptime()
                local co = coroutine.create(function()
                  local n = 0
                  for i=1,150000 do n = n + i end
                  assert(n == 11250075000 and os.time() == 1)
                  assert(computer.uptime() - start >= 0.45)
                  assert(computer.pushSignal("guest"))
                end)
                assert(coroutine.resume(co))
                assert(computer.pullSignal(0) == "external")
                assert(computer.pullSignal(0) == "guest")
                """)) {
            run(pc, 5);
            assertEquals(RUNNING, pc.state());
            assertEquals(0, timeReads);
            if (nativeEngine) {
                var snapshot = pc.snapshot();
                assertEquals(0, timeReads);
                pc.stop();
                pc.restore(snapshot);
            }
            assertTrue(pc.signal("external"));
            stopped(pc, 50);
            assertEquals(1, timeReads);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "false,4,false", "false,0,false", "true,4,false", "true,0,false", "true,4,true", "true,0,true"})
    void deviceLatencySuspendsTheGuestAndReturnsTheResultOnce(boolean nativeEngine, int limit, boolean restore)
            throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(MachineHardware.DEFAULT, """
                local card = component.proxy(component.list("card")())
                local text, count = card.read()
                assert(text == "payload" and count == 1)
                """)) {
            var reads = new int[1];
            var type = new ComponentType<int[]>("card", Map.of("read",
                    new Callback<>("Read", limit, Callback.Access.METHOD, (d, c, a) -> {
                        c.pause(3);
                        return new Object[]{"payload", ++d[0]};
                    })));
            var node = runtime.network().addNode(Visibility.NETWORK);
            node.attach(new Component<>(type, reads), Visibility.NEIGHBORS);
            pc.node().connect(node);
            for (int i = 0; i < 10 && reads[0] == 0; i++) pc.tick();
            assertEquals(1, reads[0]);
            assertEquals(SLEEPING, pc.state());
            assertTrue(pc.signal("wake"));
            pc.tick();
            if (restore) {
                var snapshot = pc.snapshot();
                pc.stop();
                pc.restore(snapshot);
            }
            pc.tick();
            assertEquals(SLEEPING, pc.state());
            pc.tick();
            assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
            assertEquals(1, reads[0]);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void queuedSignalsShareTheCurrentSliceInOrder(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        try (var pc = boot(MachineHardware.DEFAULT, """
                for i = 1, 16 do
                  local event, n = computer.pullSignal(i % 2 == 0 and 0 or 60)
                  assert(event == "key" and n == i)
                end
                """)) {
            run(pc, 5);
            assertEquals(SLEEPING, pc.state());
            for (int i = 1; i <= 16; i++) assertTrue(pc.signal("key", i));
            stopped(pc, 1);
        }
    }

    @Test
    void sleepingMachinesReleaseTheirNativeWorkerAndWakeOnInput() throws Exception {
        nativeEngine = true;
        var existing = Thread.getAllStackTraces().keySet();
        try (var pc = boot(MachineHardware.DEFAULT, "assert(computer.pullSignal() == 'wake')")) {
            run(pc, 5);
            assertEquals(SLEEPING, pc.state());
            assertTrue(Thread.getAllStackTraces().keySet().stream()
                    .noneMatch(t -> t.getName().equals("OpenComputers Lua") && !existing.contains(t)));
            assertTrue(pc.signal("wake"));
            stopped(pc, 3);
        }
    }

    @Test
    void checkpointInsideLibraryCallbackKeepsSignalsSentBeforeTheNextSafeYield() throws Exception {
        nativeEngine = true;
        try (var pc = boot(new MachineHardware(ONE, K512), """
                string.gsub("a", ".", function(c)
                  local n = 0
                  for i=1,150000 do n=n+i end
                  assert(computer.pushSignal("result", n))
                  return c
                end)
                local name, n = computer.pullSignal(0)
                assert(name == "result" and n == 11250075000, "lost signal")
                assert(computer.pullSignal(0) == nil)
                """)) {
            run(pc, 5);
            assertEquals(RUNNING, pc.state());
            var image = pc.snapshot();
            pc.stop();
            pc.restore(image);
            stopped(pc, 50);
        }
    }

    @Test
    void checkpointOnAnExactBudgetBoundaryPreservesCompletionTick() throws Exception {
        nativeEngine = true;
        String work = "local x=0; for i=1,750000 do x=x+1 end; assert(x==750000)";
        try (var direct = boot(MachineHardware.DEFAULT, work);
             var saved = boot(MachineHardware.DEFAULT, work)) {
            int ticks = run(direct, 90);
            assertEquals(STOPPED, direct.state());
            assertEquals(8, run(saved, 8));
            var image = saved.snapshot();
            saved.stop();
            saved.restore(image);
            assertEquals(ticks, 8 + run(saved, 90));
            assertEquals(STOPPED, saved.state());
        }
    }

    @Test
    void nativeCheckpointPreservesPartialInstructionCounts() throws Exception {
        nativeEngine = true;
        temporaryDisk = UUID.randomUUID();
        try (var pc = boot(MachineHardware.DEFAULT, """
                for i=1,50 do
                  local n=0
                  for j=1,320 do n=n+j end
                  computer.pullSignal(0.05)
                end
                computer.pullSignal()
                """)) {
            run(pc, 1);
            for (int i=0; i<50; i++) {
                pc.tick();
                assertEquals(SLEEPING, pc.state());
                var image = pc.snapshot();
                pc.stop();
                pc.restore(image);
            }
            assertTrue(nativeCpu.cpuTime() >= 0.03, "Too little CPU time: " + nativeCpu.cpuTime());
        }
    }

    @Test
    void creatingShortLivedNativeCoroutinesCannotDiscardPartialBudgets() throws Exception {
        nativeEngine = true;
        try (var pc = boot(new MachineHardware(ONE, K512), """
                local total = 0
                for j=1,5000 do
                  assert(coroutine.resume(coroutine.create(function()
                    local n = 0
                    for i=1,100 do n = n + i end
                    total = total + n
                  end)))
                end
                assert(total == 25250000)
                """)) {
            int ticks = run(pc, 100);
            assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
            assertTrue(ticks >= 40, "new coroutines finished in " + ticks + " ticks");
        }
    }

    @Test
    void smallChildResumesStillConsumeTheirShareOfTheNativeBudget() throws Exception {
        nativeEngine = true;
        try (var pc = boot(new MachineHardware(ONE, K512), """
                local c = coroutine.create(function()
                  local total = 0
                  for j=1,5000 do
                    for i=1,100 do total = total + i end
                    coroutine.yield()
                  end
                end)
                for j=1,5000 do assert(coroutine.resume(c)) end
                """)) {
            int ticks = run(pc, 100);
            assertEquals(STOPPED, pc.state());
            assertTrue(ticks >= 40, "1,000,000 child instructions finished in " + ticks + " ticks");
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void openOSReportsProcessorTierAndClockWithoutSpendingAComponentSlot(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        temporaryDisk = UUID.randomUUID();
        for (var cpu : java.util.List.of(ONE,TWO,THREE,CREATIVE)) {
            int clock = switch (cpu) { case ONE -> 500; case TWO -> 1000; default -> 1500; };
            String tier = cpu == CREATIVE ? "Creative" : Integer.toString(clock / 500);
            try (var pc = boot(new MachineHardware(cpu, K512), """
                    local info = computer.getDeviceInfo()
                    local cpu = assert(info[computer.address()])
                    assert(cpu.class == "processor" and cpu.description == "CPU")
                    assert(cpu.product == "FlexiArch %s Processor" and cpu.clock == "%d")
                    assert(info[...].class == "eeprom" and not component.type(computer.address()))
                    """.formatted(tier, clock))) {
                stopped(pc, 12);
            }
        }
    }

    @Test
    void restoringBetweenHardwareRowsListsEveryDeviceOnce() throws Exception {
        nativeEngine = true;
        temporaryDisk = UUID.randomUUID();
        try (var pc = boot(MachineHardware.DEFAULT, """
                for i=1,8 do
                  local seen = {}
                  for address, info in pairs(computer.getDeviceInfo()) do
                    assert(not seen[address], "duplicate device")
                    seen[address] = info.class
                    computer.pullSignal(0)
                  end
                  assert(seen[computer.address()] == "processor" and seen[...] == "eeprom", "missing device")
                end
                """)) {
            for (int i=0; i<30 && pc.state() == RUNNING; i++) {
                pc.tick();
                if (pc.state() != RUNNING) break;
                var image = pc.snapshot();
                pc.stop();
                pc.restore(image);
            }
            assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
        }
    }

    @Test
    void stalledNativeSerializationCannotTrapTheHostOrRaceDisposal() throws Exception {
        nativeEngine = true;
        assertTrue(NativeLua.available());
        var existing = Thread.getAllStackTraces().keySet();
        try (var pool = Executors.newSingleThreadExecutor();
             var pc = boot(MachineHardware.DEFAULT, "component.invoke(..., 'setData', 'pending')")) {
            run(pc, 2); // The EEPROM write is queued on the host.
            assertEquals(RUNNING, pc.state());
            var worker = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().equals("OpenComputers Lua") && !existing.contains(t))
                    .findFirst().orElseThrow();
            var field = NativeLua.class.getDeclaredField("lua");
            field.setAccessible(true);
            var lua = (LuaState) field.get(nativeCpu);
            // Model a blocked JNI call by holding the same monitor as JNLua.
            synchronized (lua) {
                pool.submit(() -> {
                    assertThrows(java.io.IOException.class, pc::snapshot);
                    assertThrows(java.io.IOException.class, pc::snapshot);
                    pc.tick();
                    assertEquals(CRASHED, pc.state());
                    assertEquals("Native Lua worker stopped", pc.lastError().getMessage());
                }).get(7, TimeUnit.SECONDS);
                assertTrue(lua.isOpen());
            }
            assertTrue(worker.join(java.time.Duration.ofSeconds(2)));
            assertFalse(lua.isOpen());
        }
    }

    @Test
    void pureNativeComputationStopsInsideTheLoopAfterOneBudgetPerTick() throws Exception {
        nativeEngine = true;
        for (var cpu : java.util.List.of(ONE, TWO, THREE, CREATIVE)) {
            try (var pc = boot(new MachineHardware(cpu, K512), "while true do end")) {
                run(pc, 1);
                assertEquals(0, nativeCpu.cpuTime());
                for (int i=1; i<=4; i++) {
                    pc.tick();
                    assertEquals(i/20.0, nativeCpu.cpuTime(), 0.00001, cpu.name());
                }
                pc.stop();
                assertTrue(pc.start());
                run(pc,2);
                assertEquals(0.05, nativeCpu.cpuTime(), 0.00001);
            }
        }
    }

    @Test
    void replacingGuestErrorDoesNotDisableTheNativeWatchdog() throws Exception {
        nativeEngine = true;
        runtime = runtime(new ComputerConfig(1, 256, 1));
        try (var pc = boot(MachineHardware.DEFAULT,
                "error = function() end; for i = 1, 250000 do end")) {
            run(pc, 80);
            assertEquals(CRASHED, pc.state());
            assertTrue(pc.lastError().getMessage().contains("too long without yielding"));
        }
    }

    @Test
    void nativeAllocatorScales64BitOverheadWithoutChangingInstalledRam() throws Exception {
        nativeEngine = true;
        int expected = "64".equals(System.getProperty("sun.arch.data.model")) ? 50000 : 90000;
        try (var pc = boot(new MachineHardware(TWO, K192), """
                local hold = {}
                assert(computer.totalMemory() == 192*1024)
                for i=1,4 do computer.freeMemory() end
                local before = computer.freeMemory()
                for i=1,9 do hold[i]=string.rep(string.char(i),10000) end
                local delta = before - computer.freeMemory()
                assert(math.abs(delta - %d) < 3000, tostring(delta))
                assert(#hold == 9)
                """.formatted(expected))) {
            stopped(pc,20);
        }
    }

    @Test
    void nativeBuiltinInventoryMatchesMemoryTests() throws Exception {
        nativeEngine = true;
        inventory(nativeBuiltins());
    }

    @Test
    void guestBuiltinInventoryMatchesMemoryTests() throws Exception {
        inventory(BUILTINS);
    }

    private void inventory(Map<String, String> cases) throws Exception {
        temporaryDisk = UUID.randomUUID();
        String expected = String.join(" ", cases.keySet());
        try (var pc = boot(MachineHardware.DEFAULT, """
                local tests = {}
                for name in string.gmatch('%s', '%%S+') do tests[name] = true end
                local function check(name, value)
                  if type(value) == "function" then
                    if not tests[name] then tests.extra = (tests.extra or "").." "..name end
                    tests[name] = nil
                  end
                end
                for k,v in pairs(_G) do
                  check(k,v)
                  if type(v) == "table" and v ~= _G then
                    for field,value in pairs(v) do check(k.."."..field,value) end
                  end
                end
                assert(not tests.extra, "missing tests "..tostring(tests.extra))
                assert(not next(tests), "unknown builtin "..tostring(next(tests)))
                """.formatted(expected))) {
            stopped(pc, 30);
        }
    }

    @org.junit.jupiter.api.TestFactory
    java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> builtinsUnderMemoryPressure() {
        return memoryTests(BUILTINS);
    }

    @org.junit.jupiter.api.TestFactory
    java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> nativeBuiltinsUnderMemoryPressure() {
        nativeEngine = true;
        return memoryTests(nativeBuiltins());
    }

    private java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> memoryTests(Map<String, String> cases) {
        temporaryDisk = UUID.randomUUID();
        return cases.entrySet().stream().map(entry -> org.junit.jupiter.api.DynamicTest.dynamicTest(entry.getKey(), () -> {
            // Keep 150,000 guest bytes live on each VM, including the native 64-bit scaling factor.
            int chunk = nativeEngine && "64".equals(System.getProperty("sun.arch.data.model")) ? 18000 : 10000;
            String expression = entry.getValue();
            if (entry.getKey().equals("computer.shutdown")) expression = "true";
            try (var pc = boot(new MachineHardware(TWO, K192), """
                    local chip = ...
                    local function f() return 1 end
                    local co, t = coroutine.create(f), {3,2,1}
                    local hold = {}
                    local chunk = %d
                    for i=1,15 do hold[i] = string.rep(string.char(i),chunk) end
                    computer.pullSignal(0)
                    for i=1,4 do computer.freeMemory() end
                    local before = computer.freeMemory()
                    assert(before > 0 and before < 48000)
                    local result = table.pack(%s)
                    computer.pullSignal(0)
                    assert(#hold == 15 and #hold[15] == chunk and result.n >= 0)
                    local left = computer.freeMemory()
                    assert(left > 0 and left <= before + 512, before.." to "..left)
                    local ok, reason = pcall(string.rep, 'y', chunk * 5)
                    assert(not ok and reason:find('not enough memory'))
                    hold = nil
                    assert(computer.freeMemory() > 150000)
                    %s
                    """.formatted(chunk, expression, entry.getKey().equals("computer.shutdown") ? "computer.shutdown(); error('shutdown failed')" : ""))) {
                stopped(pc, 30);
            }
        }));
    }

    @Test
    void largeBuiltinResultsCannotBypassRamEvenWithoutYielding() throws Exception {
        for (String operation : new String[]{"string.byte(s,1,#s)", "utf8.codepoint(s,1,#s)",
                "string.reverse(s)", "string.upper(s)", "string.gsub(s,'x','y')", "string.format('%q',s)"}) {
            exhausted("local s=string.rep('x',110000); local a=" + operation);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void guestCanIdentifyTheGraphicsCardAndUploadAFrame(boolean nativeEngine) throws Exception {
        this.nativeEngine = nativeEngine;
        temporaryDisk = UUID.randomUUID();
        try (var pc = boot(MachineHardware.DEFAULT, """
                local id = next(component.list("gpu"))
                local gpu = component.proxy(id)
                local info = computer.getDeviceInfo()[id]
                assert(info.class == "display" and info.product == "MPG3000 GTZ", "missing GPU info")
                assert(info.width == "8" and info.capacity == "8000" and info.clock == "2560/2560/320/5120/1280/2560")
                assert(gpu.totalMemory() == 24000)
                local page = assert(gpu.allocateBuffer())
                assert(gpu.buffers()[1] == page)
                assert(gpu.setActiveBuffer(page) == 0)
                assert(gpu.set(1,1,"frame"))
                assert(gpu.bind(next(component.list("screen"))))
                assert(gpu.bitblt())
                assert(gpu.setActiveBuffer(0) == page)
                assert(gpu.freeAllBuffers() == 1)
                """)) {
            var card = runtime.network().addNode(Visibility.NETWORK);
            var panel = runtime.network().addNode(Visibility.NETWORK);
            var screen = new TextScreen(DisplayTier.ONE);
            card.attach(new Component<>(GraphicsCard.TYPE,new GraphicsCard(DisplayTier.THREE)),Visibility.NEIGHBORS);
            panel.attach(new Component<>(TextScreen.TYPE,screen),Visibility.NETWORK);
            pc.node().connect(card);
            pc.node().connect(panel);
            stopped(pc, 40);
            assertEquals("frame", screen.line(1).strip());
        }
    }
}
