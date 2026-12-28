"use strict";
const el = id => document.getElementById(id);
const input = el("input");
const display = el("display");
const commands = document.querySelectorAll("#commands button");
const token = location.hash.slice(1);
const names = {
  screen:"Screen", gpu:"Graphics card", keyboard:"Keyboard",
  raid:"RAID controller", drive:"Hard drive", disk_drive:"Disk drive", storage:"Storage", filesystem:"Filesystem", eeprom:"EEPROM", modem:"Modem"
};
let openOS = false, active = false, clipboardTimer, inventory = "", previousFrame = "";
let pending = Promise.resolve();
let selected = 1, requested = 1, editing = false, swapping = false;
let energyEdited = false, savingEnergy = false;

function toast(message) {
  clearTimeout(clipboardTimer);
  el("toast").textContent = message;
  el("toast").hidden = false;
  clipboardTimer = setTimeout(() => el("toast").hidden = true, 2300);
}

async function request(path, body) {
  const response = await fetch("/" + path, {
    method: body === undefined ? "GET" : "POST",
    headers: {Authorization: "Bearer " + token}, body, signal: AbortSignal.timeout(4000)
  });
  if (!response.ok) throw new Error(({
    400:path === "hardware" ? "Check the case tier and installed parts." : "Invalid selection.",
    403:"Use the full private link printed by the running host.",
    409:path === "hardware" ? "Power off to change cases." : "The computer is off.",
    413:"Paste up to 4096 bytes at once."
  })[response.status] || "Request failed (" + response.status + ").");
  return response.status === 200 ? response.json() : true;
}

function send(path, body) {
  // Preserve key order even when several browser requests could race.
  pending = pending.then(() => request(path, body)).catch(error => toast(error.message));
  return pending;
}

function enable(connected, running) {
  el("connection").classList.toggle("active", connected);
  el("connection").lastElementChild.textContent = connected ? "Connected" : "Disconnected";
  el("power").disabled = !connected;
  el("add").disabled = el("remove").disabled = !connected || editing;
  el("restart").disabled = !connected || !running;
  el("external").disabled = el("floppy").disabled = !connected || swapping;
  el("caseFields").disabled = !connected || savingParts;
  el("caseTier").disabled = running;
  if (!connected) el("applyParts").disabled = true;
  el("raidFields").disabled = !connected;
  el("energyFields").disabled = !connected || savingEnergy;
  el("power").lastElementChild.textContent = running ? "Power off" : "Power on";
  input.disabled = !connected || !running;
  for (const select of document.querySelectorAll("#hardware select")) select.disabled = !connected;
  if (!connected) el("changes").hidden = true;
  for (const button of document.querySelectorAll(".shortcuts button")) button.disabled = input.disabled;
  const focus = running && !active;
  active = connected && running;
  if (focus && matchMedia("(pointer:fine)").matches) input.focus({preventScroll:true});
}

function identify(button, name, address) {
  button.disabled = false;
  button.textContent = address.slice(0, 8);
  button.title = "Copy " + name + " address · " + address;
  button.setAttribute("aria-label", button.title);
  button.onclick = async () => {
    try {
      await navigator.clipboard.writeText(address);
      toast("Address copied");
    } catch {
      toast(address);
    }
  };
}

function icon(type) {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = 20;
  canvas.setAttribute("aria-hidden", "true");
  const brush = canvas.getContext("2d");
  const dark = "#243336", steel = "#929f9e", light = "#dbe4df", mint = "#65e3af", gold = "#f3ba60";
  function box(x,y,w,h,c) {
    brush.fillStyle = c;
    brush.fillRect(x,y,w,h);
  }
  switch (type) {
    case "screen":
      box(7,14,6,3,dark); box(5,17,10,1,dark); box(1,2,18,13,dark);
      box(2,3,16,11,steel); box(3,4,14,9,dark); box(5,6,1,1,mint);
      box(6,7,1,1,mint); box(5,8,1,1,mint); box(8,9,4,1,mint);
      break;
    case "keyboard":
      box(9,2,2,4,dark); box(0,6,20,10,dark); box(1,7,18,7,light);
      for(let y=8;y<13;y+=2) for(let x=2;x<18;x+=3) box(x,y,2,1,dark);
      box(5,12,9,1,dark); box(16,8,2,1,"#ba5528");
      break;
    case "disk_drive": case "floppy":
      box(2,2,16,16,dark); box(3,3,14,14,"#357561"); box(6,2,8,6,steel); box(11,3,2,4,dark);
      box(5,10,10,7,light); box(5,10,10,2,mint); box(7,14,6,1,steel);
      break;
    case "drive": case "filesystem":
      box(3,1,14,18,dark); box(4,2,12,14,steel); box(6,4,8,8,light);
      box(5,6,10,4,light); box(8,6,4,4,dark); box(9,7,2,2,steel);
      box(12,10,1,3,dark); box(13,12,1,3,dark); box(5,17,6,1,gold);
      break;
    case "eeprom":
      for(let x=4;x<=16;x+=3){box(x,3,1,14,dark);box(x,4,1,12,gold)}
      box(2,5,16,10,dark); box(3,6,14,7,"#536265"); box(5,7,10,5,light);
      box(6,8,7,1,steel); box(6,10,4,1,steel);
      break;
    default:
      box(1,4,18,11,dark); box(2,5,16,9,"#45956c"); box(0,3,2,14,steel);
      for(let x=6;x<17;x+=2) box(x,15,1,2,gold);
      if (type === "gpu") {
        box(4,6,8,7,dark); box(5,7,6,5,steel); box(7,8,2,3,dark);
        box(13,6,4,3,dark); box(13,10,4,3,dark);
      } else {
        box(1,6,7,7,light); box(1,7,5,5,dark); box(2,10,3,1,gold);
        box(10,7,6,5,dark); box(16,5,2,1,mint);
      }
  }
  return canvas;
}

const tiers = [
  {width:50, height:16, bits:1},
  {width:80, height:25, bits:4},
  {width:160, height:50, bits:8}
];
let installed = "";

function mode(width, height, bits) {
  return width + " × " + height + " · " + bits + "-bit";
}

function selector(type, name) {
  const select = document.createElement("select");
  select.id = type + "Tier";
  select.setAttribute("aria-label", name + " tier");
  tiers.forEach(({width,height,bits}, i) => {
    select.add(new Option("Tier " + (i+1) + " · " + mode(width,height,bits), String(i+1)));
  });
  select.onchange = preview;
  return select;
}

const memory = [["-","Empty"], ...[192,256,384,512,768,1024].map(k => ["K"+k, k+" KiB"])];
const disks = ["Empty", "A · 1 MiB", "B · 2 MiB", "C · 4 MiB"];
const sockets = [];
function socket(id, name, options) {
  const label = document.createElement("label");
  const select = document.createElement("select");
  select.id = id;
  options.forEach((option,i) => {
    const [value,text] = Array.isArray(option) ? option : [i,option];
    select.add(new Option(text,value));
  });
  label.append(name,select);
  el("caseFields").append(label);
  sockets.push(select);
}
socket("caseTier","Case",[[1,"Tier 1"],[2,"Tier 2"],[3,"Tier 3"],[4,"Creative"]]);
socket("cpu","Processor",["NONE","ONE","TWO","THREE","CREATIVE"].map((v,i) =>
  [v,["Empty","Tier 1","Tier 2","Tier 3","Creative"][i]]));
socket("memory1","Memory 1",memory);
socket("memory2","Memory 2",memory);
socket("caseGpu","Graphics",["Empty","Tier 1","Tier 2","Tier 3"]);
socket("modems","Network",["Empty","1 wired card",["radio1","Wireless T1"],["radio2","Wireless T2"],
  [2,"2 wired cards"],["wired+radio1","Wired + wireless T1"],["wired+radio2","Wired + wireless T2"],
  ["radio1+radio1","2 wireless T1"],["radio1+radio2","Wireless T1 + T2"],["radio2+radio2","2 wireless T2"],["linked","Linked card"]]);
socket("chip","EEPROM",["Empty","Chip A","Chip B"]);
socket("bay1","Drive 1",disks);
socket("bay2","Drive 2",disks);

let currentParts = "", savingParts = false;
function partsText() { return sockets.map(s => s.value).join(" "); }

function assembly(view) {
  const values = view.hardware.split(" ");
  if (view.hardware !== currentParts || active && values[0] !== el("caseTier").value) {
    currentParts = view.hardware;
    sockets.forEach((socket,i) => { socket.value = values[i]; });
  }
  el("cpu").title = el("cpu").value === "NONE" ? "" : "Architecture: Lua 5.3";
  const level = Number(values[0]);
  const kib = values.slice(2,4).reduce((sum,s) => sum + (Number(s.slice(1)) || 0),0);
  el("caseSummary").textContent = (level === 4 ? "Creative" : "Tier "+level) + " · " + kib + " KiB";
  el("floppy").hidden = el("floppy").labels[0].hidden = level < 3;
  if (el("gpuTier")) for (const o of el("gpuTier").options) o.disabled = Number(o.value) > level;
  const tier = Number(el("caseTier").value);
  const max = [3,tier,2*tier,2*tier,tier,tier < 3 ? 2 : tier === 3 && el("caseGpu").value === "3" ? 9 : 10,2,tier,tier-1];
  let error = "";
  sockets.forEach((s,i) => {
    s.parentElement.hidden = i >= 7 && !view.openOS;
    for (const o of s.options) o.disabled = o.index > max[i];
    const invalid = s.selectedIndex > max[i];
    s.setAttribute("aria-invalid",String(invalid));
    if (invalid) error = "Choose lower-tier parts or empty the highlighted slots.";
  });
  if (el("bay1").value !== "0" && el("bay1").value === el("bay2").value)
    error = "Each hard drive can occupy only one bay.";
  if (view.openOS && tier < 3 && view.floppy !== "empty") error = "Eject the floppy before switching to a smaller case.";
  el("applyParts").disabled = savingParts || !!error || currentParts === partsText();
  el("caseHint").textContent = error || (active
    ? "Changing CPUs stops the computer. Removing RAM or the system disk may crash it."
    : "Removed disks and chips keep their contents. Apply changes before powering on.");
}

el("caseForm").onsubmit = async event => {
  event.preventDefault();
  savingParts = el("caseFields").disabled = el("applyParts").disabled = true;
  if (await send("hardware",partsText())) toast("Hardware saved");
  savingParts = false;
};

function choices() {
  return el("screenTier").value + " " + el("gpuTier").value;
}

function preview() {
  if (!el("gpuTier")) {
    el("changes").hidden = true;
    return;
  }
  el("changes").hidden = installed === choices();
  const tier = tiers[Math.min(el("screenTier").value, el("gpuTier").value) - 1];
  el("limit").textContent = "Combined limit · " + mode(tier.width, tier.height, tier.bits);
  el("apply").textContent = active ? "Apply and restart" : "Apply hardware";
}

el("apply").onclick = async () => {
  el("apply").disabled = true;
  await send("display", selected + " " + choices());
  el("apply").disabled = false;
  if (active) input.focus({preventScroll:true});
};

async function editScreen(action, slot) {
  editing = true;
  el("add").disabled = el("remove").disabled = true;
  if (await send("screens", action + " " + slot)) requested = action === "add" ? slot : 1;
  editing = false;
}

function switcher(view) {
  const buttons = Object.keys(view.screens).map(number => {
    const button = document.createElement("button");
    button.textContent = "Screen " + number;
    button.setAttribute("aria-pressed", Number(number) === selected);
    button.onclick = () => { requested = Number(number); };
    return button;
  });
  const group = el("screens");
  const focused = group.contains(document.activeElement);
  group.replaceChildren(...buttons);
  if (focused) group.querySelector('[aria-pressed="true"]').focus({preventScroll:true});
  let next = 2;
  while (view.screens[next]) next++;
  el("add").hidden = next > view.maxScreens;
  el("add").onclick = () => editScreen("add", next);
  el("remove").hidden = selected === 1;
  el("remove").onclick = () => editScreen("remove", selected);
  el("example").hidden = openOS || selected === 1;
  el("example").querySelector("code").textContent =
    'gpu.bind(screenAddress(' + selected + ')); gpu.set(1,1,"Hello")';
  display.setAttribute("aria-label", "Screen " + selected);
}

function hardware(view) {
  const key = JSON.stringify([view.devices, view.floppyAddress, view.externalAddress, view.temporaryAddress, selected]);
  if (openOS !== view.openOS) {
    openOS = view.openOS;
    el("system").textContent = openOS ? "OpenOS" : "Lua console";
    input.setAttribute("aria-label", "Type in the " + (openOS ? "OpenOS terminal" : "Lua console"));
    el("shortcuts").hidden = !openOS;
    el("floppySlot").hidden = !openOS;
    commands[0].textContent = openOS ? "lua" : "help";
    commands[1].textContent = openOS ? "components" : "devices";
  }
  if (key === inventory) return;
  inventory = key;
  installed = "";
  switcher(view);
  identify(el("address"), "computer", view.address);
  const addresses = Object.entries(view.devices);
  const media = Object.entries(view.drives);
  el("installHint").textContent = [
    "Power off and install a hard drive to keep your work.",
    "For a blank HDD, run install, then reboot.",
    "Run fdisk drives to list addresses. Use install --drive=ADDRESS to select a blank disk."
  ][media.length];
  el("count").textContent = addresses.length;
  el("hardware").replaceChildren();
  for (const [address, type] of addresses) {
    if (type === "screen" && address !== view.screens[selected]) continue;
    const floppy = address === view.floppyAddress || address === view.externalAddress;
    let name = view.modems[address] || names[type] || type;
    if (type === "drive") {
      const number = media.find(([,id]) => address === id)?.[0];
      if (number) name = "Drive " + disks[number];
    }
    if (floppy) name = address === view.externalAddress ? "External floppy" : "Floppy disk";
    else if (address === view.diskAddress) name = "System disk";
    else if (address === view.temporaryAddress) name = "Temporary drive";
    const li = document.createElement("li");
    const label = document.createElement("strong");
    label.textContent = type === "screen" ? "Screen " + selected : name;
    const copy = document.createElement("button");
    copy.className = "copy";
    identify(copy, label.textContent, address);
    li.append(icon(floppy ? "floppy" : type), label, copy);
    if (type === "screen" || type === "gpu") li.append(selector(type, name));
    el("hardware").append(li);
  }
}

function color(rgb) { return "#" + rgb.toString(16).padStart(6,"0"); }

const energyFormat = new Intl.NumberFormat(undefined, {maximumFractionDigits:6});

let lastBays;
function renderRaid({openOS, raid}) {
  el("raid").hidden = !openOS;
  el("connectRaid").hidden = !!raid;
  el("raidControls").hidden = !raid;
  el("raidHealth").textContent = raid ? (raid.level + " " + raid.status).trim() : "Off";
  if (!raid) return;
  const working = ["rebuilding","scrubbing"].includes(raid.status);
  el("raidProgress").textContent = working ? Math.floor(raid.progress * 100) + "% complete" :
    raid.errors ? raid.errors + " mismatched stripes" : raid.drive ? "Drive " + raid.drive.slice(0,8) : "";
  el("raidCreate").hidden = !!raid.level;
  el("scrubRaid").hidden = !["online","inconsistent"].includes(raid.status) || ["0","jbod"].includes(raid.level);
  const key = JSON.stringify([raid.disks, raid.spares, raid.status]);
  if (lastBays === key) return;
  lastBays = key;
  el("raidBays").replaceChildren();
  for (let slot = 1; slot <= 6; slot++) {
    const disk = raid.disks.find(d => d.slot === slot);
    const label = document.createElement("label");
    const select = document.createElement("select");
    select.add(new Option(disk ? disk.id.slice(0,8) + " · " + disk.status : "Empty", ""));
    if (disk) {
      select.add(new Option("Eject", "eject " + slot));
      if (raid.status === "degraded" && ["unused","stale"].includes(disk.status))
        select.add(new Option("Rebuild here", "rebuild " + slot));
    } else {
      for (let tier = 1; tier <= 3; tier++)
        select.add(new Option("New T" + tier + " HDD", "new " + slot + " " + tier));
      for (const [id,tier] of Object.entries(raid.spares))
        select.add(new Option("T" + tier + " · " + id.slice(0,8), "insert " + slot + " " + id));
    }
    select.onchange = () => {
      if (select.value) send("raid", select.value);
      select.selectedIndex = 0;
    };
    label.append("Bay " + slot, select);
    el("raidBays").append(label);
  }
}
el("connectRaid").onclick = () => send("raid", "connect");
el("createRaid").onclick = () => send("raid", "create " + el("raidLevel").value);
el("scrubRaid").onclick = () => send("raid", "scrub");

function energy(view) {
  const percent = Math.round(view.energy / view.capacity * 100);
  el("powerMode").textContent = view.unlimited ? "Unlimited" : (view.supply ? "" : "Battery · ") + percent + "%";
  el("charge").textContent = energyFormat.format(view.energy) + " / " + energyFormat.format(view.capacity);
  el("stored").max = view.capacity;
  el("stored").value = view.energy;
  if (!energyEdited) {
    el("unlimited").checked = view.unlimited;
    el("capacity").value = view.capacity;
    el("supply").value = view.supply;
  }
}

el("energyForm").oninput = ({target}) => {
  // Browser number inputs can silently round a very small exponent to zero.
  if (target.type === "number") target.setCustomValidity(/^\d*(?:\.\d{0,6})?$/.test(target.value)
    ? "" : "Use a decimal number with up to six places and no exponent.");
  energyEdited = true;
  el("applyPower").disabled = false;
};
el("energyForm").onsubmit = async event => {
  event.preventDefault();
  const values = [el("capacity").valueAsNumber, el("supply").valueAsNumber, el("unlimited").checked];
  savingEnergy = el("energyFields").disabled = true;
  if (await send("energy", values.join(" "))) {
    energyEdited = false;
    el("applyPower").disabled = true;
    toast("Power settings applied");
  }
  savingEnergy = false;
};

const sound = el("sound");
let audio, hum, lastActivity, lastFloppy, lastExternal;
const samples = new Map();
const oscillators = new Set();
function silence() {
  for (const tone of oscillators) tone.stop();
  oscillators.clear();
}
const nextClick = {hdd:0, fdd:0};

function sample(name, volume = 0.45) {
  if (!audio || document.hidden) return;
  const player = samples.get(name) || new Audio("/sounds/" + name + ".ogg");
  samples.set(name, player);
  player.volume = volume;
  player.loop = name === "computer_running";
  player.currentTime = 0;
  player.play().catch(() => {});
  return player;
}

function motor(running) {
  if (audio && running && !document.hidden) {
    if (!hum) hum = sample("computer_running", 0.22);
  } else {
    hum?.pause();
    hum = null;
  }
}

function stopSounds() {
  silence();
  for (const player of samples.values()) player.pause();
  hum = null;
  audio?.close();
  audio = null;
}

sound.onclick = () => {
  if (audio) stopSounds();
  else {
    audio = new AudioContext();
    audio.resume();
    motor(active);
  }
  sound.setAttribute("aria-pressed", String(!!audio));
  sound.title = audio ? "Mute computer sounds" : "Enable computer sounds";
  if (active) input.focus({preventScroll:true});
};
document.addEventListener("visibilitychange", () => {
  silence();
  motor(active);
  lastActivity = null;
});

function beep(tone, start) {
  const output = audio.createGain();
  output.gain.value = 0.06;
  output.connect(audio.destination);
  for (const part of tone.pattern) {
    const oscillator = audio.createOscillator();
    oscillator.type = "square";
    oscillator.frequency.value = tone.frequency;
    oscillator.connect(output);
    oscillators.add(oscillator);
    oscillator.addEventListener("ended", () => oscillators.delete(oscillator));
    oscillator.start(start);
    start += tone.milliseconds / 1000 * (part === "." ? 1 : 2);
    oscillator.stop(start);
    start += 0.05;
  }
  return start;
}

function feedback(view, running) {
  const current = view.activity;
  el("activity").hidden = !view.openOS;
  el("status").classList.toggle("fault", view.state === "CRASHED");
  const humWasOn = !!hum;
  motor(running);
  if (lastActivity && !document.hidden) {
    for (const id of ["hdd","fdd"]) {
      if (!running || current[id] === lastActivity[id]) continue;
      const light = el(id);
      light.classList.add("active");
      clearTimeout(light.timer);
      light.timer = setTimeout(() => light.classList.remove("active"), 400);
      if (performance.now() >= nextClick[id]) {
        const variant = 1 + Math.floor(Math.random() * (id === "hdd" ? 7 : 6));
        sample((id === "hdd" ? "hdd" : "floppy") + "_access" + variant);
        nextClick[id] = performance.now() + 500;
      }
    }
    if (view.external !== lastExternal) {
      if (["installer", "data"].includes(lastExternal)) sample("floppy_eject");
      if (["installer", "data"].includes(view.external)) sample("floppy_insert");
    }
    if (view.floppy !== lastFloppy) {
      if (lastFloppy !== "empty") sample("floppy_eject");
      if (view.floppy !== "empty") sample("floppy_insert");
    }
    if (audio) {
      const count = current.sequence - lastActivity.sequence;
      if (!running && humWasOn || count > 0 || !!current.fault !== !!lastActivity.fault) silence();
      if (current.fault && !lastActivity.fault) beep(current.fault, audio.currentTime);
      if (count > 0 && running) {
        let start = audio.currentTime;
        for (const tone of current.tones.slice(-count)) start = beep(tone, start);
      }
    }
  }
  if (!running) for (const id of ["hdd","fdd"]) el(id).classList.remove("active");
  lastActivity = current;
  lastFloppy = view.floppy;
  lastExternal = view.external;
}

function render(view) {
  const running = ["SLEEPING","RUNNING"].includes(view.state);
  enable(true, running);
  feedback(view, running);
  renderRaid(view);
  energy(view);
  hardware(view);
  assembly(view);
  if (openOS && !swapping) {
    if (el("floppy").value !== view.floppy) el("floppy").value = view.floppy;
    if (el("external").value !== view.external) el("external").value = view.external;
    el("floppyHint").hidden = !running;
    el("installHint").hidden = view.floppy !== "installer" && view.external !== "installer";
  }
  const pair = view.screenTier + " " + view.gpuTier;
  if (pair !== installed) {
    installed = pair;
    el("screenTier").value = view.screenTier;
    if (el("gpuTier")) el("gpuTier").value = view.gpuTier;
  }
  preview();
  el("resolution").textContent = mode(view.width, view.height, view.depth);
  display.style.setProperty("--cols", view.width);
  el("uptime").textContent = [Math.floor(view.uptime/3600),Math.floor(view.uptime/60)%60,view.uptime%60]
    .map(part => String(part).padStart(2,"0")).join(":");
  el("status").classList.toggle("active", running);
  el("status").lastElementChild.textContent = running ? "Running" : view.state === "CRASHED" ? "Crashed" : "Off";
  el("error").hidden = !view.error;
  el("error").textContent = view.error;
  el("overlay").hidden = view.on;
  el("overlay").textContent = running ? "Screen off" : view.state === "CRASHED" ? "Computer halted" : "Powered off";
  const frame = JSON.stringify(view.rows);
  if (frame === previousFrame) return;
  previousFrame = frame;
  const rows = view.rows.map(runs => {
    const row = document.createElement("div");
    for (const run of runs) {
      const span = document.createElement("span");
      span.style.color = color(run.fg);
      span.style.backgroundColor = color(run.bg);
      span.style.width = Array.from(run.text).length + "ch";
      span.textContent = run.text;
      row.append(span);
    }
    return row;
  });
  display.replaceChildren(...rows);
}

async function poll() {
  try {
    const slot = requested;
    const view = await request("state?screen=" + slot);
    if (slot === requested) {
      selected = requested = view.selected;
      render(view);
    }
  } catch (error) {
    enable(false, false);
    silence();
    motor(false);
    lastActivity = null;
    el("error").hidden = false;
    el("error").textContent = error instanceof TypeError ? "Host unavailable. Reconnecting…" : error.message;
    el("status").classList.remove("active");
    el("status").lastElementChild.textContent = "Offline";
  }
  const interval = active && document.activeElement === input ? 50 : 100;
  setTimeout(poll, document.hidden || el("power").disabled ? 1200 : interval);
}

el("power").onclick = () => send("power", active ? "stop" : "start");
for (const id of ["floppy", "external"]) el(id).onchange = async () => {
  swapping = el("floppy").disabled = el("external").disabled = true;
  await send(id, el(id).value);
  swapping = false;
};
el("restart").onclick = () => send("power", "restart").then(() => input.focus());
for (const button of commands) button.onclick = () => {
  requested = 1;
  send("paste", button.textContent);
  input.focus({preventScroll:true});
};
document.querySelector(".glass").onclick = () => input.focus({preventScroll:true});
input.onfocus = () => el("hint").textContent = "Keyboard active";
input.onblur = () => el("hint").textContent = "Click the screen to type";
const codes = {
  Minus:12, Equal:13, Backspace:14, BracketLeft:26, BracketRight:27, Enter:28,
  Semicolon:39, Quote:40, Backquote:41, Backslash:43, Comma:51, Period:52, Slash:53,
  Space:57, NumpadEnter:156, Home:199, ArrowUp:200, PageUp:201, ArrowLeft:203,
  ArrowRight:205, End:207, ArrowDown:208, PageDown:209, Insert:210, Delete:211
};
for (const [keys,start] of [["1234567890",2],["QWERTYUIOP",16],["ASDFGHJKL",30],["ZXCVBNM",44]]) {
  Array.from(keys).forEach((char,i) => codes[/[A-Z]/.test(char) ? "Key"+char : "Digit"+char] = start+i);
}
for (const button of document.querySelectorAll(".keys button")) {
  button.onclick = () => {
    requested = 1;
    const data = "0 " + codes["Key" + button.textContent.at(-1)];
    send("down", "0 29");
    send("down", data);
    send("up", data);
    send("up", "0 29");
    input.focus({preventScroll:true});
  };
}
const modifiers = {ControlLeft:29, ControlRight:157, ShiftLeft:42, ShiftRight:54, AltLeft:56, AltRight:184, Tab:15};
const pressed = new Map();
input.onkeydown = event => {
  if (event.key === "Escape") { input.blur(); return; }
  if (event.isComposing || event.metaKey || (event.ctrlKey && event.code === "KeyV")) return;
  if (!openOS && (event.ctrlKey || event.key === "Tab")) return;
  const code = codes[event.code] || (openOS && modifiers[event.code]) || 0;
  const character = event.ctrlKey ? 0 : event.key === "Tab" ? 9 :
      event.key === "Enter" ? 13 : event.key === "Backspace" ? 8 :
      Array.from(event.key).length === 1 ? event.key.codePointAt(0) : 0;
  if (!character && !code) return;
  event.preventDefault();
  const data = character + " " + code;
  pressed.set(event.code, data);
  send("down", data);
};
input.onkeyup = event => {
  if (!pressed.has(event.code)) return;
  send("up", pressed.get(event.code));
  pressed.delete(event.code);
};
input.addEventListener("blur", () => {
  if (active) for (const data of pressed.values()) send("up", data);
  pressed.clear();
});
input.onpaste = event => {
  event.preventDefault();
  send("paste", event.clipboardData.getData("text/plain"));
};
// Virtual keyboards may send editing intentions without a corresponding hardware key.
input.onbeforeinput = event => {
  if (event.isComposing) return;
  const data = {insertLineBreak:"13 28", insertParagraph:"13 28", deleteContentBackward:"8 14"}[event.inputType];
  if (!data) return;
  event.preventDefault();
  send("down", data);
  send("up", data);
};
input.oninput = event => {
  if (event.isComposing) return;
  if (input.value) send("paste", input.value);
  input.value = "";
};
poll();
