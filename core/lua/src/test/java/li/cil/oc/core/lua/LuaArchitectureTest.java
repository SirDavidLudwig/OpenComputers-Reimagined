package li.cil.oc.core.lua;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.device.GraphicsCard;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.device.Robot;
import li.cil.oc.core.device.WiredModem;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.Architecture;
import li.cil.oc.core.runtime.Beep;
import li.cil.oc.core.runtime.ComputerCase;
import li.cil.oc.core.runtime.MachineHardware;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.ExecutionContext;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.RuntimeHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static li.cil.oc.core.runtime.Machine.State.*;
import static org.junit.jupiter.api.Assertions.*;

// Guest ticks enforce execution limits. Wall time only guards against a hung interpreter.
@Timeout(60)
class LuaArchitectureTest {
    private UUID temporaryDisk;
    private final java.util.List<Beep> tones = new java.util.ArrayList<>();
    private final RuntimeHost host = new RuntimeHost() {
        public void beep(UUID computer, Beep sound) { tones.add(sound); }
        public long worldTime() { return 42; }
        public Optional<byte[]> load(UUID id, String name) { return Optional.empty(); }
        public void save(UUID id, String name, byte[] bytes) { fail(); }
    };
    private final ComputerRuntime runtime = ComputerRuntime.builder(host).architecture("lua", ctx -> new LuaArchitecture(ctx, temporaryDisk)).build();

    private final Machine machine = runtime.createMachine("lua", UUID.randomUUID());
    private final Component<Eeprom> chip = new Component<>(Eeprom.TYPE, new Eeprom());

    @Test
    void missingNativeLibraryStopsOnlyTheGuestWithAClearReason() throws Exception {
        // Isolate the static load probe without changing the host platform or JVM properties.
        var classes = LuaArchitecture.class.getProtectionDomain().getCodeSource().getLocation();
        try (var isolated = new URLClassLoader(new URL[]{classes}, getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("li.cil.oc.core.lua.") && findLoadedClass(name) == null) return findClass(name);
                return super.loadClass(name, resolve);
            }
            @Override public InputStream getResourceAsStream(String name) {
                return name.startsWith("assets/opencomputers/lib/") ? null : super.getResourceAsStream(name);
            }
        }) {
            var lua = isolated.loadClass(LuaArchitecture.class.getName());
            assertEquals(false, lua.getMethod("supportsSnapshots").invoke(null));
            var constructor = lua.getConstructor(ExecutionContext.class);
            var unavailable = ComputerRuntime.builder(host).architecture("lua", ctx -> {
                try { return (Architecture) constructor.newInstance(ctx); }
                catch (java.lang.reflect.InvocationTargetException e) { throw (Exception) e.getCause(); }
            }).build();
            try (var pc = unavailable.createMachine("lua", UUID.randomUUID())) {
                assertFalse(pc.start());
                assertEquals(CRASHED, pc.state());
                assertTrue(pc.lastError().getMessage().contains("Native Lua 5.3 unavailable"));
            }
        }
        boot("assert(_VERSION == 'Lua 5.3')");
        runUntil(STOPPED);
    }

    private void attach(Component<?> component) {
        var node = runtime.network().addNode(Visibility.NETWORK);
        node.attach(component, Visibility.NETWORK);
        machine.node().connect(node);
    }

    private void boot(Object code) throws Exception {
        chip.invoke("set", machine, code);
        attach(chip);
        assertTrue(machine.start());
    }

    private void runUntil(Machine.State expected) {
        for (int i = 0; i < 100 && machine.state() != expected && machine.state() != CRASHED; i++) machine.tick();
        assertEquals(expected, machine.state(), () -> String.valueOf(machine.lastError()));
    }

    @Test
    void resizeWhilePausedInANativeInstructionHook() throws Exception {
        var node = runtime.network().addNode(Visibility.NETWORK);
        chip.invoke("set", machine, """
                local sum = 0
                for i = 1, 400000 do sum = sum + 1 end
                assert(sum == 400000 and computer.totalMemory() == 524288)
                """);
        node.attach(chip, Visibility.NEIGHBORS);
        var parts = java.util.Map.of(ComputerCase.Slot.EEPROM, new ComputerCase.Part(ComputerCase.Kind.EEPROM, 1, node));
        var ram = MachineHardware.Ram.K512;
        machine.install(new ComputerCase(3, MachineHardware.Cpu.TWO, ram, ram, parts));
        assertTrue(machine.start());
        for (int i = 0; i < 4; i++) machine.tick();
        assertEquals(RUNNING, machine.state());
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(3),
                () -> machine.install(new ComputerCase(3, MachineHardware.Cpu.TWO, ram, null, parts)));
        runUntil(STOPPED);
    }

    @Test
    void speakerUsesTheHostClockAndRejectsInvalidTones() throws Exception {
        temporaryDisk = UUID.randomUUID();
        boot("""
                for _, bad in ipairs({19, 2001, 0/0, "x", string.rep(".", 33)}) do
                  assert(not pcall(computer.beep, bad))
                end
                local before = computer.uptime()
                computer.beep(880, 0.25)
                assert(computer.uptime() - before >= 0.25)
                computer.beep()
                computer.beep(".-")
                computer.beep(20, -1)
                """);
        runUntil(STOPPED);
        assertEquals(java.util.List.of(new Beep(880, 250, "."), new Beep(440, 100, "."),
                new Beep(1000, 200, ".-"), new Beep(20, 50, ".")), tones);
    }

    @Test
    void reloadingDuringMovementResumesTheGuestWithoutRepeatingTheStep() throws Exception {
        var path = new java.util.ArrayList<Robot.Direction>();
        var world = new Robot.Host() {
            @Override public Robot.Detection detect(Robot.Direction direction) {
                return new Robot.Detection(false, "air");
            }
            @Override public boolean move(Robot.Direction direction) { return path.add(direction); }
        };
        var robot = new Robot(world, "Scout", Robot.Direction.NORTH);
        chip.invoke("set", machine, """
                local robot = component.proxy(component.list("robot")())
                local before = computer.uptime()
                assert(robot.move(3))
                assert(computer.uptime() - before >= 0.4)
                assert(robot.turn(true))
                assert(robot.move(3))
                component.proxy(...).setData(robot.address)
                """);
        var address = UUID.randomUUID();
        var rom = UUID.randomUUID();
        var computer = machine.node().address();
        mountRobot(runtime, machine, robot, address, rom);
        assertTrue(machine.start());
        runUntil(SLEEPING);
        assertEquals(java.util.List.of(Robot.Direction.NORTH), path);
        for (int tick = 0; tick < 3; tick++) machine.tick();
        byte[] guest = machine.snapshot();
        byte[] device = robot.snapshot();
        machine.close();

        var next = ComputerRuntime.builder(host).architecture("lua", LuaArchitecture::new).build();
        var loaded = Robot.restore(world, device);
        try (var pc = next.createMachine("lua", computer)) {
            mountRobot(next, pc, loaded, address, rom);
            pc.restore(guest);
            assertEquals(19985, pc.energy());
            pc.signal("interrupt");
            for (int tick = 0; tick < 4; tick++) {
                pc.tick();
                assertEquals(SLEEPING, pc.state());
            }
            for (int tick = 0; tick < 120 && pc.state() != STOPPED && pc.state() != CRASHED; tick++) pc.tick();
            assertEquals(STOPPED, pc.state(), () -> String.valueOf(pc.lastError()));
            assertEquals(java.util.List.of(Robot.Direction.NORTH, Robot.Direction.EAST), path);
            assertEquals(Robot.Direction.EAST, loaded.facing());
            assertArrayEquals(address.toString().getBytes(UTF_8), (byte[])chip.invoke("getData", pc)[0]);
        }
    }

    private void mountRobot(ComputerRuntime runtime, Machine pc, Robot robot, UUID address, UUID rom) {
        pc.usePower(robot.battery(), Robot.COST_PER_TICK);
        var node = runtime.network().addNode(address, Visibility.NEIGHBORS);
        node.attach(new Component<>(Robot.TYPE, robot), Visibility.NEIGHBORS);
        pc.node().connect(node);
        var firmware = runtime.network().addNode(rom, Visibility.NEIGHBORS);
        firmware.attach(chip, Visibility.NEIGHBORS);
        var parts = java.util.Map.of(ComputerCase.Slot.EEPROM, new ComputerCase.Part(ComputerCase.Kind.EEPROM, 1, firmware));
        pc.install(new ComputerCase(2, MachineHardware.Cpu.TWO, MachineHardware.Ram.K512, null, parts));
    }

    @Test
    void firmwareCanUseTheSpeakerAndResumeWithoutReplayingIt() throws Exception {
        boot("computer.beep(2000, 99); component.proxy(...).setData('done')");
        runUntil(SLEEPING);
        byte[] saved = machine.snapshot();
        machine.stop();
        machine.restore(saved);
        for (int i=0; i<90; i++) machine.tick();
        assertEquals(SLEEPING, machine.state());
        runUntil(STOPPED);
        assertEquals(java.util.List.of(new Beep(2000, 5000, ".")), tones);
        assertArrayEquals("done".getBytes(UTF_8), (byte[]) chip.invoke("getData", machine)[0]);
    }

    @Test
    void restoresStringMethodsPatternIteratorsAndRandomState() throws Exception {
        boot("""
                local chip = component.proxy(...)
                string.extra = function(s) return s.."!" end
                local iter = string.gmatch("ab",".")
                assert(iter() == "a")
                math.randomseed(123)
                math.random()
                computer.pullSignal(1)
                assert(("x"):extra() == "x!" and iter() == "b")
                chip.setData(tostring(math.random(1,100000000)))
                """);
        runUntil(SLEEPING);
        var saved = machine.snapshot();
        runUntil(STOPPED);
        var expected = (byte[])chip.invoke("getData", machine)[0];
        chip.invoke("setData", machine, "");
        machine.restore(saved);
        runUntil(STOPPED);
        assertArrayEquals(expected, (byte[])chip.invoke("getData", machine)[0]);
    }

    @Test
    void savingDoesNotExecuteGuestPersistenceMetamethods() throws Exception {
        boot("""
                local value = setmetatable({}, {__persist=function() error("guest persistence executed") end})
                computer.pullSignal(1)
                assert(value)
                """);
        runUntil(SLEEPING);
        var saved = machine.snapshot();
        machine.stop();
        machine.restore(saved);
        runUntil(STOPPED);
    }

    @Test
    void nativeCheckpointsPreserveCyclesClosuresAndQueuedBinaryEvents() throws Exception {
        boot("""
                local chip = component.proxy(...)
                local t = {n=7}
                t.self = t
                saved = function() return t.self.n end
                local co = coroutine.create(function()
                  local when = computer.uptime()
                  local name, bytes, hole, map = computer.pullSignal(20)
                  assert(name == "wake" and bytes == string.char(0,255) and not hole and map.foo == "bar")
                  assert(computer.uptime() > when and saved() == 7 and t.self == t)
                  chip.setData("resumed")
                end)
                assert(coroutine.resume(co))
                """);
        runUntil(SLEEPING);
        assertTrue(machine.signal("wake", new byte[]{0,-1}, null, java.util.Map.of("foo","bar")));
        byte[] saved = machine.snapshot();
        machine.stop();
        var broken = saved.clone();
        broken[15] ^= 1;
        assertThrows(java.io.IOException.class, () -> machine.restore(broken));
        machine.restore(saved);
        assertEquals(SLEEPING, machine.state());
        runUntil(STOPPED);
        assertArrayEquals("resumed".getBytes(UTF_8), (byte[])chip.invoke("getData", machine)[0]);
    }

    @Test
    void nativeCheckpointAtEveryTickDoesNotRepeatWritesOrRestartTheClock() throws Exception {
        boot("""
                local chip = component.proxy(...)
                chip.setData(chip.getData().."a")
                local time = computer.uptime()
                computer.pullSignal(0.25)
                assert(computer.uptime() - time > 0.24)
                local n = 0
                for i=1,50000 do n = n + 1 end
                assert(n == 50000)
                chip.setData(chip.getData().."b")
                """);
        // Both setData calls include twenty ticks of EEPROM programming.
        for (int i = 0; i < 60 + 2 * 20 && machine.state() != STOPPED; i++) {
            var image = machine.snapshot();
            machine.stop();
            machine.restore(image);
            machine.tick();
            assertNull(machine.lastError());
        }
        assertEquals(STOPPED, machine.state());
        assertArrayEquals("ab".getBytes(UTF_8), (byte[])chip.invoke("getData", machine)[0]);
    }

    @Test
    void prefersNativeErisAndEnforcesRamInsideLibraryFunctions() throws Exception {
        boot("""
                assert(_VERSION:find("5.3") and not eris and not dofile and not loadfile and not print)
                assert(load("return debug, eris")() == nil)
                local ok, err = pcall(string.rep, "a", computer.totalMemory() * 2)
                assert(not ok and err:find("memory"))
                assert(computer.freeMemory() > 0)
                """);
        runUntil(STOPPED);
    }

    @Test
    void openOSEnvironmentUsesTheHostClockAndExposesOnlyGuestServices() throws Exception {
        var tmp = runtime.network().addNode(Visibility.NETWORK);
        tmp.attach(new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(8192)), Visibility.NETWORK);
        machine.node().connect(tmp);
        temporaryDisk = tmp.address();
        boot("""
                assert(component.type(computer.tmpAddress()) == "filesystem")
                assert(os.time() == 2 and os.date("%F %T") == "1970-01-01 00:00:02")
                assert(os.date("*t", 86400).day == 2)
                local active = os.clock()
                computer.pullSignal(1)
                assert(os.clock() - active < 0.05, "sleep charged as CPU time")
                assert(type(debug.traceback) == "function" and debug.sethook == nil)
                assert(io == nil and os.execute == nil and package == nil and luajava == nil)
                assert(not pcall(checkArg, 1, 1, "string"))
                checkArg(1, nil, "string", "nil")
                assert(unicode.sub("éa", 3) == "" and unicode.wtrunc("abc", 1) == "")
                """);
        runUntil(STOPPED);
    }

    @Test
    void openOSDisksAreIndependentAndFailIfTooSmall() throws Exception {
        assertThrows(java.io.IOException.class, () -> OpenOS.disk(1024));
        var first = new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024));
        var second = new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024));
        assertEquals(true, first.invoke("remove", machine, "bin")[0]);
        assertEquals(true, second.invoke("exists", machine, "bin/sh.lua")[0]);
        assertEquals("OpenOS", second.invoke("getLabel", machine)[0]);
    }

    @Test
    void robotFluidHelpersUseLocalSides() throws Exception {
        attach(new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024)));
        boot("""
                local fs = component.proxy(component.list("filesystem")())
                local f = assert(fs.open("lib/robot.lua","r"))
                local function echo(...) return ... end
                local function module() return {robot={drain=echo,fill=echo,compareFluid=echo}} end
                local r = assert(load(fs.read(f,4096),"robot","t",setmetatable({
                  require=module},{__index=_G})))()
                fs.close(f)
                local side,count=r.drainUp(1000)
                assert(side==1 and count==1000 and r.fillDown()==0 and r.compareFluid()==3)
                """);
        runUntil(STOPPED);
    }

    @Test
    void geoscanPlotsLocalAndWirelessTerrain() throws Exception {
        var holo = new li.cil.oc.core.device.Hologram(2);
        attach(new Component<>(li.cil.oc.core.device.Hologram.TYPE,holo));
        attach(new Component<>(MemoryFileSystem.TYPE, OpenOS.disk(1024 * 1024)));
        boot("""
                local fs = component.proxy(component.list("filesystem")())
                local f = assert(fs.open("bin/geoscan.lua","r"))
                local script = ""
                while true do
                  local next = fs.read(f,2048)
                  if not next then break end
                  script = script .. next
                end
                fs.close(f)
                local h = component.proxy(component.list("hologram")())
                local packet, opened, count
                local m = {address="receiver",
                  open=function() opened=true return true end,
                  close=function() opened=false end,
                  broadcast=function(port,tag,data) packet={port,tag,data} return true end}
                local function pull(_,event,address,_,port,_,tag)
                  assert(opened and packet[1]==port and packet[2]==tag)
                  return event,address,"sender",port,2,tag,packet[3]
                end
                local g = {scan=function(x,z,y,w,d,height)
                  assert(w*d*height == 64)
                  count=count+1
                  local t={}
                  for i=1,64 do t[i]=0 end
                  if x==-8 and z==-8 and y==-12 then t[1],t[2],t[5],t[17]=1,2,4,4 end
                  if x==4 and z==4 and y==0 then t[64]=4 end
                  return t
                end}
                local function module(name)
                  if name=="component" then return {hologram=h,geolyzer=g,modem=m} end
                  assert(name=="event")
                  return {pull=pull}
                end
                local run = assert(load(script,"geoscan","t",setmetatable({
                  require=module,print=function() end},{__index=_G})))
                count=0
                run()
                assert(count==64 and h.get(17,1,17)==1 and h.get(18,1,17)==2)
                assert(h.get(17,1,18)==3 and h.get(17,2,17)==3)
                assert(h.get(32,16,32)==3 and h.get(32,17,32)==0)
                assert(h.get(16,1,17)==0 and h.get(33,16,32)==0)
                run("send","3")
                assert(count==128 and #packet[3]==4096)
                run("receive")
                assert(not opened and h.get(17,1,17)==0 and h.get(17,1,18)==3)
                """);
        for (int tick=0; tick<500 && machine.state()!=STOPPED && machine.state()!=CRASHED; tick++) machine.tick();
        assertEquals(STOPPED,machine.state(),() -> String.valueOf(machine.lastError()));
        assertEquals(3,holo.get(16,1,16));
        int lit = 0;
        for (int x = 0; x < 48; x++) for (int z = 0; z < 48; z++) for (int y = 0; y < 32; y++)
            if (holo.get(x,y,z) != 0) lit++;
        assertEquals(3,lit, "One voxel per reading above the cutoff");
    }

    @Test
    void packagesTheCompleteOpenOSBootDisk() throws Exception {
        try (var zip = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(LuaArchitecture.resource("openos.zip")))) {
            var names = new java.util.HashSet<String>();
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
            }
            for (var path : java.util.List.of("init.lua", ".prop", "home/.shrc", "lib/core/boot.lua",
                    "etc/motd", "bin/sh.lua", "bin/lua.lua", "bin/edit.lua", "usr/man/ls")) {
                assertTrue(names.contains(path), path);
            }
        }
    }

    @Test
    void terminalQueriesDoNotEachForceAHostRoundTrip() throws Exception {
        attach(new Component<>(GraphicsCard.TYPE, new GraphicsCard()));
        attach(new Component<>(TextScreen.TYPE, new TextScreen(80, 25)));
        boot("""
                local gpu = component.proxy(component.list("gpu")())
                assert(gpu.bind(component.list("screen")()))
                local rom = component.proxy(...)
                local before = computer.uptime()
                for i=1,32 do
                  assert(rom.getData() == "")
                  assert(gpu.getScreen() and gpu.getForeground() and gpu.getBackground())
                  assert(gpu.get(1, 1) == " ")
                end
                assert(computer.uptime() == before)
                """);
        runUntil(STOPPED);
    }

    @Test
    void filesystemReadsShareTheTickBudget() throws Exception {
        attach(new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048)));
        boot("""
                local disk = component.proxy(component.list("filesystem")())
                local before = computer.uptime()
                for i = 1, 8 do assert(disk.exists("/")) end
                assert(computer.uptime() == before)
                for i = 1, 128 do assert(disk.exists("/")) end
                assert(computer.uptime() == before)
                for i = 1, 5 do disk.close(assert(disk.open("test", "w"))) end
                assert(computer.uptime() > before)
                """);
        runUntil(STOPPED);
    }

    @Test
    void nestedProcessesKeepHostCallsAndSignalsSeparateFromGuestYields() throws Exception {
        boot("""
                local rom = component.proxy(...)
                local child = coroutine.create(function()
                  local a, b = coroutine.yield("invoke", nil, 42)
                  assert(a == "guest" and b == 3)
                  local name, first, hole, last = computer.pullSignal()
                  assert(name == "message" and first == 7 and hole == nil and last == 9)
                  rom.setData("nested")
                  return rom.getData()
                end)
                local ok, tag, hole, n = coroutine.resume(child)
                assert(ok and tag == "invoke" and hole == nil and n == 42)
                local ok, value = coroutine.resume(child, "guest", 3)
                assert(ok and value == "nested", tostring(value))
                """);
        runUntil(SLEEPING);
        assertTrue(machine.signal("message", 7, null, 9));
        runUntil(STOPPED);
        assertArrayEquals("nested".getBytes(UTF_8), (byte[]) chip.invoke("getData", machine)[0]);
    }

    @Test
    void componentListsAreCallableAndProxiesSurviveModuleLoading() throws Exception {
        boot("""
                local api = component
                component = nil
                local devices = api.list("eep")
                local id, kind = devices()
                assert(id == ... and kind == "eeprom" and devices[id] == kind)
                assert(devices() == nil)
                local count = 0
                for address, name in api.list(nil, true) do
                  count = count + 1
                  assert(api.proxy(address).get() and api.doc(address, "get"))
                end
                assert(count == 1)
                """);
        runUntil(STOPPED);
    }

    @Test
    void bootsFirmwareAndRunsDiskProgramAcrossCallsAndSignals() throws Exception {
        var disk = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(8192));
        li.cil.oc.core.component.CallContext host = (name, args) -> false;
        var file = disk.invoke("open", host, "init.lua", "w")[0];
        disk.invoke("write", host, file, """
                local name, key, missing, bytes = computer.pullSignal()
                assert(name == "key_down" and key == 123 and missing == nil)
                assert(bytes == string.char(0, 255))
                local chip = next(component.list("eeprom"))
                component.invoke(chip, "setData", "ok ✓")
                computer.shutdown()
                """);
        disk.invoke("close", host, file);
        attach(disk);
        boot("""
                assert(io == nil and os == nil and package == nil and debug == nil and luajava == nil)
                local fs = assert(next(component.list("filesystem")))
                assert(component.type(fs) == "filesystem")
                local file = assert(component.invoke(fs, "open", "/init.lua"))
                local source = assert(component.invoke(fs, "read", file, math.huge))
                component.invoke(fs, "close", file)
                assert(loadstring(source))()
                """);
        runUntil(SLEEPING);
        assertTrue(machine.signal("key_down", 123, null, new byte[]{0, -1}));
        runUntil(STOPPED);
        assertArrayEquals("ok ✓".getBytes(UTF_8), (byte[]) chip.invoke("getData", machine)[0]);
    }

    @Test
    void faultsOnBadOrMissingFirmwareAndCanRestart() throws Exception {
        assertTrue(machine.start());
        runUntil(CRASHED);
        assertTrue(machine.lastError().getMessage().contains("EEPROM"));
        boot("this is invalid");
        runUntil(CRASHED);
        chip.invoke("set", machine, "computer.shutdown()");
        assertTrue(machine.start());
        runUntil(STOPPED);
    }

    @Test
    void preemptsLoopsWithoutLosingContinuationOrBlockingOtherTicks() throws Exception {
        boot("""
                local n = 0
                while n < 100000 do n = n + 1 end
                assert(n == 100000)
                computer.shutdown()
                """);
        for (int i = 0; i < 4; i++) machine.tick();
        assertEquals(RUNNING, machine.state());
        runUntil(STOPPED);
        chip.invoke("set", machine, "while true do end");
        assertTrue(machine.start());
        for (int i = 0; i < 8; i++) machine.tick();
        assertEquals(RUNNING, machine.state());
        machine.close();
    }

    @Test
    void handlesTimeoutAndPushSignalWithoutExposingHostObjects() throws Exception {
        boot("""
                assert(computer.pullSignal(0.05) == nil)
                assert(computer.pushSignal("event", 42, true, "hello"))
                local name, num, flag, text = computer.pullSignal(1)
                assert(name == "event" and num == 42 and flag and text == "hello")
                local ok = pcall(component.invoke, "bogus", "read")
                assert(not ok)
                """);
        runUntil(STOPPED);
    }

    @Test
    void supportsDiscoveryProxiesAndFlatTablesAndResetsGlobalsOnReboot() throws Exception {
        boot("""
                local chip = component.proxy(assert(next(component.list("eeprom", true))))
                assert(next(component.list("eep", true)) == nil)
                assert(component.methods(chip.address).get == true and chip.type == "eeprom")
                assert(#computer.address() == 36 and computer.uptime() >= 0)
                if chip.getData() == "" then
                  marker = 1
                  chip.setData(computer.address())
                  computer.shutdown(true)
                end
                assert(marker == nil and chip.getData() == computer.address())
                local t = {a = "é", [3] = 42, flag = false}
                assert(computer.pushSignal("event", t))
                t.a = "changed"
                local name, data = computer.pullSignal(0)
                assert(name == "event" and data.a == "é" and data[3] == 42 and data.flag == false)
                t.cycle = t
                assert(not pcall(computer.pushSignal, "bad", t))
                """);
        runUntil(STOPPED);
        assertEquals(machine.node().address().toString(), new String((byte[]) chip.invoke("getData", machine)[0], UTF_8));
    }

    @Test
    void resumesAnInterruptedNestedCoroutineInPlace() throws Exception {
        boot("""
                local child = coroutine.create(function()
                  for i = 1, 100000 do end
                  return 42
                end)
                local ok, value = coroutine.resume(child)
                assert(ok and value == 42)
                """);
        runUntil(STOPPED);
    }

    @Test
    void preservesDistinctBinaryTableKeysAndAllowsCatchingBadTimeouts() throws Exception {
        boot("""
                local a, b = string.char(254), string.char(255)
                assert(computer.pushSignal("binary", {[a] = 1, [b] = 2}))
                local _, data = computer.pullSignal(0)
                assert(data[a] == 1 and data[b] == 2)
                assert(not pcall(computer.pullSignal, {}))
                """);
        runUntil(STOPPED);
    }

    @Test
    void writesKeyboardInputToTheBoundScreen() throws Exception {
        var screen = new TextScreen(20, 4);
        attach(new Component<>(TextScreen.TYPE, screen));
        attach(new Component<>(GraphicsCard.TYPE, new GraphicsCard()));
        var node = runtime.network().addNode(Visibility.NETWORK);
        var keyboard = new Keyboard(node);
        node.attach(new Component<>(Keyboard.TYPE, keyboard), Visibility.NETWORK);
        machine.node().connect(node);
        boot("""
                local gpu = component.proxy(next(component.list("gpu")))
                assert(gpu.bind(next(component.list("screen"))))
                gpu.set(1, 1, "Ready")
                local name, address, char, key = computer.pullSignal()
                assert(name == "key_down" and address == next(component.list("keyboard")) and key == 30)
                gpu.set(1, 2, utf8.char(char))
                local up = computer.pullSignal()
                assert(up == "key_up")
                local event, _, text = computer.pullSignal()
                assert(event == "clipboard")
                gpu.set(2, 2, text)
                computer.pullSignal(0.2)
                """);
        runUntil(SLEEPING);
        assertEquals("Ready", screen.line(1).stripTrailing());
        keyboard.keyDown(65, 30);
        keyboard.keyUp(65, 30);
        keyboard.paste("BC");
        machine.tick();
        runUntil(SLEEPING);
        assertEquals("ABC", screen.line(2).stripTrailing());
        runUntil(STOPPED);
        assertTrue(screen.line(2).isBlank());
    }

    @Test
    void packagedFirmwareFindsAndRemembersBootDiskAndReadsMultipleChunks() throws Exception {
        var disk = new MemoryFileSystem(8192);
        var fs = new Component<>(MemoryFileSystem.TYPE, disk);
        li.cil.oc.core.component.CallContext host = (name, args) -> false;
        var handle = fs.invoke("open", host, "/init.lua", "w")[0];
        fs.invoke("write", host, handle, " ".repeat(4096) + """
                assert(component.type(computer.getBootAddress()) == "filesystem")
                local gpu = component.proxy(next(component.list("gpu")))
                gpu.bind(next(component.list("screen")))
                gpu.set(1, 1, "Booted")
                computer.pullSignal(0.2)
                """);
        fs.invoke("close", host, handle);
        var screen = new TextScreen(10, 2);
        attach(new Component<>(TextScreen.TYPE, screen));
        attach(new Component<>(GraphicsCard.TYPE, new GraphicsCard()));
        var drive = runtime.network().addNode(Visibility.NETWORK);
        drive.attach(new Component<>(MemoryFileSystem.TYPE, MemoryFileSystem.restore(8192, disk.snapshot())), Visibility.NETWORK);
        machine.node().connect(drive);
        chip.invoke("setData", host, "missing-disk");
        boot(LuaArchitecture.diskFirmware());
        for (int i = 0; i < 100 && screen.line(1).isBlank(); i++) machine.tick();
        assertEquals("Booted", screen.line(1).stripTrailing());
        runUntil(STOPPED);
        assertTrue(screen.line(1).isBlank());
        assertEquals(drive.address().toString(), new String((byte[]) chip.invoke("getData", host)[0], UTF_8));
        var other = runtime.network().addNode(new UUID(0, 1), Visibility.NETWORK);
        var alternative = new Component<>(MemoryFileSystem.TYPE, new MemoryFileSystem(2048));
        var file = alternative.invoke("open", host, "init.lua", "w")[0];
        alternative.invoke("write", host, file, "error('wrong disk')");
        alternative.invoke("close", host, file);
        other.attach(alternative, Visibility.NETWORK);
        machine.node().connect(other);
        assertTrue(machine.start());
        runUntil(STOPPED);
        other.remove();
        drive.remove();
        machine.start();
        runUntil(CRASHED);
        assertTrue(machine.lastError().getMessage().contains("No bootable filesystem"), machine.lastError().toString());
        assertEquals(drive.address().toString(), new String((byte[]) chip.invoke("getData", host)[0], UTF_8));
    }

    @Test
    void twoIndependentLuaComputersExchangeWiredPackets() throws Exception {
        var cable = runtime.network().addNode(Visibility.NONE);
        try (var sender = runtime.createMachine("lua", UUID.randomUUID())) {
            for (var computer : java.util.List.of(machine, sender)) {
                var card = runtime.network().addNode(Visibility.NETWORK);
                card.attach(new Component<>(WiredModem.TYPE, new WiredModem(card)), Visibility.NEIGHBORS);
                computer.node().connect(card);
                card.connect(cable);
            }
            var rom = runtime.network().addNode(Visibility.NEIGHBORS);
            var program = new Component<>(Eeprom.TYPE, new Eeprom());
            program.invoke("set", sender, """
                    local modem = component.proxy(next(component.list("modem")))
                    assert(modem.open(100))
                    modem.broadcast(99, "ping")
                    local event, target, from, port, distance, data = computer.pullSignal(5)
                    assert(event == "modem_message" and port == 100 and data == "pong")
                    """);
            rom.attach(program, Visibility.NEIGHBORS);
            sender.node().connect(rom);
            chip.invoke("set", machine, """
                    local modem = component.proxy(next(component.list("modem")))
                    modem.open(99)
                    local event, target, from, port, distance, data = computer.pullSignal(5)
                    assert(event == "modem_message" and target == modem.address and port == 99)
                    assert(data == "ping" and distance == 0)
                    modem.send(from, 100, "pong")
                    """);
            var bios = runtime.network().addNode(Visibility.NEIGHBORS);
            bios.attach(chip, Visibility.NEIGHBORS);
            machine.node().connect(bios);
            machine.start();
            runUntil(SLEEPING);
            sender.start();
            for (int i = 0; i < 150; i++) {
                machine.tick();
                sender.tick();
            }
            assertEquals(STOPPED, machine.state(), () -> String.valueOf(machine.lastError()));
            assertEquals(STOPPED, sender.state(), () -> String.valueOf(sender.lastError()));
        }
    }

    @Test
    void directCallsUseTheCurrentSliceUntilTheBudgetRunsOut() throws Exception {
        boot("""
                local rom = component.proxy(...)
                local before = computer.uptime()
                for i = 1, 8 do assert(#rom.get() > 0) end
                assert(computer.uptime() == before)
                rom.get()
                assert(computer.uptime() > before)
                """);
        runUntil(STOPPED);
    }

    @Test
    void upgradesOldBootMediaWithoutReplacingProgramsOrFillingFullDisks() throws Exception {
        var old = OpenOS.disk(1024 * 1024);
        var fs = new Component<>(MemoryFileSystem.TYPE, old);
        var tools = java.util.List.of("boot/95_partitions.lua", "bin/fdisk.lua", "bin/mkfs.lua", "lib/partition.lua");
        // A pre-existing tool can depend on a different partition library.
        for (int i = 0; i < 3; i++) assertEquals(true, fs.invoke("remove", machine, tools.get(i))[0]);
        assertSame(old, OpenOS.upgrade(old));
        assertEquals(true, fs.invoke("remove", machine, tools.getLast())[0]);
        fs.invoke("setLabel", machine, "personal");
        int used = (int)fs.invoke("spaceUsed", machine)[0];
        var full = MemoryFileSystem.restore(used + 2048, old.snapshot());
        assertSame(full, OpenOS.upgrade(full));
        assertArrayEquals(old.snapshot(), full.snapshot());
        var updated = new Component<>(MemoryFileSystem.TYPE, OpenOS.upgrade(old));
        for (String tool : tools) assertEquals(true, updated.invoke("exists", machine, tool)[0], tool);
        assertEquals("personal", updated.invoke("getLabel", machine)[0]);
    }

    @Test
    void guestReadsCurrentEnergyAcrossSleepsAndPowerChanges() throws Exception {
        boot("""
                assert(computer.energy() == math.huge and computer.maxEnergy() == 500)
                computer.pullSignal(1)
                local first = computer.energy()
                assert(first > 0 and first < 20 and computer.maxEnergy() == 30)
                computer.pullSignal(1)
                assert(computer.energy() < first and computer.maxEnergy() == 30)
                """);
        runUntil(SLEEPING);
        machine.power().configure(30, 20, false);
        runUntil(STOPPED);
        assertTrue(machine.energy() < 20);
    }

    @Test void internetHandlesPreserveOpenOsCallingConvention() throws Exception {
        var methods = new java.util.HashMap<String,li.cil.oc.core.component.Callback<String>>();
        for (String name : java.util.List.of("request","connect"))
            methods.put(name,new li.cil.oc.core.component.Callback<>(name,(d,c,a) -> new Object[]{"handle"}));
        for (String name : java.util.List.of("read","write","finishConnect","response","close"))
            methods.put(name,new li.cil.oc.core.component.Callback<>(name,(d,c,a) ->
                    new Object[]{name,a.checkString(0),a.isDefined(1) ? a.checkString(1) : null}));
        attach(new Component<>(new li.cil.oc.core.component.ComponentType<>("internet",methods),"test"));
        boot("""
                local i=component.proxy(component.list("internet")())
                local h=i.request("http://example.invalid/")
                local op,id,arg=h.read("chunk")
                assert(op=="read" and id=="handle" and arg=="chunk")
                assert(h.response()=="response" and h.finishConnect()=="finishConnect" and h.close()=="close")
                local sock=i.connect("example.invalid",80)
                assert(sock.write("ok")=="write" and sock.id()=="handle")
                """);
        runUntil(STOPPED);
    }
}
