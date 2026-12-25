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

async function open(page) {
  host = spawn("java", ["-cp", libs, "li.cil.oc.standalone.Main", data], {stdio:["ignore","pipe","inherit"]});
  let log = "";
  for await (const chunk of host.stdout) {
    log += chunk;
    const link = log.match(/http:\/\/127\.0\.0\.1:\d+\/#[-0-9a-f]{36}/);
    if (link) {
      await page.goto(link[0]);
      await page.waitForFunction(() => document.getElementById("display").textContent.includes("> █"));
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
    const page = await browser.newPage({viewport:{width:390,height:844}});
    page.setDefaultTimeout(10000);
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    const screen = page.locator("#display");
    const line = value => page.waitForFunction(value =>
      Array.from(document.querySelectorAll("#display div")).some(row => row.textContent.trim() === value), value);
    await open(page);
    assert(await page.evaluate(() => document.body.scrollWidth <= innerWidth));
    await screen.click();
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
    await page.click("#power");
    await line("> █");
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
    await page.goto("about:blank");
    await stop();

    await open(page);
    await screen.click();
    assert.equal(await screenTier.inputValue(), "2");
    assert.equal(await gpuTier.inputValue(), "3");
    await page.keyboard.insertText("disk.read(disk.open('n'), 99)");
    await page.keyboard.press("Enter");
    await line("saved");
    assert.deepEqual(errors, []);
    console.log("Browser console and saved disk passed");
  } finally {
    await browser.close();
    await stop();
    rmSync(data, {recursive:true, force:true});
  }
}

test().catch(error => { console.error(error); process.exitCode = 1; });
