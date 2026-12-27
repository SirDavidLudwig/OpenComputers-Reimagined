// Optional end-to-end check against the installed distribution. See README.md.
const {chromium} = require("playwright");
const {spawn} = require("node:child_process");
const {once} = require("node:events");
const {mkdtempSync, rmSync} = require("node:fs");
const {tmpdir} = require("node:os");
const {join} = require("node:path");
const assert = require("node:assert/strict");

const libs = join(process.argv[2] || join(__dirname, "../../../build/install/opencomputers-standalone"), "lib/*");
const data = mkdtempSync(join(tmpdir(), "oc-browser-"));
let host;

async function open(page, openOS = false) {
  const args = openOS ? ["--openos", join(data, "openos")] : [data];
  host = spawn("java", ["-cp", libs, "li.cil.oc.standalone.Main", ...args], {stdio:["ignore","pipe","inherit"]});
  let log = "";
  for await (const chunk of host.stdout) {
    log += chunk;
    const link = log.match(/http:\/\/127\.0\.0\.1:\d+\/#[-0-9a-f]{36}/);
    if (link) {
      await page.goto(link[0]);
      await page.waitForFunction(prompt => document.getElementById("display").textContent.includes(prompt),
        openOS ? "/home #" : "> █", {timeout:openOS ? 30000 : 10000});
      return;
    }
  }
  throw new Error("Host exited before publishing a console link");
}

async function stop() {
  if (host && host.exitCode === null && host.signalCode === null) {
    const closed = once(host, "exit");
    host.kill();
    await closed;
  }
}

async function test() {
  const browser = await chromium.launch();
  try {
    const context = await browser.newContext({viewport:{width:390,height:844}});
    const page = await context.newPage();
    page.setDefaultTimeout(10000);
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    const screen = page.locator("#display");
    const line = value => page.waitForFunction(value =>
      Array.from(document.querySelectorAll("#display div")).some(row => row.textContent.trim() === value), value);
    await open(page);
    assert(await page.evaluate(() => document.body.scrollWidth <= innerWidth));
    await screen.click();
    // Check the requested refresh interval independently of browser timer throttling.
    await page.evaluate(() => {
      const schedule = window.setTimeout;
      window.setTimeout = (callback, delay, ...args) => {
        if (callback.name === "poll") {
          window.setTimeout = schedule;
          window.pollDelay = delay;
        }
        return schedule(callback, delay, ...args);
      };
    });
    const interval = await (await page.waitForFunction(() => window.pollDelay)).jsonValue();
    assert(interval <= 50, `Active terminal waits ${interval}ms between frames`);
    await page.keyboard.insertText("12+54x");
    for (const inputType of ["deleteContentBackward","insertLineBreak"]) {
      await page.locator("#input").evaluate((el, inputType) => el.dispatchEvent(
        new InputEvent("beforeinput", {bubbles:true, cancelable:true, inputType})), inputType);
    }
    await line("66");

    await page.setViewportSize({width:1280,height:840});
    const down = page.waitForRequest(r => r.url().endsWith("/down"));
    await page.keyboard.press("Minus");
    assert.equal((await down).postData(), "45 12");
    await page.keyboard.type("42");
    await page.keyboard.press("Enter");
    await line("-42");
    await page.getByRole("button", {name:"devices", exact:true}).click();
    await line("> devices█");
    await page.keyboard.press("Enter");
    await page.waitForFunction(() => document.getElementById("display").textContent.includes("filesystem"));
    await page.keyboard.press("Escape");
    assert(!await page.locator("#input").evaluate(el => el === document.activeElement));
    await screen.click();
    await page.keyboard.insertText("local f=disk.open('n','w');disk.write(f,'saved');disk.close(f);print(77)");
    await page.keyboard.press("Enter");
    await line("77");
    await page.click("#power");
    await page.getByText("Powered off", {exact:true}).waitFor();
    await page.click("#assembly summary");
    assert.equal(await page.getAttribute("#cpu", "title"), "Architecture: Lua 5.3");
    await page.selectOption("#cpu", "THREE");
    await page.selectOption("#memory1", "K1024");
    await page.selectOption("#caseGpu", "0");
    await page.click("#applyParts");
    await page.waitForSelector("#gpuTier", {state:"detached"});
    await page.click("#power");
    await page.waitForFunction(() => document.querySelector("#error").textContent.includes("no GPU"));
    await page.waitForSelector("#status.fault");
    await page.selectOption("#caseGpu", "2");
    await page.click("#applyParts");
    await page.waitForSelector("#gpuTier");
    await page.click("#power");
    await line("> █");
    assert.equal(await page.locator("#status.fault").count(), 0);
    assert(await page.isEnabled("#cpu"));
    assert(await page.isDisabled("#caseTier"));
    await page.selectOption("#memory2", "-");
    await page.click("#applyParts");
    await page.waitForFunction(() => document.querySelector("#caseSummary").textContent.includes("1024 KiB"));
    assert.equal(await page.locator("#status.fault").count(), 0);
    await page.click("#assembly summary");
    const screenTier = page.getByLabel("Screen tier", {exact:true});
    const gpuTier = page.getByLabel("Graphics card tier", {exact:true});
    const apply = page.getByRole("button", {name:"Apply and restart"});
    const mode = async (monitor, card, expected) => {
      await screenTier.selectOption(monitor);
      await gpuTier.selectOption(card);
      await apply.click();
      await page.getByText(expected, {exact:true}).waitFor();
      await line("> █");
      assert(await screen.evaluate(el => el.scrollWidth <= el.clientWidth + 1));
    };
    await mode("3", "1", "50 × 16 · 1-bit");
    await page.waitForFunction(() => document.querySelector("#display span")?.style.color === "rgb(255, 255, 255)");
    await mode("3", "3", "160 × 50 · 8-bit");
    await mode("2", "3", "80 × 25 · 4-bit");
    const button = name => page.getByRole("button", {name, exact:true});
    const selectScreen = async n => {
      const toggle = button("Screen " + n);
      if (n === 1) await toggle.press("Enter");
      else await toggle.click();
      await page.getByRole("button", {name:"Screen " + n, exact:true, pressed:true}).waitFor();
      assert(await toggle.evaluate(el => document.activeElement === el), "Keep keyboard focus on the screen switch");
    };
    await button("Add screen").click();
    await button("Remove screen").waitFor();
    await screenTier.selectOption("1");
    await apply.click();
    await page.getByText("50 × 16 · 1-bit", {exact:true}).waitFor();
    await selectScreen(1);
    await line("> █");
    assert.equal(await screenTier.inputValue(), "2");
    await screen.click();
    await page.keyboard.insertText("gpu.bind(screenAddress(2)); gpu.set(1,1,'Second')");
    await page.keyboard.press("Enter");
    await line("> █");
    await selectScreen(2);
    await line("Second");
    const other = await context.newPage();
    await other.goto(page.url());
    await other.getByRole("button", {name:"Screen 1", pressed:true}).waitFor();
    assert((await other.locator("#display").textContent()).includes("OpenComputers"));
    await other.close();
    await line("Second");
    await button("help").click();
    await line("> help█");
    await page.keyboard.press("Enter");
    await line("> █");
    await selectScreen(2);
    await line("Second");
    await page.goto("about:blank");
    await stop();

    await open(page);
    await screen.click();
    assert.equal(await screenTier.inputValue(), "2");
    assert.equal(await gpuTier.inputValue(), "3");
    assert.equal(await page.inputValue("#cpu"), "THREE");
    assert.equal(await page.inputValue("#memory1"), "K1024");
    await page.keyboard.insertText("disk.read(disk.open('n'), 99)");
    await page.keyboard.press("Enter");
    await line("saved");
    await page.setViewportSize({width:390,height:844});
    await selectScreen(2);
    assert.equal(await screenTier.inputValue(), "1");
    assert(await page.evaluate(() => document.body.scrollWidth <= innerWidth));
    await button("Remove screen").click();
    await button("Screen 2").waitFor({state:"detached"});
    await line("saved");
    await page.locator("#energy summary").click();
    const unlimited = page.getByLabel("Unlimited power");
    assert(await unlimited.isChecked());
    const supply = page.getByLabel("Supply per tick");
    assert.match(await supply.evaluate(el => document.getElementById(el.getAttribute("aria-describedby")).textContent),
      /[Uu]nlimited power.*0.*battery/);
    await unlimited.uncheck();
    await page.getByLabel("Capacity").fill("600");
    await supply.fill("1e-999");
    assert(!await supply.evaluate(el => el.checkValidity()), "A tiny supply must not silently become zero");
    await supply.fill("0");
    await page.waitForResponse(r => r.url().includes("/state?"));
    assert.equal(await page.getByRole("meter").getAttribute("max"), "500");
    await button("Apply power").click();
    await page.waitForFunction(() => document.querySelector("meter").max === 600 &&
      document.querySelector("meter").value < 500);
    assert(!await unlimited.isChecked());
    assert(await page.evaluate(() => document.body.scrollWidth <= innerWidth));
    await line("saved");
    await button("Power off").click();
    await button("Power on").waitFor();
    await page.getByLabel("Capacity").fill("0.17");
    await button("Apply power").click();
    await page.waitForFunction(() => document.querySelector("meter").value === 0.17);
    assert.equal(await page.locator("#powerMode").textContent(), "Battery · 100%");
    assert.deepEqual(errors, []);
    console.log("Browser console and saved disk passed");
    await page.goto("about:blank");
    await stop();

    await page.addInitScript(() => {
      window.played = [];
      const play = HTMLMediaElement.prototype.play;
      HTMLMediaElement.prototype.play = function() {
        return play.call(this).then(() => window.played.push(this.src.split("/").at(-1)));
      };
      const start = OscillatorNode.prototype.start;
      OscillatorNode.prototype.start = function(...args) {
        if (this.frequency.value === 660) this.onended = () => window.toneEnded = true;
        window.played.push(this.type + this.frequency.value);
        return start.apply(this, args);
      };
    });
    await open(page, true);
    await page.click("#sound");
    await page.waitForFunction(() => window.played.includes("computer_running.ogg"));
    await page.evaluate(() => {
      const view = {activity:{...lastActivity, sequence:lastActivity.sequence + 1,
        tones:[{frequency:660, milliseconds:5000, pattern:"."}]}, floppy:lastFloppy, openOS:true};
      feedback(view, true);
      feedback(view, false);
    });
    await page.waitForFunction(() => window.toneEnded, null, {timeout:1500});
    assert(await page.evaluate(() => document.body.scrollWidth <= innerWidth));
    await page.setViewportSize({width:1280,height:840});
    await page.getByText("OpenOS", {exact:true}).waitFor();
    await button("lua").click();
    await page.keyboard.press("Enter");
    await line("lua>");
    await page.keyboard.insertText("computer.beep(880,0.2)");
    await page.keyboard.press("Enter");
    await page.waitForFunction(() => window.played.includes("square880"));
    await page.keyboard.insertText("6*7");
    await page.keyboard.press("Enter");
    await line("42");
    await page.keyboard.press("Control+d");
    await line("/home #");
    await page.keyboard.insertText("lua");
    await page.keyboard.press("Enter");
    await line("lua>");
    await page.keyboard.insertText("clear()");
    await page.keyboard.press("Enter");
    await page.waitForFunction(() => document.querySelector("#display div").textContent.trim() === "lua>");
    await page.keyboard.insertText("exit");
    await page.keyboard.press("Enter");
    await line("/home #");
    await page.keyboard.insertText("edit answer.lua");
    await page.keyboard.press("Enter");
    await screen.getByText(/New File/).waitFor();
    await page.keyboard.insertText("print(12*12)");
    await button("Ctrl+S").click();
    await screen.getByText(/written/).waitFor();
    await button("Ctrl+W").click();
    await line("/home #");
    await page.keyboard.insertText("lua answer.lua");
    await page.keyboard.press("Enter");
    await line("144");
    assert.deepEqual(errors, []);
    console.log("OpenOS shell, Lua, keyboard shortcuts and editor passed");

    const floppy = page.getByLabel("Floppy disk", {exact:true});
    assert.equal(await floppy.inputValue(), "installer");
    assert(await floppy.isEnabled());
    await page.keyboard.insertText("install");
    await page.keyboard.press("Enter");
    await screen.getByText(/\d+%\s+\d+\/\d+\s+sectors/).waitFor({timeout:30000});
    await screen.getByText(/\d+%\s+\d+\/\d+\s+\/bin\//).waitFor({timeout:30000});
    await page.waitForFunction(() => document.querySelector("#hdd.active") && document.querySelector("#fdd.active")
      && window.played.some(s => s.startsWith("floppy_access")) && window.played.some(s => s.startsWith("hdd_access")));
    assert.equal(await page.evaluate(() => window.played.filter(s => s === "square880").length), 1);
    await screen.getByText(/Installation complete!/).waitFor({timeout:120000});
    await page.click("#power");
    await page.getByText("Powered off", {exact:true}).waitFor();
    await page.click("#assembly summary");
    for (const drive of ["1", "0", "1"]) {
      if (await page.inputValue("#bay1") !== drive) {
        await page.selectOption("#bay1", drive);
        await page.click("#applyParts");
        await page.waitForFunction(drive => document.querySelector("#hardware").textContent.includes("Drive A") === (drive === "1"), drive);
      }
      await page.click("#power");
      // The powered screen can show the previous frame until OpenOS initializes the GPU.
      await page.waitForFunction(() => document.querySelector("#uptime").textContent >= "00:00:03" &&
        document.querySelector("#display").textContent.includes("/home #"), null, {timeout:30000});
      assert.equal(await floppy.inputValue(), "installer");
      const boot = await screen.textContent();
      assert.equal(boot.includes("/home is temporary"), drive === "0", boot);
      await page.click("#power");
      await page.getByText("Powered off", {exact:true}).waitFor();
    }
    await floppy.selectOption("empty");
    await page.waitForFunction(() => window.played.includes("floppy_eject.ogg"));
    await page.click("#sound");
    assert.equal(await page.getAttribute("#sound", "aria-pressed"), "false");
    await page.waitForFunction(() => !document.querySelector("#floppy").disabled &&
      !document.querySelector("#hardware").textContent.includes("Floppy disk"));
    await page.click("#power");
    await page.waitForFunction(() => document.querySelector("#display").textContent.includes("/home #"),
      null, {timeout:30000});
    assert.equal(await floppy.inputValue(), "empty");
    assert(!(await screen.textContent()).includes("/home is temporary"));
    const external = page.getByLabel("External drive", {exact:true});
    assert.equal(await external.inputValue(), "disconnected");
    await external.selectOption("data");
    await page.waitForFunction(() => document.querySelector("#hardware").textContent.includes("External floppy"));
    await floppy.selectOption("data");
    await page.waitForFunction(() => document.querySelector("#hardware").textContent.includes("Floppy disk"));
    await floppy.selectOption("empty");
    await page.waitForFunction(() => !document.querySelector("#hardware").textContent.includes("Floppy disk"));
    assert.equal(await page.locator("#status.fault").count(), 0);
    await page.selectOption("#cpu", "NONE");
    await page.click("#applyParts");
    await page.getByText("Powered off", {exact:true}).waitFor();
    await page.click("#power");
    await page.waitForFunction(() => document.querySelector("#error").textContent.includes("no CPU"));
    await page.selectOption("#cpu", "TWO");
    await page.click("#applyParts");
    await page.waitForFunction(() => document.querySelector("#error").hidden);
    await page.click("#power");
    await screen.getByText(/\/home #/).waitFor({timeout:30000});
    await page.selectOption("#memory1", "-");
    await page.selectOption("#memory2", "-");
    await page.click("#applyParts");
    await screen.getByText(/Unrecoverable Error/).waitFor();
    assert((await screen.textContent()).includes("No RAM is installed in the computer."));
    assert(await page.isHidden("#overlay"));
    assert.deepEqual(errors, []);
    assert.equal(await external.inputValue(), "data");
    await external.selectOption("empty");
    await page.waitForFunction(() => !document.querySelector("#hardware").textContent.includes("External floppy"));
    await external.selectOption("disconnected");
    await page.waitForFunction(() => !document.querySelector("#hardware").textContent.includes("Disk drive"));
    console.log("OpenOS installation, floppy ejection, external media and hard drive boot passed");
  } finally {
    await browser.close();
    await stop();
    rmSync(data, {recursive:true, force:true});
  }
}

test().catch(error => { console.error(error); process.exitCode = 1; });
