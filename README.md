# OpenComputers Reimagined

An Architectury mod for Minecraft Java Edition 26.4.1 on Fabric and NeoForge. Minecraft and the standalone console use the same machine runtime and Lua engine.

## Try the Computer Case in Minecraft

Start with a **Tier 3 Computer Case** or a **Creative Computer Case**. Both have a floppy slot for the installer. Find the parts in the **OpenComputers** creative tab or craft the survival versions.

1. Place the case. Hold Shift while right-clicking to place a **Tier 2 Screen** on top, facing you. Keep holding Shift to attach a **Keyboard** to the side or top of the screen. You can also place the keyboard on a solid block directly in front of the screen while facing it.
2. Right-click the case to open it. This works even while holding a block. Hover over a part to highlight compatible sockets. Hover over a CPU to see its architecture (Lua 5.3). Roman numerals on empty sockets show their maximum tier. Each RAM tier covers two sizes.
3. Install a **Tier 2 CPU**, two **512 KiB** memory modules, a **Tier 2 graphics card**, an **EEPROM (Lua BIOS)**, a **1 MiB hard drive** and the **OpenOS Installer**. A wired or Tier 1 wireless card fits the second card slot.
4. Click the green power switch next to the EEPROM. Press Esc and right-click the screen or keyboard. At the `/home #` prompt, type `install` and press Enter. Wait for **Installation complete!** before turning off the computer.
5. Press Esc and reopen the case. Click the power switch to turn the computer off, remove the installer and power on again. Open the terminal and run `echo hello > note`. Power cycle the computer and run `cat note` to check persistence.

If you boot the installer while the installed HDD is out, the BIOS remembers the HDD. Put it back and power on to boot your installation again. Both disks can make sounds during discovery. Run `df /` in OpenOS to check the root filesystem. A temporary home warning indicates an installer boot.

Crouch to place blocks against cases, screens, connected keyboards and disk drives. With both hands empty, crouch and right-click a case to toggle power directly. You can change parts while it runs. Removing or replacing the CPU stops it and clears the display. Removing the last RAM module, leaving too little memory for the running programs or exceeding the component limit crashes it. On a crash, bound color screens show a blue **Unrecoverable Error** screen. Tier 1 shows white text on black. Removing the EEPROM leaves a running session intact but prevents a cold boot. Finish writes before ejecting a disk and leave the running system disk connected. The case displays any boot error near the power switch. Older empty cases need hardware to start. Tier 1 and 2 cases can boot the installer from an [external disk drive](#external-disk-drive). Mining a case drops its installed parts separately. A placed case gets a new address.

The case and terminal use the original 1.16.5 hardware sounds, textures and Unscii font ([credits](core/lua/src/main/resources/li/cil/oc/core/lua/LICENSE-OpenComputers)). Existing cases now need physical peripherals for terminal access. A case can drive multiple independent screens. Use the GPU’s `bind` method to select a screen by address. Without a keyboard the terminal is read-only. A temporarily disconnected screen keeps its contents, even across a world save. A newly placed screen starts blank. If OpenOS is waiting for input, press Enter to get a fresh prompt.

The green light on the front of the case shows power. The smaller light flashes for hard drive or floppy activity. A failed start flashes red. The speaker signals missing CPU (`-`), missing RAM (`-.`), too many components (`-..`) or other startup failures (`--`). An unpowered start is silent. Adjust **Blocks** in Minecraft's sound settings to control the hum, drives and speaker. Drive sounds are limited to one per drive type every half second at 20 ticks per second.

Try `computer.beep(880, 0.25)` or `computer.beep(".-")` at the OpenOS Lua prompt in either host. Numeric tones accept 20–2000 Hz, pause the computer for 0.05–5 seconds and default to 440 Hz for 0.1 seconds. Patterns play asynchronously and accept up to 32 dots and dashes. Reboot a computer suspended on an older runtime to load the new speaker API.

Look straight ahead when placing an upright screen. Look down to place a screen with the glass facing up, or up to place one with the glass facing down. Turn before placing to choose which way the text reads.

The lower of the screen and GPU tiers sets the maximum mode. Tier 1 supports 50 × 16 in black and white, Tier 2 supports 80 × 25 with 16 colors, and Tier 3 supports 160 × 50 with 256 colors. Cases default to unlimited power. See [Power networks](#power-networks) to use an external generator.

### Multiblock screens

Place screens of the same tier, color and orientation in a rectangle up to **8 blocks wide by 6 high**. Only equal-length edges join. A gap, a different rotation or a different dye color keeps displays separate. Use dye on a panel to change its color without consuming the dye. Default colors are light gray, yellow and cyan for tiers 1, 2 and 3.

Use the **Scrench** (three iron ingots and a Tier 2 microchip) to rotate one screen about the face you click. For a wall, click the top, bottom or a side. On a floor or ceiling, clicking the glass turns the picture. To switch an L from a horizontal pair to a vertical one, turn the outer horizontal panel away, let the vertical pair join, then turn the panel back.

The bottom-left panel as seen from the front keeps its address and picture. The other panels clear their old images. The wall counts as one screen, shares every attached keyboard and uses the same GPU resolution limits as one panel. Power use scales with the panel count and lit area. `component.screen.getAspectRatio()` returns the width and height in blocks. Removing a panel or unloading its chunk can split the wall. A redstone pulse on any panel toggles the whole screen once, even with overlapping signals.

Panels join in placement order. In an L shape, the first pair stays together until you break, recolor or rotate one of them. Completing the rectangle joins both rows or columns. The server saves the grouping and checks it against the loaded panels at the end of the tick. Computers see only the resulting screens, so loading a wall panel by panel does not temporarily use extra component slots. Only the bottom-left panel saves the picture. If the server still has the whole wall loaded, you can view it and use its keyboard from any visible panel, even when the bottom-left panel is outside your client’s view distance.

On Tier 2 and 3, right-click the glass to send a `touch` event. With a keyboard attached, right-click to open the terminal or crouch and right-click with both hands empty to touch. `component.screen.setTouchModeInverted(true)` swaps those actions. Without a keyboard, crouch and right-click with both hands empty to open the read-only terminal. Player-fired arrows can also touch the glass. Tier 3 supports fractional, zero-based coordinates with `component.screen.setPrecise(true)`. Otherwise coordinates start at one. Walking on a face-up display sends `walk` with the panel column and row from the upper left.

### Manual and field tools

Craft a book with a Tier 1 microchip and use the manual to search for a topic. The texture picker reports the clicked face's sprite in chat. Click the name to copy it into a printer program. Blocks with custom rendering may only expose a particle texture. A Creative debugger connects a diagnostic listener until you put it away. Inspect the server log for component addresses and event names.

Sneak-use an MFU on a block face, then insert it into an adapter within three blocks. It exposes the same supported vanilla drivers as the adapter and spends 20 energy per second. Unloaded or protected targets are unavailable.

Wear hover boots to step up blocks, jump higher, slow your descent and cushion landings. Sneaking disables assistance. Recharge the boots by standing beside a powered charger. Dye them in a crafting grid or wash them with a water bucket.

### Removable robot hardware

The last three slots in the assembler's upgrade row take card or upgrade containers. For Tier 1, 2 and 3 cases the maximum container tiers are 2/1/1, 3/2/1 and 3/2/2 respectively. Creative accepts 3/3/3. A disk drive can occupy a bay for removable floppy media. With no containers installed the original two card slots and floppy slot remain available. Built-in parts stay with the frame.

Switch off before changing bay contents. Remove cargo that would no longer fit before taking out an inventory upgrade. Reopen the terminal after a capacity change. Contents travel with the container when the robot is packed or disassembled.

### Recrafting and software disks

- Craft a device with an EEPROM to swap firmware. The old chip stays in the grid or returns to your inventory. Combine a programmed chip and an unused EEPROM to copy the program. Separate the copies before inserting them.
- Craft a hard drive, EEPROM or writable floppy by itself to reset it. **This removes access to the old data.** A fresh EEPROM starts with Lua BIOS. Dyeing a floppy preserves its contents.
- Craft a pair of linked cards together to make a new channel. Refresh a navigation upgrade with a filled map. Add glowstone dust or a glowstone block to a 3D print for one or four additional light levels, up to 15. Craft a print with a beacon base block to use the print in a beacon pyramid.
- Craft a floppy with the manual for OpenOS or with an interweb for OPPM. Craft any software disk alone to cycle through OpenOS, OPPM, Network, Plan9k, OpenIRC, OpenLoader, Builder, Digger, Mazer, Data Card and Generator software. Selected disks also appear in dungeon, mineshaft and stronghold library chests. The additional disks contain the original distributions. Programs that need internet access still use this port's network restrictions.

### Nanomachines

Use a dose to install a randomized set of 18 inputs. Keep a wireless modem within two blocks. From the OpenOS Lua prompt, send one command at a time and wait for the reply before continuing.

```lua
m = component.modem
m.open(104)
m.broadcast(1, "nanomachines", "setResponsePort", 104)
m.broadcast(1, "nanomachines", "setInput", 1, true)
m.broadcast(1, "nanomachines", "getActiveEffects")
m.broadcast(1, "nanomachines", "setInput", 1, false)
```

Listen for `modem_message` on the response port. Replies begin with `nanomachines` and the result type. Use `getPowerState`, `getHealth`, `getHunger`, `getAge`, `getExperience`, `getName`, `getTotalInputCount`, `getSafeActiveInputs`, `getMaxActiveInputs` and `getInput` to inspect state. Use `saveConfiguration` with a spare blank dose in your inventory to copy the layout. Each input in this version controls a single effect. Two inputs are safe from overload, three or four cause damage and a fifth is rejected. Effects can be harmful even below the overload limit. A nearby charger restores energy.

### Integrated graphics and expansion cards

A **Tier 1 APU** fits a Tier 2 CPU socket and combines a Tier 2 CPU with Tier 1 graphics. The **Tier 2 APU** combines a Tier 3 CPU with Tier 2 graphics. The **Creative APU** has Tier 3 processing and graphics. Each leaves every card slot available. The screen still sets its own maximum resolution. Robots and server blades accept APUs, relays use their CPU tier, and microcontrollers exclude them. The **Creative Component Bus** adds 1,024 components in a Tier 3 server bus slot.

Install a **Data Card** and try `=component.data.encode64("hello")` at the Lua prompt. Tier 1 supports Base64, zlib compression, CRC-32, MD5 and SHA-256. Tier 2 adds keyed digests, AES-128 CBC with a 16-byte key and IV, and `random(1..1024)`. Tier 3 adds EC key pairs, serialization, ECDH and ECDSA. Keys expose `serialize()`, `keyType()` and `isPublic()` as Lua table methods. Digests are binary strings. Input and decompressed output are limited to 1 MiB. Operations on more than 8 KiB pause for one second.

The creative **Debug Card** offers read-only `getX()`, `getY()`, `getZ()`, `getWorlds()` and `isModLoaded(id)` under `component.debug`. It has no command execution, clipboard, player controls or world editing.

### Internet card

The Tier 2 **Internet Card** starts with external access disabled. Server operators can set exact trusted origins in `config/opencomputers-local.toml` and restart. For example, to permit only HTTPS to a single host, use the following setting.

```toml
[internet]
allowedOrigins = "https://example.org"
```

Every computer with a card can access every path on allowed origins from the server. Only add services you trust, including their DNS. Separate entries with commas and omit trailing slashes. TCP requires an explicit port such as `tcp://example.org:1234`. Keep the list empty on servers that should have no outbound access.

Use `require("internet").request(url)` or `require("internet").open(host, port)` in OpenOS. HTTP redirects are returned to the guest. Connections use Lua handles, with four simultaneous connections per card. Close them when done. Connections close on removal, shutdown or unload and must be reopened after a checkpoint reload. Reboot machines suspended on an older version to load the new Lua handle and key methods.

### Analyzer

Craft an Analyzer with a redstone torch, transistor, printed circuit board and two gold nuggets. Right-click an OC block for a private report in chat. Ctrl-right-click to copy a component address, or click the highlighted UUID in chat. Cables and power blocks report energy without exposing an internal routing address.

Inspect any panel of a screen to get the whole display's dimensions and its bottom-left component address. A case reports its last error and the component count against the installed CPU's limit. While running, it also reports mounted HDD health. A RAID controller lists array status and drive health by bay. The Analyzer reads these values without opening menus or sending input.

### Power networks

To use external power, edit the server's `config/opencomputers-local.toml`. Set `unlimitedPower = false` and `energyPerTick = 0` under `[computer]`, then restart. Connect an energy source that pushes power into a case's side, back, top or bottom, or into a **Power Converter** on its OC cable network. On Fabric the mod bundles [Team Reborn Energy](https://github.com/TechReborn/Energy). On NeoForge it accepts FE through the block energy capability. Inputs accept 10 external units per OC unit and never export power. Limits apply across all faces together.

| Input | External units per tick | Local OC capacity |
| --- | ---: | ---: |
| Tier 1 case | 50 | 500 |
| Tier 2 case | 100 | 500 |
| Tier 3 case | 200 | 500 |
| Relay | 100 | 600 |
| Server rack | 800 | 3,000 plus 500 per blade |
| Power Converter | 5,000 | 1,000 |

OC cables share power along loaded component connections. A computer needs 5 OC units to start and shuts down when it cannot pay its CPU bill. The case, RAID controller and attached capacitors contribute their own reserves. A relay can recharge from its connected networks without linking them. Removing a cable leaves charge in the blocks that store it. Creative cases always run for free.

- A **Capacitor** stores 1,600 OC units plus 800 per adjacent capacitor and 400 per capacitor two blocks away along an axis. Losing neighbors preserves existing charge while the extra capacity drains.
- A **Power Distributor** balances charge across its six isolated faces, with 500 units of storage per face. Computers on different faces share power while keeping their components private.
- Use the Analyzer to check charge or run `=computer.energy(), computer.maxEnergy()` in the OpenOS Lua interpreter to see the available network reserve and capacity.

### Automation blocks

Use absolute side numbers on these wired devices. Down is 0, up is 1, north is 2, south is 3, west is 4 and east is 5. Inventory slots start at 1.

- **Waypoint** reports the space in front of its particle face to nearby navigation upgrades. Point the face with a Scrench. Use a named name tag or `component.waypoint.setLabel("dock")` to set the first 32 characters. An unnamed tag clears it.
- **Net Splitter** starts closed. Use a Scrench on each face to connect its cable. Redstone inverts all six settings. A connected computer can use `component.net_splitter.open(5)`, `close`, `getSides` and `setSides`. Closing the computer's own connection cuts off its access.
- **Carpeted Capacitor** joins ordinary capacitor banks. Two or more sheep standing on it generate 3 energy per second. A pair of ocelots adds 6. Animals can receive an occasional shock.
- **Adapter** exposes adjacent inventories, furnaces, brewing stands, note blocks, comparators, beacons and jukeboxes as components. For example, `component.note_block.trigger(13)` plays the middle pitch. Right-click with an inventory controller, tank controller or database upgrade to install it. Use an empty hand to eject it. Unsupported mod-specific drivers and remote MFU access are unavailable.
- **Transposer** moves items between adjacent containers, respecting their sided slots. It has no storage. Use `getInventorySize`, `getStackInSlot`, `getAllStacks`, `store` and `compareStackToDatabase` for inspection. The all-stacks result is a table keyed by occupied slot. Fluid inspection supports water and lava sources and cauldrons. Transfer works in whole buckets between full and empty cauldrons. Each transfer costs one energy with metering enabled.

With a barrel west of the Transposer and another east of it, run this in the OpenOS Lua prompt.

```lua
local t = require("component").transposer
print(t.transferItem(4, 5, 8, 1, 3)) -- up to eight items from west slot 1 to east slot 3
```

### Microcontrollers

Put a Microcontroller Case in the Assembler's case slot, then add a CPU, memory and an EEPROM with your own firmware. Leave the screen, keyboard and drives out. Tier 1 and 2 cases take a Tier 1 CPU, Tier 1 RAM, up to two cards and one upgrade. Tier 2 allows a second RAM module and a Tier 2 first card. Use a piston, sticky piston, sign, Geolyzer, motion sensor, Transposer or battery upgrade. Tier 2 also accepts Tier 3 upgrades including solar generators and chunk loaders. Graphics cards and databases are excluded. Creative cases support the Assembler's six upgrade slots.

Right-click the block to switch power. Right-click with a programmed EEPROM to stop it and exchange chips. Mining returns the assembled controller. The Disassembler can recover its parts. A stock disk BIOS has no boot disk here.

The front is reserved. Each other face exposes `microcontroller.start()`, `stop()`, `isRunning()`, `lastError()`, `isSideOpen(side)` and `setSideOpen(side, boolean)`. The internal computer sees its own parts. Modem packets can enter from each connected face and leave via enabled faces. Separate faces keep their component networks isolated.

### Drones and tablets

The Creative tab includes a hovering drone and a tablet with OpenOS. For survival, use the Assembler with a Drone Case or Tablet Case, a compatible processor, RAM and an EEPROM. The Disassembler returns the parts to an adjacent Assembler.

**Drones** run EEPROM code directly. They have no drive or screen. Flash an EEPROM on a computer before assembly. A tier 1 CPU, 192 or 256 KiB of memory and a programmed EEPROM are enough for this example.

```lua
local d = component.proxy(component.list("drone")())
d.setLightColor(0x00ffff)
d.setStatusText("Climbing")
d.move(0, 2, 0)
while d.getOffset() > 0.05 do computer.pullSignal(0.1) end
d.setStatusText("Hovering")
while true do computer.pullSignal() end
```

Use the drone on a clear block face to deploy it. Sneak and right-click the drone to start or stop it. Right-click to view status, battery and inventory. Each Inventory Upgrade opens four slots from the left, up to eight. The rightmost slot holds one tool. Sneak and use a Scrench to pack the drone. Cargo and tools drop separately.

- `move(dx,dy,dz)` adds to the target in world coordinates, rounded to quarter blocks. Flight takes time. Check `getOffset()` and `getVelocity()`. Obstacles can prevent arrival.
- `setAcceleration(value)` accepts 0 to 2. `getMaxVelocity()` returns 8 blocks per second per axis. The old spelling `getV1elocity()` also works.
- Use absolute sides 0–5 for down, up, north, south, west and east. The Leash Upgrade provides `leash.leash(side)` and `leash.unleash()`. A drone can lead up to eight animals.

**Tablets** have an integrated tier 2 screen and keyboard. Try a tier 2 tablet case, tier 2 APU, two 512 KiB memory sticks, EEPROM, hard drive and OpenOS disk. A CPU with a separate graphics card also works. Right-click with the tablet in your main hand to boot or reopen the terminal. Close the screen to keep it running in your inventory. Sneak and right-click to shut it down. Tier 2 and Creative tablets also open a disk slot so you can eject the installer or swap floppies. Use the Disassembler to exchange other hardware.

In OpenOS, `require("component").tablet.getYaw()` and `getPitch()` report the holder’s orientation. With a Geolyzer installed, run the following, close the terminal and use the running tablet on a block. Reopen the terminal to see the result.

```lua
local _, data = require("event").pull("tablet_use")
print(data.name, data.hardness)
```

Stand next to a powered Charger to recharge a carried tablet, or park a drone beside it. A Charger shares its 100 energy per tick across robots, drones and tablets.

### 3D Printer

Connect a computer to the bottom or a side. Open the printer and put Chamelium in the two left slots and a full ink cartridge in the middle. Take the empty cartridge from the middle and finished prints from the right. Hoppers can automate the same slots. The printer consumes material by volume and ink by surface area. Each print needs 100 powered ticks. Printed blocks can be recycled for 75% of their material cost.

```lua
local p = require("component").printer3d
p.reset()
p.setLabel("Step switch")
p.setButtonMode(true)
p.setRedstoneEmitter(15)
p.addShape(0, 0, 0, 16, 4, 16, "minecraft:stone", false, 0x88bbff)
p.addShape(0, 0, 0, 16, 2, 16, "minecraft:stone", true, 0x44dd88)
assert(p.commit(1))
print(p.status())
```

Use integer coordinates from 0 through 16, a block atlas texture name, an optional active-state flag and RGB tint. Each state accepts up to 24 boxes. Use `setCollidable(off, on)`, `setLightLevel(0..8)` and `setTooltip(text)` before committing. Resetting the design cancels future copies and lets the current one finish. Place the example and right-click it for a one-second pulse. A two-state print with no output also responds to incoming redstone. The placed block shows the model. Inventory items use a common icon.

### Connecting computers

Place cases and screens against one another or join them with **Network Cable**. Use the sides, top, bottom or back. Keep the front clear for access and keyboard input. Craft four cables by placing redstone dust in the center with an iron nugget above, below, left and right. Branches and loops work. A second path keeps a device connected if the first path breaks.

Right-click a placed cable with dye to change its color. Survival uses one dye when the color changes. Mining a cable returns its current color. All 16 colors work in the network card recipe.

**Light gray is universal.** The standard Network Cable connects to every color. Other colors connect directly only to matching cables. A light gray cable or a shared device can join two colors into one network. Keep private networks physically separate.

A keyboard serves every screen touching one of its connection faces. For example, put a keyboard on top of one screen and place another screen immediately to its left. Both screens can use that keyboard. A keyboard connects only to adjacent screens. Cables and cases cannot connect to a keyboard directly. Each screen lists its attached keyboards through `screen.getKeyboards()` and sends input through all of them.

All computers on a connected network can use its screens and receive raw keyboard events. OpenOS filters terminal input by keyboard address. **Keep private terminals on separate networks.** Cards and drives inside a case are private. Install a wired or Tier 2 wireless card in each case for [modem messages](#packet-networking) over cable. Screens and keyboards work without a card.

Hover over the CPU to check its limit. Tiers 1, 2 and 3 support **8, 12 and 16** components respectively. Creative CPUs support **1024**. Internal devices and visible peripherals count together. Each HDD, floppy and temporary filesystem costs a quarter slot. Partitions on the same drive share its cost. The total rounds down. Cables are free.

Only ticking chunks run computers. Unloading a cable breaks that path. Unloading a running case [suspends its session](#live-checkpoints) until the chunk returns. The case waits five ticks for nearby devices to reconnect before continuing. Unloaded time does not advance the computer and cables never keep chunks loaded. Turning off the case or mining it ends the session. Worlds saved without a live checkpoint boot from disk the first time.

Hard drives and writable floppies use sparse `.ocdisk` files in `<world>/opencomputers/disks/`. Each disk has a neighboring `.lock` file that stays there after shutdown. On first use the server moves older disks from `opencomputers/` into `disks/`. If both locations contain the same ID, startup stops without overwriting either copy. Back up the entire `opencomputers/` directory with the world. Disk items carry the media ID, so copying an item refers to the same disk. A writable disk can be mounted in only one case or external drive at a time. A missing or damaged disk prevents startup. The BIOS, its boot preference and any firmware changes travel on the EEPROM item. The installer is read-only and has a separate recipe that uses a disk platter to avoid consuming a writable floppy.

### Hard drive health

An OC hardware item with a saved component address shows the first 13 UUID characters followed by `...` in dark gray. Linked cards also show their paired channel separately. You can use the address prefix to identify the same disk after moving it.

HDD wear is opt-in. Set [durabilityEnabled](#configuration) to true and restart. Each successful nonempty raw or managed file read or write has an independent chance to spend one durability point. The default chances are 0.1% for reads and 0.2% for writes. With 10,000 points this averages ten million reads or five million writes. These are gameplay settings. RAID members count their own sector transfers, including parity, scrubs and rebuilds. Floppies, filesystem bookkeeping, saves and health queries do not wear disks.

In the OpenOS Lua shell, inspect a physical drive or a RAID bay with these expressions.

```lua
=component.drive.getHealth()
=component.drive.getSmart()
=component.raid.getSmart(1)
```

`getHealth()` returns a percentage. The SMART table contains `enabled`, `reads`, `writes`, `durability`, `maxDurability`, `health` and `failed`. For multiple drives use `component.proxy(component.get("ADDRESS_PREFIX", "drive"))` in place of `component.drive`. Use the controller to query member disks of a logical RAID drive.

The last successful transfer completes. At zero, further data access fails, including through open files. Diagnostics remain available. Replace failed RAID members and rebuild while sufficient redundancy remains. Disabling wear freezes the counters and durability. It cannot restore a failed disk. Changes to starting durability apply to disks without tracked accesses.

Tracked images store the counters and durability in a 36-byte header inside the same `.ocdisk`. This can add 36 bytes beyond the guest capacity for a full disk. Back up your saves before enabling wear. Older builds cannot open tracked disks.

### Server racks

A **Server Rack** has four bays. Each takes a server blade, a rack-mounted disk drive or a terminal server. Right-click a server item in your main hand to fit hardware. Right-click the rack to insert the blade, choose its connection and turn it on. **Edit** opens its board. You can also click an installed blade on the rack front. Use the rim or another face to reopen the rack controls.

| Server | CPU and RAM tier | RAM slots | HDD slots | Card tiers | Component buses |
| --- | --- | --- | --- | --- | --- |
| Tier 1 | 2 | 2 | 2 | 2, 2 | 1 up to tier 2 |
| Tier 2 | 3 | 3 | 3 | 3, 2, 2 | 2 up to tier 3 |
| Tier 3 | 3 | 4 | 4 | 3, 3, 2, 2 | 3 up to tier 3 |
| Creative | Creative CPU, tier 3 RAM | 4 | 4 | 3, 3, 3, 3 | 3 up to tier 3 |

Each server takes one EEPROM. A component bus adds 8, 12 or 16 to the CPU's component limit. Buses leave CPU speed unchanged.

For a self-contained OpenOS setup, put these three items on the same bus. The default **Back** works without cables.

1. Fit a server blade with a CPU, RAM, graphics card, EEPROM and HDD.
2. Add a **Rack-Mounted Disk Drive**. Click **Edit** or the drive on the rack front and insert an OpenOS disk. Crouch-click with an empty hand to eject, or with a floppy to swap. The drive keeps its disk when moved. Blades have no internal floppy slot.
3. Add a **Terminal Server**. Right-click its panel with a **Remote Terminal** in your main hand to pair, then turn on the blade. Use the handheld in the air and keep holding it. Follow the same installation steps as a computer case.

The terminal server provides a tier 3 screen and a keyboard. Resolution also depends on the blade’s graphics card. Four remotes can share the console. Pairing a fifth replaces the oldest pairing. Pairings travel with the terminal server. You must be in the same dimension, less than 400 blocks away, with the rack loaded. A remote never loads chunks. The remote recipe uses a daylight detector in place of the original solar upgrade.

External drives, screens and keyboards also work. For example, select **Top** for a blade and cable those peripherals to the top face. Keep other displays on separate buses if you want OpenOS to use the remote screen automatically.

- The middle button cycles through back, top, bottom, left, right and isolated. Directions are relative to someone facing the rack. Bays default to the back. Choose distinct sides for independent consoles, or the same side to share peripherals. External cables can also join networks.
- The rack balances power across all sides and blades even when a blade is isolated. Connect generators to any face except the front. Turn on **Relay** to forward packets between the five buses without sharing components. The switch defaults to off. Like a basic relay it queues 20 packets, forwards one every five ticks and saves pending traffic across reloads. Switching it off discards queued packets.
- **Card ports** selects an additional packet-only connection for each of the first three wired or tier 2 wireless cards on a blade, in socket order. Click a port to cycle its bus. **Off** leaves only the normal connection. These ports work with the relay off, including for wake messages. Click **Bay controls** to return.
- Turn a blade off before taking it out. Its address, installed parts and disk identities travel with it. Breaking a rack shuts down the servers and drops the loaded blades. Saving and reloading the world resumes running servers in their original bays.

### RAID controller

Connect a **RAID Controller** to a case or cable on any face except the front. Right-click it to load up to six HDDs. The slots run from 1 to 6, left to right. In the standalone OpenOS console, expand **Hardware → RAID controller**, connect it and select a disk for each bay. Ejected disks stay in the selector.

Choose a layout and press **Create**, or use `raid create 6 1 2 3 4` to use only bays 1 through 4. Creation checks every selected disk for existing data. It requires blank media. Each disk reserves its first 512-byte sector for membership and recovery information. In the table, N is the member count and S is the smallest remaining member capacity.

| Layout | Members | Usable bytes | Missing members tolerated |
| --- | --- | --- | --- |
| JBOD | 2–6 | Sum of remaining capacities | None |
| RAID 0 | 2–6 | N × S | None |
| RAID 1 | 2–6 | S | All but one |
| RAID 5 | 3–6 | (N − 1) × S | Any one |
| RAID 6 | 4–6 | (N − 2) × S | Any two |
| RAID 10 | 4 or 6 | N × S / 2 | One per mirror pair |

RAID 10 pairs consecutive members in creation order. Moving disks between bays preserves that order. Each member keeps its own `<world>/opencomputers/disks/<uuid>.ocdisk` or standalone `disks/<uuid>.ocdisk`. There is no separate data image for the array. Keep any pending files and `.raid-commit` records with the images during recovery. Avoid writing to individual members in ordinary drives, or operating two separated halves of a mirror. Keep a backup.

1. Run `raid status` to see health, member positions and the logical drive address. Use `--controller=PREFIX` if more than one controller is connected.
2. Substitute the drive prefix in `mkfs 0 data --drive=PREFIX` and run `mount data /data`. The same logical drive works with `fdisk` and `install`. Existing OpenOS installations need the new `/bin/raid.lua` from the updated installer.
3. To replace a missing member, insert a blank HDD at least as large as S plus one sector. Select its bay and press **Rebuild**, or run `raid rebuild 3` for bay 3. An optional second number selects the missing member. Rebuild one disk at a time. An old member that missed writes needs rebuilding too.
4. Check progress with `raid status`. Reads and writes continue while enough members are available. Background work consumes power and pauses when the controller stops ticking. **Check** or `raid scrub` verifies mirrors or parity and reports inconsistent stripes without guessing which copy is correct.

The core supplies the `raid` callbacks `getDisks`, `getLevel`, `getCapacity`, `getDrive`, `getStatus`, `getRebuildProgress` (0–1 while working), `getErrors`, `create(level[, bays])`, `rebuild(bay[, member])` and `scrub()`. The array exposes the normal `drive` and `storage` components while accessible. Throughput uses the HDD tier, data width and parity costs. Rebuilds use a per-tick write budget.

### Relay

Connect different cable networks to different faces of a **Relay**. Modem messages cross the relay. Screens, keyboards, drives and other components stay on their own side. Avoid a cable bypass between networks you want to keep separate. Each connected network sees one `relay` component even when it touches several faces.

Right-click to check the queue and install upgrades. A stock relay can hold 20 packets and forwards one every five ticks. The side lights flash on forwarding.

| Slot | Effect |
| --- | --- |
| CPU | Tier 1, 2 or 3 reduces the cycle to 4, 2 or 1 ticks respectively |
| RAM | Modules 1–6 add 1–6 packets per cycle |
| HDD | Each tier adds 10 queue entries. The disk contents stay untouched |
| Card | Install one wireless card for radio coverage or a linked card to bridge two distant networks |

A full queue drops new arrivals. Removing a disk leaves existing work queued. Each packet can cross five relays. Each receiver tracks its 256 most recent transmission IDs to suppress duplicate paths. A relay saves pending packets, remaining delay, charge and settings with its chunk. Nothing keeps chunks loaded.

Use `component.relay.setStrength(n)` to adjust radio range and `setRepeater(false)` to disable radio-to-radio retransmission. The relay still bridges between cables and radio. Read the current settings with `getStrength()` and `isRepeater()`. Finite relays have a 600-unit reserve and can charge from external power, OC networks or the configured energy supply. A depleted relay continues forwarding wired traffic.

### Linked cards

Craft a pair using two eyes of ender, two wired cards, an Interweb and two Tier 3 microchips. Split the stack. Each craft creates a new channel, shown in abbreviated form in the tooltip. Cards obtained directly from Creative share the default channel. Copying a card also copies its channel.

For a direct connection, install one card in each computer's Tier 3 slot. In a Tier 3 case move the GPU to a Tier 2 slot first. In the receiver's OpenOS Lua prompt enter `=require("event").pull("modem_message")`. On the sender enter `component.tunnel.send("hello")`. The event uses port and distance zero. The cards also provide `getChannel()`, `maxPacketSize()` and the [modem wake functions](#packet-networking).

Alternatively, install the pair in two relays to bridge wired modems with their original ports and addresses intact. Both endpoints must be loaded on the same server. They can be in different dimensions. Each linked send costs 100 energy plus one unit per 32 payload bytes.

### Redstone

Install a **Redstone Card** to control the case faces, or connect **Redstone I/O** by cable to operate a remote block. The card uses case-relative sides. The block uses world directions. Try `redstone front 15` in OpenOS with the card installed, then `redstone front 0` to turn it off.

The Minecraft OpenOS installer includes the `redstone` command, its `rs` alias and `man redstone`. The standalone installer omits these tools. Existing installations keep their files.

From Lua, use `component.redstone.getInput(side)`, `getOutput(side)` or `getComparatorInput(side)`. Omitting the side for input or output returns a table indexed from 0 to 5. Use `setOutput(side, level)` or `setOutput({[1]=15, [3]=6})` for multiple faces. Levels run from 0 to 15. A change delays the caller by two ticks. Removing the last card or turning the case off clears case outputs.

Input changes emit `redstone_changed` with the component address, side, old level and new level. Use `setWakeThreshold(8)` to boot on a rising crossing of 8, zero to disable, and `getWakeThreshold()` to check the setting. A card wakes its own case. An I/O block wakes cases on its connected component network. Wake thresholds apply to vanilla analog signals.

A **Tier 2 Redstone Card** also talks directly to other powered Tier 2 cards in the same dimension. On two adjacent cases, use `setBundledOutput(side, color, level)` on one and `getBundledInput(side, color)` on the touching face of the other. Channel numbers run from 0 to 15 and levels from 0 to 255. You can set multiple channels with a table or multiple sides with a table of channel tables. Bundled change events include the color after the new level.

For wireless signals set the same `setWirelessFrequency(number)` on both cards, call `setWirelessOutput(true)` on one and read `getWirelessInput()` on the other. Frequencies are shared. Retuning stops transmission. Wireless events use the side `"wireless"`. Third-party wire and radio mods are not required or integrated.

### External disk drive

Place a **Disk Drive** beside a case or connect it with Network Cable. Any face of the drive can connect. Right-click to open its single slot. Sneak and right-click with a floppy to insert or swap it, or with both hands empty to eject it out the front. A comparator reads 15 with a disk inserted and 0 otherwise.

To install OpenOS on a Tier 1 or 2 case, fit compatible parts and a blank hard drive, insert the OpenOS installer in the external drive and power on. Run `install`, wait for completion, then power off before ejecting the installer. Restart to boot the hard drive.

**Every computer on the network can access and eject the disk.** Use a separate network for private files. In Lua, `component.disk_drive.isEmpty()` checks the drive, `media()` returns the inserted filesystem address and `eject()` accepts an optional velocity from 0 to 1. Disconnecting one computer closes only its files. Ejecting the disk closes them for everyone.

### Crafting

The [recipes](common/src/main/resources/data/opencomputers/recipe) use the supplied OpenComputers 1.16.5 patterns and yields. Picking up key ingredients unlocks recipes in the recipe book. For a first computer, combine a clay block, a gold ingot and green dye to get eight raw circuit boards. Smelt one into a printed circuit board. Use a transistor to craft Tier 1 microchips, then assemble the case in a crafting table.

| Left | Center | Right |
| --- | --- | --- |
| Iron ingot | Tier 1 microchip | Iron ingot |
| Iron bars | Chest | Iron bars |
| Iron ingot | Printed circuit board | Iron ingot |

The **OpenComputers** tab includes all 30 crafting materials. Grog and Chamelium currently serve as ingredients only. Nine Chamelium make a black block. Dye a block any of the 16 colors, split it back into nine Chamelium, or use four blocks with five ender pearls to make Artificial End Stone.

The original recipe set skips the intermediate Circuit Board. It remains available in creative mode along with the creative-tier shells. Both survival tiers of microcontroller, tablet and drone cases are craftable.

## Run a standalone computer

Use JDK 25 or newer. On Windows, use `gradlew.bat`.

Use the speaker button below the display to enable sound for this tab. The console starts muted. In OpenOS mode the **HDD** and **FDD** indicators show hard drive and floppy activity even when muted.

### Computer case

Open **Hardware → Computer case**. Select parts and choose **Apply parts**. Power off before changing the case tier. Live part changes follow the same rules as in Minecraft. Both consoles default to a Tier 3 case, a Tier 2 CPU, two 512 KiB modules, a Tier 2 graphics card, one wired card and EEPROM A. Older profiles keep their display tiers, disks, firmware and component addresses. Back up the complete save directory before upgrading if you might return to an older build.

| Case | CPU limit | Maximum per RAM socket | Card tier limits | HDD tier limits | Floppy |
| --- | --- | --- | --- | --- | --- |
| 1 | 1 | 256 KiB | 1, 1 | 1 | No |
| 2 | 2 | 512 KiB | 2, 1 | 2, 1 | No |
| 3 | 3 | 1024 KiB | 3, 2, 2 | 3, 2 | Yes |
| Creative | Creative | 1024 KiB | 3, 3, 3 | 3, 3 | Yes |

The standalone console normally reserves the first slot for graphics. Selecting a linked card moves the GPU to the second slot. A Tier 3 case then requires a Tier 1 or Tier 2 GPU. Both EEPROMs start with the disk BIOS. Each keeps its own address, firmware, boot data, label and write lock. You can save an incomplete assembly. Booting requires a CPU, memory, an EEPROM and, for these consoles, a GPU. The basic Lua console keeps its built-in system disk.

OpenOS has three physical drives to choose from. A, B and C are Tier 1, 2 and 3 with 1, 2 and 4 MiB respectively. Each disk can occupy one compatible bay. Removing a disk keeps its file and moving it between bays preserves its address and partitions. Eject the internal floppy before switching to a case without a floppy slot. In **Hardware → External drive**, choose an empty drive, the OpenOS installer or a data floppy. The external drive works on every case tier and can be used alongside the internal slot.

### Two standalone computers

Run two OpenOS machines 12 blocks apart with a clear radio path.

```sh
./gradlew -p standalone run --args="--openos --peer=12 radio-demo" --console=plain
```

Open both private links in separate tabs. The second machine saves under `peer/` in the first machine's directory. In each tab, select **Hardware → Computer case → Network → Wireless T1** and choose **Apply parts**. To test cables instead, use `--peer=wire` and the default wired cards. Omit `--peer` for one machine.

Use `--peer=relay` with the stock wired cards to place a relay between the consoles. Its queue and settings save to `peer/relay.bin` on normal shutdown. You can also select **Linked card** in both tabs to try [direct tunnels](#linked-cards) at any distance.

Enter `lua` at each OpenOS shell. On the receiver, run these two lines and leave it waiting.

```lua
component.modem.open(42)
=require("event").pull("modem_message")
```

On the sender, run `component.modem.broadcast(42, "hello")`. The receiver should print the event, both card addresses, port 42, distance 12 (zero over cable) and `hello`.

### Power supply

Both consoles start with **Unlimited power** and a full 500-unit reserve. Open **Hardware → Power supply**, clear **Unlimited power** and choose **Apply power** to enable metering. Leave **Supply per tick** at 1 for normal use or set it to 0 to run on battery. Capacity must be positive. Both settings accept up to six decimal places and a maximum of 1,000,000.

The reserve charges even while the computer is off. Increasing capacity or switching modes keeps the existing charge. Reducing capacity discards any excess. If the CPU runs out, wait for the reserve to recharge and select **Power on**. Starting a computer requires 5 units in reserve. Recording a new boot disk also needs 50 units.

At the OpenOS Lua prompt, enter `=computer.energy(), computer.maxEnergy()`. Unlimited power reports `math.huge` for available energy and leaves the stored balance unchanged. Settings and charge survive host restarts. Older saves start in unlimited mode. Reboot a resumed old session to pick up the new Lua functions. Existing installations keep their own OpenOS files.

### OpenOS 1.8.10

```sh
./gradlew -p standalone run --args="--openos" --console=plain
```

Open the private link printed by the host and wait for the `/home #` prompt on Screen 1. New computers start with the read-only **OpenOS installer** in the floppy drive and a blank 1 MiB HDD. **Files in the installer’s `/home` disappear on reboot.** Install first if you want to keep your work.

1. Run `install`. It checks the entire HDD for data, creates one partition, formats it and copies OpenOS. Allow about a minute at 20 ticks per second.
2. Wait for **Installation complete!** Then run `reboot`. The EEPROM now selects the HDD, even with the installer inserted.
3. To remove the installer, power off, choose **Hardware → Floppy disk → Empty drive**, and power on. Select **Data floppy** there to use a separate writable disk. Run `mount Floppy /data` and write files under `/data`.

With two drives installed, run `fdisk drives` and match the address to the drive in **Hardware**. Supply a unique address prefix to the bundled tools, for example `fdisk --drive=abcd`, `mkfs 1 data --drive=abcd` or `install --drive=abcd`, substituting the prefix for the intended disk. A missing or ambiguous selection stops the operation. The updated OpenOS installer also discovers native partitions when you attach a drive while running. Existing OpenOS installations keep their old tools and boot scripts. Boot the updated installer for multi-drive operations on those computers.

For an existing partition table, run `fdisk` and then `install 2` to use partition 2, for example. `install 0` targets a whole unpartitioned drive. An explicit target must be blank or contain an empty OCF1 filesystem. The installer copies the root filesystem and excludes other mounts, including temporary files. It publishes `/init.lua` last to avoid booting a partial copy. See `man install` for other modes.

Existing saves keep their original system disk. To try the installer there, power off and insert **OpenOS installer**. This selects the floppy for boot and updates the previous stock BIOS if needed. Custom firmware is left alone. A locked legacy BIOS cannot be upgraded. You can also launch a new computer with `--args="--openos other-directory"`.

Try these commands, pressing Enter after each.

```sh
ls /bin
components
df
echo hello > note
cat note
lua
```

At `lua>`, try `6*7`. Press **Ctrl+D** or enter `exit` or `exit()` to return to the shell. Use `clear` or `clear()` to erase the display and keep your variables. The commands are part of the bundled OpenOS interpreter. Older installations can use **Ctrl+D** and `term.clear()`. To write a program, run `edit hello.lua`, type `print("Hello!")`, save with **Ctrl+S**, close with **Ctrl+W**, then run `lua hello.lua`. The shortcut buttons work even when the browser reserves those keys. Tab completes commands and Esc releases the keyboard. Pasted lines are joined with spaces so you can review them before pressing Enter.

The installer contains [OpenOS](core/lua/src/main/openos) from the supplied OpenComputers 1.16.5 distribution ([license](core/lua/src/main/resources/li/cil/oc/core/lua/LICENSE-OpenComputers)). It includes the original shell, programs, libraries and manuals.

The standalone host keeps machine state in `standalone/run/openos/computer.bin`, drives A, B and C in `drive.ocdisk`, `drive-2.ocdisk` and `drive-3.ocdisk` and two writable 512 KiB floppies in `floppy.ocdisk` (internal) and `external.ocdisk` (external). It creates each floppy on first insertion. Eject the floppy before moving its file between stopped hosts. All writable media are memory-mapped. Drive A reports 1 MiB to the guest. Its host file starts at 268 bytes and grows by 512 bytes per nonzero sector, even for writes at the end of the drive. With wear disabled on a new disk the file never exceeds 1 MiB. Clearing sectors to zero reclaims their space at the next save. The host filesystem may round these sizes up to its allocation unit. The 256 KiB drive at `/tmp` survives a live resume and resets on a fresh boot. OpenOS and the basic console reject each other's saves.

OpenOS runs on the installed virtual devices. The standalone host has no Minecraft redstone world, internet card or user management. The clock uses UTC, modification times are unknown, and each code point occupies one cell. The standalone machine boots with a tier-two CPU, 1 MiB of guest RAM and a tier-one HDD. See [machine limits](#machine-limits) for accounting and timing. Only run trusted programs.

### Using the blank hard drive

For a data-only HDD, run these commands from the installer on a fresh computer before installing anything. They create a 256 KiB partition, format it, and write a file. The remaining sectors stay free.

```sh
fdisk
fdisk init
fdisk add 512
mkfs 1 data
mount data /data
echo hello > /data/note
cat /data/note
```

- `fdisk add COUNT [START]` uses **sectors**, each 512 bytes. Sector 1 holds the optional [OCPT table](core/lua/src/main/openos/lib/partition.lua) with eight independent slots. Omit the start to use the first suitable gap. For a single volume without a table, run `mkfs 0 data` on a blank disk instead.
- `mkfs` formats and attaches a filesystem. OpenOS discovers OCF1 volumes again at boot. Run `mount` to see their paths or repeat `mount data /data` for the custom path. `fdisk unmount 1` releases a non-root volume after all files are closed. Use `fdisk mount 1` to reattach it.
- **`mkfs 1 -f` erases the selected range.** Without force, formatting requires all bytes to be zero. `fdisk delete 1 --force` removes only the table entry. It leaves the data in place.
- Stop the host and back up the entire save directory together. The checkpoint records the disk checksum, active mounts and open handles. The host recovers interrupted replacements using a temporary pending file and refuses to pair a saved machine with a missing or mismatched drive. Checksums detect accidental damage only.
- On the first upgrade of a pre-drive save, the host adds the four disk tools as a group if there is room and none of their paths are in use. Reboot the guest after restoring a pre-drive live session for full discovery. Use a fresh save to try the tools if the old system disk is full or customized.

### Basic Lua console

The original console still uses its own save and accepts Lua expressions immediately.

```sh
./gradlew -p standalone run --console=plain
```

### Shared controls

In either mode, open the full link printed by the host, including the part after `#`. The server listens only on `127.0.0.1` and generates a new private link each launch. Anyone with access to that link on this computer can control the same machine. **Run trusted Lua only.** Guest memory and instruction limits cannot isolate untrusted code from the host JVM. Closing a tab leaves the host running. Stop it with Ctrl+C in the terminal.

Use **Add screen** to attach up to eight screens in total. Click a numbered button to switch views. Each browser tab chooses its own view. All views share one computer, keyboard and GPU. Switching views leaves the GPU binding and running program alone. **Remove screen** disconnects the selected extra screen and discards its contents. The remaining screens keep their numbers.

### Lua console examples

The bundled console runs on **Screen 1**. After adding Screen 2, run this line on Screen 1, then switch to Screen 2 to see the result.

```lua
gpu.bind(screenAddress(2)); gpu.set(1, 1, "Hello from Screen 2")
```

The console returns the GPU to Screen 1 after each command. Use `gpu.bind(screenAddress(2), false)` to keep a compatible display mode when switching back to Screen 2. Custom programs can use `component.list("screen", true)` and each screen's standalone `getIndex()` method to match addresses to buttons.

### Display hardware

Under **Hardware**, set the selected screen's tier and the shared graphics card's tier independently. The lower tier sets the resolution and color limit. Both default to Tier 2. **Apply and restart** keeps the disk and EEPROM but closes running programs. Changing hardware while powered off leaves the computer off. The selections persist across launches.

| Tier | Default full resolution | Color depth | GPU video RAM (cells) |
| --- | --- | --- | ---: |
| 1 | 50 × 16 | 1 bit, black and white | 800 |
| 2 | 80 × 25 | 4 bits, 16 editable colors | 4,000 |
| 3 | 160 × 50 | 8 bits, 240 fixed and 16 editable colors | 24,000 |

In the basic console, try this single line to draw a frame off-screen and copy it to the top left. In OpenOS, use `local gpu = require("component").gpu` before the example in the same Lua chunk.

```lua
local id = assert(gpu.allocateBuffer(12, 1)); local old = gpu.setActiveBuffer(id); gpu.set(1, 1, "Hello, VRAM!"); gpu.bitblt(); gpu.setActiveBuffer(old); gpu.freeBuffer(id)
```

In the basic Lua console, try `gpu.maxResolution()`, `gpu.maxDepth()` and `gpu.getDepth()` at the prompt. The next save upgrades older images to the new format. Back up the image first if you need to use it with an older host. Only the unedited stock console gets updated, and only if the disk has room. For custom programs, use zero for black on Tier 1. Every nonzero RGB value displays as white.

The bundled BIOS loads [the Lua console](standalone/src/main/resources/init.lua) from a 1 MiB virtual disk. Click the screen, type `6 * 7` and press Enter. The result should be `42`. Use ↑ and ↓ for history and Esc to release focus. Quick commands insert text at the prompt. Pasted lines are joined with spaces and wait for Enter. Each paste is limited to 4096 UTF-8 bytes.

- Try `help`, `devices`, `ls`, `clear`, `reboot` and `shutdown`. The console also evaluates single-line Lua expressions and statements. It provides `gpu` and `disk` proxies. Use **Restart** to interrupt a busy program.
- To test persistence, run `local f = assert(disk.open("note","w")); disk.write(f,"hello"); disk.close(f)`. Power off and back on, then run `local f = assert(disk.open("note")); print(disk.read(f,99)); disk.close(f)`.
- Gradle uses `standalone/run/computer.bin`. The host checkpoints the virtual disk, EEPROM and machine identity every 100 ticks, on power off and on normal exit. The host also saves live sessions. See [live checkpoints](#live-checkpoints). Use `--args="other-run"` to launch a separate save. Back up the image before editing `/init.lua` or flashing the EEPROM. A damaged image or a locked save prevents startup.
- To distribute the host, run `./gradlew -p standalone installDist`. Start `standalone/build/install/opencomputers-standalone/bin/opencomputers-standalone` (or its `.bat` launcher) with an optional data directory. The launcher defaults to `run/` under the current working directory.

Run `./gradlew -p standalone test` to test the host and core independently of Minecraft. The optional browser test uses Node.js with Playwright and its Chromium browser installed. After `installDist`, run `node standalone/src/test/browser/console.cjs`. It uses temporary storage and checks mobile editing, keyboard events, command entry, power controls, independent screen views across tabs, a cold start, the OpenOS shell and editor, installation, floppy ejection and booting from the HDD.

## Development

Use a JDK 25 or newer and open this directory as a Gradle project. The wrapper compiles for Java 25. On Windows, use `gradlew.bat` in place of `./gradlew`.

```sh
./gradlew build
./gradlew -p core test
./gradlew :common:test
./gradlew :fabric:runGameTest
./gradlew :fabric:runClientGameTest
./gradlew :fabric:runClient
./gradlew :neoforge:runClient
```

The Fabric GameTest task runs the shared case in a temporary test world under `fabric/build/gametest/`. It checks registration, the creative tab, crafting and smelting, recipe unlocks, interaction, Lua boot, persistence and removal. Results are in `fabric/build/gametest.xml`. The client test opens the inventory, starts OpenOS, edits a command with the arrow keys and checks the terminal and in-world output. It saves screenshots in `fabric/build/client-gametest/screenshots/`. To check NeoForge manually, follow the same assembly steps and verify the prompt, `install` progress and saved file after reboot.

For a dedicated development server, use `:fabric:runServer` or `:neoforge:runServer`. Each loader has its own `run/` directory. On startup, look for `Initializing OpenComputers Reimagined` in the log.

Before starting a development server, set `server-ip=127.0.0.1` in the loader’s `run/server.properties` (create the file if needed). NeoForge development servers can run in offline mode. Fabric requires you to review the Minecraft EULA before the first full server start.

## Project layout

- `core/` is a pure Java library for reusable computer behavior. Run `./gradlew -p core build` to compile and test it without loading Minecraft tooling. The full project build also runs its tests.
- `standalone/` hosts the core and Lua engine in a local browser console. It is built separately from the loader jars.
- `common/` contains the Minecraft integration shared by both loaders. Start in [OpenComputers.init()](common/src/main/java/li/cil/oc/OpenComputers.java). Put shared Minecraft assets and data under `common/src/main/resources/`.
- `fabric/` and `neoforge/` contain loader entry points and mod metadata. Each loader jar includes the core library and transformed common code.
- [gradle.properties](gradle.properties) pins the Minecraft, loader, API and mod versions.

### Finding Minecraft code

Shared code follows Minecraft’s package layout under [`li.cil.oc`](common/src/main/java/li/cil/oc/). Start with the registry for the feature you want to change.

| Feature | Registration and related code |
| --- | --- |
| Blocks | [OCBlocks](common/src/main/java/li/cil/oc/world/level/block/OCBlocks.java) and block behavior in `world.level.block` |
| Block entities | [OCBlockEntityTypes](common/src/main/java/li/cil/oc/world/level/block/entity/OCBlockEntityTypes.java) and [level events and workers](common/src/main/java/li/cil/oc/world/level/block/entity/LevelComputers.java) in `world.level.block.entity` |
| Items and creative tabs | [OCItems](common/src/main/java/li/cil/oc/world/item/OCItems.java) and [OCCreativeModeTabs](common/src/main/java/li/cil/oc/world/item/OCCreativeModeTabs.java) in `world.item` |
| Custom recipes | [OCRecipeSerializers](common/src/main/java/li/cil/oc/world/item/crafting/OCRecipeSerializers.java) in `world.item.crafting` |
| Menus | [OCMenuTypes](common/src/main/java/li/cil/oc/world/inventory/OCMenuTypes.java) in `world.inventory` |
| Client | [OpenComputersClient](common/src/main/java/li/cil/oc/client/OpenComputersClient.java), [screens](common/src/main/java/li/cil/oc/client/gui/screens/inventory/), [renderers](common/src/main/java/li/cil/oc/client/renderer/blockentity/) and [sounds](common/src/main/java/li/cil/oc/client/resources/sounds/) |
| Network payloads | [CaseFrame and CaseSignal](common/src/main/java/li/cil/oc/network/protocol/common/custom/) |

## Runtime

[ComputerRuntime](core/src/main/java/li/cil/oc/core/runtime/ComputerRuntime.java) holds the configuration, available hardware and ordered architecture factories for one environment. Build it once per host or world. The host supplies a [RuntimeHost](core/src/main/java/li/cil/oc/core/runtime/RuntimeHost.java) for world time in ticks and snapshot storage.

This example assumes a host, a component registry, a stable computer UUID and a signal receiver. The small test engine sends the current tick and asks to shut down.

```java
var runtime = ComputerRuntime.builder(host)
        .config(ComputerConfig.DEFAULT)
        .components(registry)
        .architecture("clock", context -> () -> {
            context.signal("tick", context.worldTime());
            return new ExecutionResult.Shutdown(false);
        })
        .build();

try (var engine = runtime.openArchitecture("clock", computerId, caller)) {
    ExecutionResult request = engine.resume();
}
```

- Registration is local to the runtime. Each factory must open a fresh engine. The machine owns that engine and closes it on shutdown. Only trusted host code should register factories.
- A resume step can request sleep, shutdown, reboot or a deferred host call. Run a host call once on the host thread before resuming. A managed machine handles these requests automatically.
- Engines can explicitly load and save opaque bytes through their context. Use a separate storage namespace for each world, keyed by computer UUID and architecture name. Keep those names stable across upgrades. The host must replace snapshots atomically and report I/O errors. The runtime copies buffers in both directions.

See [ComputerRuntimeTest](core/src/test/java/li/cil/oc/core/runtime/ComputerRuntimeTest.java) for a working in-memory host, engine isolation, component calls and recovery after failed writes.

## Managed machines

Use `try (var machine = runtime.createMachine("clock", computerId))` for a computer with its own network node and signal queue. Connect devices to `machine.node()`, call `start()` and drive `tick()` once per host tick. The machine owns its node. Call `close()` to release the address. Only `signal(name, ...)` is safe from other threads. Engines must bound each resume step and request shutdown through their return value.

- In synchronous mode each simulation tick completes a pending host call and grants up to 50 ms of virtual CPU time. A device pause delays that slice. Sleeping counts host ticks independently of world time. Queued events wake the engine early. Lua can process multiple queued events in the same slice, sharing the remaining CPU and component budgets. A stopped or full machine rejects new events. Poll with `context.pollSignal()` until it returns null. Supported values are nil, booleans, primitive numbers, strings, binary strings and flat tables of non-null scalars.
- Use `context.components()` to find already connected devices. Later changes enqueue signals. `context.tryInvoke(address, method, ...)` charges direct calls against one shared budget per tick. On a null result, suspend the guest and return an `ExecutionResult.HostCall` that repeats the request once and stores the result for the next resume. The core rechecks visibility before a deferred operation. If the device already completed the operation and requested a wait, the core delivers its result to the suspended engine once, without invoking the device again. A host call must never run guest code.
- A reboot creates a new engine and clears pending work. On failure check `lastError()`, repair the cause and call `start()` again. The low-level `openArchitecture` API above leaves lifecycle, signals and device access to its caller.

### Asynchronous execution

Minecraft and the web console run guest code between ticks. To enable this, call `machine.runAsync(workers, owner, onUpdate)`. Use a FIFO worker pool for guest code and direct device callbacks. The owner executor must post completions back to the host thread, which applies the result and calls `onUpdate`. Leave this mode off for deterministic stepping. Shared devices must synchronize direct callbacks across workers. Code that needs the Minecraft world must use a deferred host call.

- Input can wake a sleeping computer immediately. After queuing signals, call `machine.wake()` on the owner thread. A wake uses the remaining CPU and direct call budgets. It cannot advance time, release a device pause or run another slice concurrently.
- Each machine earns CPU time from the monotonic host clock. It can hold up to 50 ms of credit and spends it in whole millisecond batches, carrying fractions forward. The core checks for more work after 12 ms on a zero-tick yield or exhausted slice. Each machine has at most one job in the pool and rejoins at the back of the queue. Minecraft suspends scheduling while paused, frozen or outside ticking chunks.
- Every simulation tick advances uptime and device delays and renews the direct-call budget even while the worker is busy. CPU energy stays on the simulation clock. If a display bill falls due during a slice, the owner settles it against the returned frame before resuming the guest.
- A separate watchdog allows five real seconds per worker invocation, measured from the start of execution. On timeout it interrupts the worker and requests suspension through the instruction hooks. If native Lua stops returning, the machine rejects further calls and releases the shared worker. Checkpointing and shutdown also bound their waits for Lua. Only the Lua thread disposes of its VM, after the native call returns. A permanently stuck call can retain a daemon thread, CPU time and memory until JVM exit. In-process execution cannot forcibly terminate native code.
- Call `machine.awaitExecution()` before reading or mutating private devices or saving a complete machine. This waits for outstanding work and applies its result once. For a nonblocking check, skip the operation while `machine.executing()` is true. Snapshot, stop and close also wait for the worker.

### Energy accounting

Every managed machine owns an [EnergyBuffer](core/src/main/java/li/cil/oc/core/runtime/EnergyBuffer.java). To start with a finite reserve, call `machine.power().configure(500, 500, false)` once before boot. On the host thread, call `machine.power().charge(offered)` before each tick, including while stopped. It returns the amount accepted. Live snapshots include the buffer. Hosts can use `EnergyBuffer.write` and `EnergyBuffer.read` for cold saves. Minecraft uses a host-owned buffer on the case port. Pass a buffer from `node.addBuffer()` to `machine.usePower(buffer)` before boot to use this approach. The host persists the local charge separately so restoring a session cannot overwrite a live network.

The core uses OpenComputers 1.16.5 default rates. Every 10 simulation ticks it samples CPU state and screen illumination. At 20 ticks per second, a continuously active computer uses 10 units per second at every CPU tier. A sleeping computer uses 1. A wake-up on the sample tick costs the active rate, and a device pause costs no CPU energy. A deferred call itself counts as active work.

| Load | Energy units |
| --- | --- |
| CPU | 5 per active sample or 0.5 per sleeping sample |
| Screen | Up to 0.5, 1.25 or 5 per sample by tier, proportional to the lit fraction of the viewport |
| GPU | Per 800 requested cells before clipping, 2 for `set`, 1 for `fill`, 0.1 for clearing, 0.25 for `copy` and 0.25 / 15 for `bitblt` |
| Managed filesystems, including floppies and `/tmp` | 0.1 per KiB returned by reads and 0.25 per KiB supplied to writes |
| EEPROM | 50 per firmware or boot data write |

File transfers are billed per byte. Seek gaps affect transfer time only. Raw byte and sector operations retain their call budgets and seek delays without a separate energy charge. Filesystem metadata and writes to off-screen VRAM are free.

`machine.tick()` advances a local simulation clock that survives reboots and live saves. For a shared world, call `machine.tick(gameTick)` once per machine with the same game tick. Each screen draws once from the lowest-address running computer able to pay for its CPU sample. Switching a screen on immediately draws up to one fully lit sample. A screen that lacks power goes dark and keeps its contents.

Devices call `caller.consumeEnergy(amount)` before committing a change. A denied operation returns `nil, "not enough energy"` to Lua. If the CPU cannot pay at a sample boundary, the machine halts and releases its resources. Engines only expose the readings from their execution context.

### Installing hardware in a host

Create each physical device once in the runtime network. Attach its component to a node with a persistent address and neighbor visibility. Pass those nodes to [ComputerCase](core/src/main/java/li/cil/oc/core/runtime/ComputerCase.java). The host supplies the device implementations and records their identities and contents. For example, with an EEPROM node named `chip` and a card node named `gpu`, install this layout before starting the machine.

```java
var parts = Map.of(
    ComputerCase.Slot.EEPROM, new ComputerCase.Part(ComputerCase.Kind.EEPROM, 1, chip),
    ComputerCase.Slot.CARD1, new ComputerCase.Part(ComputerCase.Kind.CARD, 2, gpu));
machine.install(new ComputerCase(2, MachineHardware.Cpu.TWO, MachineHardware.Ram.K512, null, parts));
```

The machine validates the complete layout before changing connections. A null memory socket or omitted device is empty. Call `install` again on the host thread for a live change. The machine joins the current slice and sends `component_removed` and `component_added` for changed devices. To transfer hardware between machines in a runtime, install the source layout without that part, then install the same part on the destination. External screens and cables stay connected. Recreate the saved layout and addresses before restoring a live checkpoint.

### Machine limits

The two-argument factory uses a tier-two CPU and two 512 KiB modules. Pass [MachineHardware](core/src/main/java/li/cil/oc/core/runtime/MachineHardware.java) to select the parts for one computer. Hosts own that selection across restarts.

```java
var hardware = new MachineHardware(MachineHardware.Cpu.ONE, MachineHardware.Ram.K192, MachineHardware.Ram.K256);
var machine = runtime.createMachine("lua", computerId, hardware);
```

| CPU | Visible component limit | CPU budget | Lua instructions per second |
| --- | ---: | ---: | ---: |
| ONE | 8 | 0.5 | 500,000 |
| TWO | 12 | 1 | 1,000,000 |
| THREE | 16 | 1.5 | 1,500,000 |
| CREATIVE | 1,024 | 1.5 | 1,500,000 |

- A machine needs a CPU and at least one RAM module. Each physical drive or independent filesystem costs one quarter of a component, rounded down after summing. The storage service and mounted views share the drive’s allocation. The machine checks its limit at startup and on every tick, including while asleep.
- The shared direct-call budget is the average of the CPU and every RAM module's budget, following OpenComputers 1.16.5. Modules of 192 or 256 KiB contribute 0.5 each, 384 or 512 KiB contribute 1 each, and 768 or 1,024 KiB contribute 1.5 each. A direct call costs one divided by its callback limit. A call that exceeds the remaining budget waits for a host call.
- A filesystem open costs 1/4 of a budget. A read costs 1/15 plus any [drive transfer cost](#drive-performance). GPU rates follow the installed card even on a lower-tier screen. For tiers one through three the rates per unit budget are 64/128/256 text writes, 16/32/64 copies, 32/64/128 fills or color changes and 2/8/16 palette updates.
- Run `lshw -s -p` in OpenOS to see the CPU model and the original mod’s nominal clock rating. The rates in the table above are specific to this rewrite. `os.clock()` measures virtual CPU seconds. `computer.uptime()` includes time asleep.
- The core supplies each engine with one [ExecutionBudget](core/src/main/java/li/cil/oc/core/runtime/ExecutionBudget.java) through `context.budget()`. The engine reports completed work from the VM's instruction hook, suspends the VM when the core requests a slice boundary, and reports genuine waits with `yielded()`. All engines use the same tier rates, clock and watchdog policy. A new engine needs a way to interrupt CPU-bound code even if it never calls a component.
- Lua pauses CPU-bound code at the tier budget. All coroutines share a single counter. Native Lua reports every 250 instructions and parks the native stack on a dedicated thread while the host advances other machines. Positive sleeps and shutdown release that thread. In asynchronous mode, direct callbacks run with the guest. The owner samples world time before dispatch and handles deferred calls.
- After five virtual CPU seconds without a guest wait or deferred host call, Lua raises `too long without yielding`. Hosts can change the threshold with `new ComputerConfig(threads, queueSize, yieldTimeoutTicks)`. A program that keeps looping through protected calls gets another half second of virtual CPU time to unwind. Forced pauses and ordinary child coroutine yields never reset this timer. `computer.pullSignal(0)` yields to the host when the queue is empty.
- `computer.totalMemory()` reports installed bytes up to 64 MiB. `computer.freeMemory()` reports remaining guest RAM. Native Lua enforces allocations in the VM, including library calls. Like the original mod it excludes the base VM and scales actual allocation space by 1.8 on 64-bit platforms to account for larger pointers. Bulk operations can raise `not enough memory` inside a protected call. Unhandled errors and excess live data at a scheduling boundary stop the machine. The signal queue also has a separate byte allowance equal to installed RAM. Delivery must fit the guest's remaining memory.
- Run trusted code only. The watchdog cannot interrupt arbitrary native library or device calls.

### Library calls and timeouts

Lua instruction hooks only run when the VM executes Lua code. The core still sets all CPU rates and deadlines. Lua uses [a guarded pattern matcher](core/lua/src/main/resources/li/cil/oc/core/lua/patterns.lua) to expose expensive work to those hooks.

- `string.find`, `match`, `gmatch` and `gsub` use the built-in engine for ordinary short searches. The fast path accepts up to 500 input bytes, 64 pattern bytes and one repetition marker. Counting even escaped markers keeps this check conservative. More complex patterns backtrack in Lua, including on short inputs. The matcher limits nested backtracking to 200 levels and captures to 32. Literal searches use the built-in byte scanner and compare long candidates in chunks.
- Native Lua runs large table shifts in Lua and enters Lua on each sort comparison. Overlapping moves preserve their copy direction. Repeating an empty string without a separator takes constant time. Guest tables keep their metatables, but native Lua skips registering guest `__gc` finalizers because collection can run with hooks disabled. This follows OpenComputers 1.16.5's default.
- Other built-ins still use their normal implementations. Numeric operations have fixed-size operands. String conversions, packing, UTF-8 operations, loading code and table construction generally scale with their inputs, output allocations or argument counts. Guest RAM limits allocations. It does not impose a CPU deadline inside a single native call. The independent worker watchdog remains necessary.

### Native Lua availability

The Minecraft server (including the integrated server for single-player) and standalone host require a matching native Lua 5.3 library. Both loaders bundle Windows x86 and x64, macOS Intel and Apple silicon, Linux x86, x64, ARM and ARM64, and FreeBSD x64 builds. The JVM needs permission to extract and load the library from its temporary directory.

If a case reports `Native Lua 5.3 unavailable`, check the server log for the library name and load error. A saved case stays suspended with its checkpoint intact. Leave it powered on, correct the problem and restart the server to resume. A fresh case turns off. The standalone host stops before opening the profile.

### Live checkpoints

OpenComputers uses JNLua with native Lua 5.3 and Eris. The standalone host checkpoints a running session every 100 ticks and at normal exit. Reopening the same directory resumes the program, including the display, open file positions, modem ports and temporary disk. To check this, enter `lua` in OpenOS, set `answer = 42`, stop the host with Ctrl+C and relaunch it. Enter `=answer` at the restored Lua prompt. Power off, restart and hardware changes that restart the machine still clear volatile state.

Minecraft saves a running native Lua session with its chunk. Keep the `.ocstate` files under `<world>/opencomputers/` together with the world and its disks. The case resumes on its first server tick at the same position and dimension. A missing or damaged checkpoint or a changed disk stops automatic startup. Check the server log and restore a matching backup before powering on manually, which starts a new session. To test, set `saved = 41` at the OpenOS Lua prompt, save and quit, reopen the world and enter `=saved + 1`. Expect `42`.

Minecraft queues keyboard events as the server handles them and publishes changed screens when the server receives the worker result. The web console polls every 50 ms while the running terminal has focus. Network latency and server load still affect response time.

Call `machine.snapshot()` on the host thread between ticks, including while sleeping or awaiting a deferred call. Save the resulting bytes atomically alongside matching device images and session state. Recreate the same hardware, network addresses and runtime settings, then call `machine.restore(bytes)` on a stopped machine. The checkpoint includes the Lua stack, instruction counters, remaining CPU credit, pending call or result, queued signals and uptime. Eris cannot serialize a running native hook. A save during a CPU pause may therefore execute ahead to the next Lua yield or the watchdog. The machine charges the intervening work to subsequent slices before dispatching the request. It never replays prior device calls.

Only load trusted images from the same engine and compatible native build. The checksum detects accidental damage. Eris data contains executable VM state. Back up older images before upgrading. Hosts can call `LuaArchitecture.isAvailable()` to check native support before opening storage. A failed save leaves the previous image in place.

### Geolyzer and Hologram Projector

Place a **Geolyzer** beside a computer or on its OC cable network. Place the **Hologram Projector** on top of the Geolyzer or a connected cable. The projector connects through its bottom face. Leave space for the projection, which spans three blocks across and two high at the default scale. Use a Scrench on the top or bottom to turn it 90 degrees.

Run `geoscan` at the OpenOS prompt. On an existing installation, copy [geoscan.lua](core/lua/src/main/openos/bin/geoscan.lua) to `/bin/geoscan.lua` from a current OpenOS installer. The command maps a 16×16×16 region around the scanner, from 12 blocks below it to three blocks above it. Each scanned block occupies one voxel. At the default scale, the map fits in a one-block cube centered above the projector. If you previously enlarged the display, use `component.hologram.setScale(1)` at the Lua prompt to reset it. Use `geoscan 2.5` to hide softer material and see harder blocks inside the terrain. The Tier 1 projector uses a single color. Tier 2 shows soft material in cyan, medium material in green and harder blocks in gold. Scans estimate hardness with distance-dependent noise. Several block types can produce the same reading.

For a remote survey, put the **same Geolyzer block item** in a robot upgrade slot during assembly. Install wireless cards in both the robot and the receiving computer. Connect the projector to the computer. Run `geoscan receive` there, then run `geoscan send` or `geoscan send 2.5` on the robot within 60 seconds. This broadcasts a single map on port 4732 to receivers in range.

From the OpenOS Lua prompt, try

```lua
g = component.geolyzer
h = component.hologram
= g.analyze(1).name
c = g.scan(1, 0)
h.clear()
for y = 1, 32 do h.set(24, y, 24, c[y + 16] > 0) end
h.setScale(1.5)
```

- `g.scan(x,z)` returns 64 hardness readings at vertical offsets −32 through 31. `g.scan(x,z,y,width,depth,height)` accepts up to 64 blocks within ±32 on each axis. The result varies fastest along X, then Z, then Y, with unused entries padded with zeros. Air and unloaded locations read as zero. Pass `true` last to ignore replaceable plants. Coordinates use world axes, including on robots.
- `g.analyze(side)` reports the adjacent block's registry name, hardness, map color and state properties. Robots use relative sides. The placed scanner uses Minecraft directions. `g.canSeeSky()` and `g.isSunVisible()` check overhead conditions. Each scan or analysis costs 10 energy with finite power.
- `h.getDimensions()` returns 48, 32, 48. Coordinates start at 1. `h.get(x,y,z)`, `h.set(x,y,z,color)`, `h.fill(x,z,[minY,]maxY,color)`, `h.copy(x,z,width,depth,dx,dz)` and `h.clear()` edit the display. `h.setRaw(bytes)` accepts one color byte per voxel with Y varying fastest, then Z, then X.
- Color 0 is off. `h.maxDepth()` returns 1 or 2 bits. Use `getPaletteColor` and `setPaletteColor` with index 1 on either tier or indices 1–3 on Tier 2. Both support `getScale`, `setScale`, `getTranslation` and `setTranslation`. Tier 2 also supports `setRotation(degrees,x,y,z)` and `setRotationSpeed(degreesPerSecond,x,y,z)`. Projectors retain their image when power runs out.

### Robot controller

The [robot component](core/src/main/java/li/cil/oc/core/device/Robot.java) runs in the core with a host-provided world. The [test grid](core/src/test/java/li/cil/oc/core/device/RobotTest.java) simulates obstacles, unloaded destinations, cargo and tool actions. Minecraft supplies the world on Fabric and NeoForge. The web console has no robot world.

#### Assembler and Disassembler

Craft an **Assembler** with a crafting table, two pistons, four iron ingots, a Tier 2 microchip and a printed circuit board. Craft a **Disassembler** with a control unit, glass pane, analyzer, piston, obsidian, lava bucket and two iron ingots. The recipe book unlocks them when you pick up the chip and analyzer respectively.

1. Right-click the Assembler. Start down the left column with a **Computer Case**, a **Tier 1 Screen** and a **Keyboard**. Shift-click parts to fill compatible slots. The case determines the socket tiers.
2. Add a CPU, at least one RAM module and an EEPROM. For a working OpenOS terminal, use a Tier 3 case, Tier 2 CPU, two 512 KiB modules, a graphics card, Lua BIOS and the OpenOS installer floppy. Add a hard drive for a writable installation. Lower-tier cases need a prepared drive or custom firmware because they have no floppy socket.
3. Put up to six optional upgrades in the bottom row. Each costs its tier in complexity and must fit the case tier. Inventory, battery, tank and database upgrades can repeat. Choose one piston type. Press **Start**. In Creative mode, the Assembler immediately packs the installed parts into a robot without drawing power. In Survival, keep the chunk loaded. **Cancel** unlocks the original inputs and discards progress. Closing the menu keeps the job running. Breaking a machine returns its current contents.
4. Place the finished robot. Its built-in hardware stays with the chassis when mined. Cargo and tools drop separately. Insert the recovered robot into the Disassembler’s single slot. It starts automatically and returns one part every 80 powered ticks. Inserting it in Creative mode returns everything immediately. A plain Creative or legacy chassis returns just the Tier 3 case, Tier 1 screen and keyboard.
5. Place an idle Assembler next to the Disassembler to refill compatible empty sockets. An Assembler is optional. Remaining parts go into adjacent inventories such as chests. Anything that cannot fit drops above the Disassembler.

With finite power, connect the machines to a supplied OC network. Work pauses when energy runs out. Assembly draws 50 energy per tick and costs 50,000 plus 10,000 per complexity point. The screen and keyboard cost one point each. Other parts cost their tier except the CPU and EEPROM. The case limits are 12, 24 and 32, reduced by six per CPU tier below the case. Disassembly draws 25 per tick and costs 2,000 per recovered part.

The Disassembler also reverses ordinary single-output shaped and shapeless OC recipes with a matching item and recipe ID. It rejects modified items such as mounted disks, recipes with crafting remainders and batch outputs. Tagged ingredients return the first matching item. Recovery is lossless in this version. Robot assembly is the only device template currently supported.

#### Try a robot in Minecraft

1. Place a **Robot** from Creative. It faces you. Right-click with a **Scrench** to install a CPU, RAM, GPU, EEPROM and OpenOS floppy.
2. Right-click normally for the built-in Tier 1 terminal (50×16, monochrome), power button, battery gauge, equipment and cargo. The same window stays open when the robot shuts down or moves within reach. Crouch-right-click with an empty hand to toggle power directly.
3. Type `lua`, then try the following with air above the robot.

```lua
r = require("robot")
r.setLightColor(0x33aaff)
r.up()
r.turnRight()
r.detect()
r.forward()
```

Use the current floppy or copy `/lib/robot.lua` from it to an older OpenOS installation. Scroll the four-column grid to see all cargo. Select a slot with `r.select(n)`, starting at 1 and ending at `r.inventorySize()`. The row below holds a tool, two cards and a floppy.

- `r.place()` places the selected block. `r.compare()` checks the target block type against the selected item. Block state properties are ignored.
- `r.swing()` hits a mob or mines a block with the equipped tool, falling back to the selected stack. Mining takes the same time as it does for a player with that tool. The block shows cracks and the call waits for mining to finish. Changing the tool or target, shutting down or reloading the robot interrupts mining. New drops that fit go into cargo. Melee excludes players. Check remaining tool life with `r.durability()`.
- `r.use()` uses the equipped item on a mob or block, or activates a block with an empty hand. For example, equip a hoe and call `r.use(1)` to till the top face of the dirt ahead. With a bow and arrows in cargo, `r.use(nil, false, 1)` fires a one-second shot. Robots leave blocks with block entities intact and use inventory calls to access containers.
- `r.drop(n)` and `r.suck(n)` transfer up to `n` items to or from an adjacent container or the world. Pickup starts at the selected slot and wraps around. Container transfers respect the connected face. Append `Up` or `Down` to any directional action, for example `r.suckUp(4)`.

Robots can move into air and clear liquids and replaceable blocks such as snow layers and short grass in loaded, ticking chunks. Clearing checks the loader's block break permissions. Solid snow blocks, non-replaceable decorations such as torches, and block entities such as chests stop the robot. World actions use a loader-provided simulated player.

Creative and legacy chassis use Tier 3 sockets and drop hardware separately. All robots use a private component network. Wireless cards follow the robot. The global unlimited power and per-tick charging settings apply.

#### Robot upgrades

Use `local c = require("component")` in OpenOS. Active upgrades expose components on the robot's network and count toward the CPU's component limit. Disassemble a packed robot to recover or change its upgrades.

| Upgrade | Tier | Effect |
| --- | --- | --- |
| Geolyzer | 1 | Scans terrain from the robot’s current position. See [Geolyzer and Hologram Projector](#geolyzer-and-hologram-projector). |
| Inventory | 1 | Adds 16 slots to the base 27, up to 64. |
| Inventory Controller | 2 | `c.inventory_controller.equip()` swaps a single selected item with the tool. Select an empty slot to unequip. |
| Crafting | 1 | Arrange a recipe in slots 1–3, 5–7 and 9–11. Select an output slot outside the grid. `c.crafting.craft(n)` makes whole batches until it reaches the requested count or runs out of ingredients or space. It returns success and the number produced. |
| Tractor Beam | 3 | `c.tractor_beam.suck()` picks up a loose stack within three blocks, subject to pickup delay and ownership. |
| Experience | 2 | Successful swings and placements earn experience. `c.experience.consume()` spends a selected experience bottle or enchanted item. Each whole level up to 30 adds 5,000 capacity. Check `r.level()`. |
| Battery | 1–3 | Adds 10,000, 15,000 or 20,000 energy capacity respectively. |
| Generator | 1 | Queue selected furnace fuel with `c.generator.insert(n)`. Use `count()` and `remove(n)` on the same component for unburned fuel. Generates 4 energy per burn tick. |
| Solar Generator | 3 | Adds 1 energy per tick in bright daylight with an unobstructed sky and no rain at the panel. |
| Angel | 2 | Allows placement in midair. An assembled robot normally needs a solid face beside the target. |
| Hover | 1–2 | Raises the ground check from 8 blocks to 64 or 256. Robots can still descend and climb walls. Bare Creative and legacy chassis retain free flight and placement. |
| Navigation | 2 | Craft with a filled map. `c.navigation.getPosition()` gives X and Z relative to its center and absolute Y, in X, Y, Z order. `getRange()` gives the half-width and `getFacing()` gives the world side. A Creative upgrade without a map uses the first boot position and range 64. |
| Motion Sensor | 2 | Install the block or connect it by cable. Every 10 ticks it detects visible living entities within eight blocks and sends `motion, address, dx, dy, dz, name` on appearance or movement. `c.motion_sensor.setSensitivity(0.4)` changes the threshold. |
| Sign I/O | 1 | `c.sign.getValue()` reads the front of the sign ahead. `c.sign.setValue("Line 1\nLine 2")` writes up to four lines of 15 characters. Waxed signs and signs being edited reject changes. |
| Piston and Sticky Piston | 1 | `c.piston.push(side)` moves a chain using Minecraft’s piston limit. The sticky variant also supports `pull(side)` across a one-block gap. Defaults to forward. Obstructions, living entities in the destination and blocks that would be destroyed stop the move. |
| Chunkloader | 3 | Keeps a 3×3 chunk area around a running robot active for 0.06 energy per tick. Starts enabled on boot. Use `c.chunkloader.isActive()` and `setActive(false)`. The ticket follows the robot and releases on shutdown or power loss. |
| Database | 1–3 | Holds 9, 25 or 81 item descriptions per upgrade. Use `get(slot)`, `clear(slot)`, `computeHash(slot)`, `indexOf(hash)`, `copy(from,to[,address])` and `clone(address)`. Entries are single-item samples limited to 4 KiB each. |
| Tank | 1 | Stores 16,000 mB per upgrade. Use `r.tankCount()`, `r.selectTank(n)`, `r.tankLevel()`, `r.tankSpace()`, `r.compareFluidTo(n)` and `r.transferFluidTo(n,amount)`. Transferring a whole tank to an incompatible tank swaps the fluids. |
| Tank Controller | 2 | `c.tank_controller.drain()` empties a selected water or lava bucket into the current tank. `fill()` fills a plain empty bucket. Inspect with `getFluidInInternalTank(n)`, `getFluidInTankInSlot(slot)` or `getFluidInTank(side)`. |
| Trading | 2 | `c.trading.getTrades()` lists nearby villagers’ offers within eight blocks. Each row contains `id`, `merchantId`, `input`, optional `input2`, `output` and `enabled`. Call `c.trading.trade(row.id)` using the latest list. Payment and output must fit in cargo. |

For water and lava, `r.drain()` takes a source block or full cauldron ahead and `r.fill()` places a source or fills an empty cauldron. Append `Up` or `Down` to these calls or `r.compareFluid()`. External transfers require whole buckets. Internal transfers use millibuckets. Update [robot.lua](core/lua/src/main/openos/lib/robot.lua) on existing disks for the directional helpers.

Navigation finds loaded Waypoint blocks and banner markers on the crafting map. `c.navigation.findWaypoints(range)` returns relative positions, labels, redstone levels and addresses. Trading returns Lua tables in place of the original mod’s trade objects.

For databases use `local db = c.database`. Use `c.inventory_controller.storeInternal(slot,db.address,1)`, `c.inventory_controller.store(side,slot,db.address,1)` or `c.geolyzer.store(side,db.address,1)` to sample cargo, a neighboring inventory or an adjacent block. A successful store returns whether it replaced an entry. Use `compareToDatabase` and `compareStackToDatabase` on the inventory controller with the same arguments to compare.

For slot transfers use `local i = c.inventory_controller`. Sides are 0 below, 1 above and 3 ahead. Inspect cargo with `i.getStackInInternalSlot(slot)` and a chest with `i.getInventorySize(side)`, `i.getStackInSlot(side, slot)` or `i.getAllStacks(side)` (a sparse table keyed by slot). Use `i.suckFromSlot(side, slot, count)` or `i.dropIntoSlot(side, slot, count)` to move items. For carried shulker boxes use `getItemInventorySize`, `suckFromItemInventory` and `dropIntoItemInventory` with the cargo slot in place of the side. `isEquivalentTo` and `areStacksEquivalent` compare shared item tags.

For external charging, connect a **Charger** to a powered OC network. It shares up to 100 energy per tick among adjacent robots, drones and carried tablets, including powered-off devices. Generators and chargers operate with finite power.

#### Embedding a robot in a host

Create a normal machine with CPU, memory and firmware. Before starting it, supply a stable controller address and a per-robot implementation of `Robot.Host`.

```java
var robot = new Robot(world, "Scout", Robot.Direction.NORTH);
machine.usePower(robot.battery(), Robot.COST_PER_TICK);
var controller = runtime.network().addNode(address, Visibility.NEIGHBORS);
controller.attach(new Component<>(Robot.TYPE, robot), Visibility.NEIGHBORS);
machine.node().connect(controller);
```

Firmware can use `local r = component.proxy(component.list("robot")())`. Call `r.move(3)` to advance or `r.turn(true)` to turn right. Sides 0, 1, 2 and 3 mean down, up, back and front. Only movement accepts back. Guest cargo slots start at 1. The controller resolves directions and slots before calling the host.

A new robot starts with 20,000 energy. Running costs 0.25 per tick, movement costs 15 and turning costs 2.5. Successful moves and turns pause the guest for eight ticks. A blocked or rejected move takes eight ticks and costs no movement energy. The host must recheck occupancy, loading and permissions when committing a move. Keep the same machine and component nodes while it travels.

At a tick boundary, save `machine.snapshot()` alongside `robot.snapshot()`, the host position, inventory and component addresses. On reload use `Robot.restore(world, image)`, reconnect the same hardware and battery, then restore the machine. The machine owns the remaining action delay. The robot owns its name, heading, selected slot, light color and charge.

## Component framework

Use the [core component API](core/src/main/java/li/cil/oc/core/component/) to define devices and their guest-visible methods. Keep reusable devices in `core` and Minecraft-specific devices such as [redstone](common/src/main/java/li/cil/oc/world/level/redstone/Redstone.java) in `common`. A host supplies a factory for each hardware ID it supports. This example exposes one input method on a simulated device.

```java
interface InputPort {
    int read(int channel);
}

var port = new ComponentType<InputPort>("input", Map.of(
        "getInput", new Callback<>("function(channel:number):number", (device, caller, args) -> {
            int channel = args.checkInteger(0);
            if (channel < 0 || channel >= 8) throw new IllegalArgumentException("invalid channel");
            return new Object[]{device.read(channel)};
        })));
var registry = ComponentRegistry.builder()
        .register("simulated_input", port, () -> channel -> channel == 2 ? 15 : 0)
        .build();

var card = registry.create("simulated_input");
CallContext caller = (signal, values) -> false;
Object[] result = card.invoke("getInput", caller, 2); // [15]
```

- Each registry is an immutable snapshot. `registry.ids()` lists supported hardware. Creating a device runs its factory each time. Keep mutable state on the device so different installations stay independent.
- `card.type().name()` gives the guest name. For example, wired and wireless cards can both appear as `modem`. Only callbacks in `card.type().methods()` are exposed. See the [registry tests](core/src/test/java/li/cil/oc/core/component/ComponentRegistryTest.java) for host substitution and hardware variants.
- Guest method names are independent of Java method names. A compatibility alias can point to the same `Callback` as the preferred name, sharing documentation, execution limits and behavior.
- Java argument indexes start at zero. Guest errors count from one. Use `isDefined` for optional values and `checkByteArray` for binary strings. Callbacks return an array of values. A null array means no results. A null element represents one `nil`. Return `new Object[]{null, reason}` for an expected operational failure.
- `Component.invoke` runs synchronously on the calling thread and passes exceptions to the host. Use the computer node for network calls so it can check visibility. Use the managed execution context for guest calls to enforce budgets.

## Wired component networks

Each runtime gets an isolated [ComponentNetwork](core/src/main/java/li/cil/oc/core/network/ComponentNetwork.java) by default. Return the same graph from `RuntimeHost.componentNetwork()` to connect runtimes on one host thread. Minecraft uses one graph per dimension. Edit links on the host thread. Workers read discovery snapshots. With the runtime and simulated input card above, connect a computer through a cable as follows.

```java
var network = runtime.network();
var computer = network.addComputer(computerId, caller);
var cable = network.addNode(Visibility.NONE);
var input = network.addNode(Visibility.NETWORK);
input.attach(card, Visibility.NETWORK);
computer.connect(cable);
cable.connect(input);

Map<UUID, String> devices = computer.components();
Object[] reading = computer.invoke(input.address(), "getInput", 2); // [15]
cable.remove();
```

- Save each node's UUID in the host and restore it with `addNode(address, reachability)` or `addComputer(address, caller)`. Duplicate live addresses are rejected. Disconnecting a link preserves both nodes. Removing a node releases its address and invalidates its handle.
- Reachability controls access to a node. `NONE` allows a cable to carry connections without being addressable. `NEIGHBORS` requires a direct link. `NETWORK` allows any connected path.
- Component visibility can be narrower than node reachability. Use `setVisibility` to change it. A computer always sees a component attached to its own node. For example, a modem can use network reachability with neighbor-only visibility.
- `components()` returns a snapshot. `type(address)` and `invoke(address, ...)` check the live view. Computers receive `component_added` and `component_removed` with the address string and guest name when their view changes. Redundant cable paths produce no duplicate signals.
- The graph updates all affected views before delivering signals. A receiver can change the graph during delivery. New notifications wait behind pending ones. If a receiver throws a runtime exception, the graph finishes delivery before rethrowing it. The edit remains committed.

Minecraft cables are ordinary blocks. The server groups connected cables inside each loaded chunk into a single hidden node per group. It links the groups across available chunk boundaries and publishes pending changes together before computers run. Cable routes are rebuilt from block states on load. Existing `opencomputers:cable` blocks and items remain universal, and old cable block entity data is discarded while keyboard addresses are retained.

## Packet networking

| Card | Transport | Radio range in blocks | Open ports |
| --- | --- | ---: | ---: |
| Wired | Cable | — | 16 |
| Wireless Tier 1 | Radio | 16 | 1 |
| Wireless Tier 2 | Cable and radio | 400 | 16 |

Use `component.modem` in the OpenOS Lua console. Call `open(port)`, `isOpen(port)`, `close(port)` or `close()` for all ports. Ports run from 1 to 65535. A live checkpoint preserves them. Shutdown or removing the card closes them.

Use `send(address, port, ...)` for one card or `broadcast(port, ...)` for all reachable cards. A successful send confirms submission only. Each listening card gets one `modem_message` with its own address, the sender's address, port, distance and payload. Cable takes priority and reports distance zero. The rewrite keeps its limit of eight primitive values and 8192 payload bytes, excluding the original mod's per-value overhead.

Use `isWired()` and `isWireless()` to identify the transports. On radios, `getStrength()` and `setStrength(n)` control transmit range. Zero disables radio transmission while leaving reception and any cable connection intact. Each radio transmission costs 0.05 energy per unit of strength, even without listeners. Insufficient energy cancels the whole send.

Radio connects loaded cases in the same dimension without sharing screens or other components. The receiving card's tier also limits range. Instead of sampling random blocks, the core traces a line between block centers and subtracts each intervening block's hardness from the signal. Unbreakable blocks stop transmission. The Minecraft host skips unloaded terrain and never loads chunks for a packet.

Use `setWakeMessage("rise", false)` to start a powered-off computer on an exact single-value match, even on a closed port. Pass `true` to allow extra payload values after the match. Use `getWakeMessage()` to check the settings or `setWakeMessage(nil)` to disable wake. The card retains its settings when moved. Wake messages provide no authentication.

For a custom host, create a `Visibility.NETWORK` node adjacent to the computer and call `Modem.attach(node, kind, air, position)`. Share a `WirelessNetwork` per world on the simulation thread. The helper keeps the component private to neighbors. Use `configure(settings, host)` to persist settings and wake a stopped case. Remove the node when unloading its hardware to unregister the radio.

## Virtual storage

Register `Eeprom.TYPE` with `Eeprom::new` and `MemoryFileSystem.TYPE` with a factory such as `() -> new MemoryFileSystem(1024 * 1024)`. Create one component per physical device and keep it attached across reboots.

- The EEPROM holds 4096 firmware bytes and 256 data bytes. `makeReadonly` checks the legacy CRC32 and permanently locks firmware and label. Boot data stays writable. Successful programming pauses the caller for 40 ticks for firmware or 20 ticks for boot data.
- The in-memory disk charges 512 bytes per file or directory plus file contents. It uses slash paths, 16 numeric handles per caller and reads of up to 2048 bytes. Directory listings are sorted, with a trailing slash on directories. Removing a tree with open handles or replacing a destination by rename is refused. Machines release handles on shutdown. Raw callers must close them explicitly.
- Use `chip.snapshot()` and `disk.snapshot()` on the host thread. Store the images atomically in host storage by device ID, separately from architecture snapshots. Cold boot with `Eeprom.restore(bytes)` and `MemoryFileSystem.restore(capacity, bytes)`. For live resumes also use `disk.writeHandles` and `disk.readHandles` with the owning machine. A damaged, incompatible or oversized image throws `IOException`. Keep the previous image on failure. The CRC detects accidental corruption only.

### Raw drives and filesystem drivers

OpenOS resolves filenames and mount points. Its `io.open` calls `filesystem.open`, which delegates to the mounted driver. The driver interprets directories and file contents. The EEPROM firmware discovers OCF1 filesystems on whole drives and validated OCPT partitions before loading `/init.lua`. OpenOS also discovers volumes on startup for older firmware.

The standalone host stores a sector bitmap, a checksum and only the nonzero sectors in `drive.ocdisk`. It uses raw bytes when packing would cost as much space as the whole disk. Existing full-size saves are readable and compact on their next save. Unpaired raw media imported into a new computer stays intact until a disk edit or subsequent paired save. The guest sees the same sector addresses and byte contents with either representation. The host memory-maps saved files and uses a private sparse working map while the computer runs. At each checkpoint it writes a replacement from the mapped sectors, so an interrupted save leaves the previous checkpoint recoverable. The operating system can cache pages. Java retains the file index and handles, and accesses file payloads through the block device. Checksumming and packing still scan the logical disk.

[Drive](core/src/main/java/li/cil/oc/core/device/Drive.java) exposes bytes and sectors. It has no partition parser. Hosts can wrap a writable mapped buffer with `new Drive(buffer)` or implement [BlockDevice](core/src/main/java/li/cil/oc/core/device/BlockDevice.java) to supply another medium. `new Drive(device, readRate, writeRate)` sets independent sector-call rates per unit of CPU budget. The default raw sector rates are 10 reads and 5 writes. See [drive performance](#drive-performance) for tiered disks. Call `drive.flush()` before persisting the medium. The in-memory constructors and `drive.image()` are for tests and explicit full-image import/export. Bind one storage service to each attached drive. Close its volume manager on shutdown and before disconnecting or replacing that drive so the filesystem nodes and write locks are released.

| Lua component | Operations |
| --- | --- |
| `component.drive` | `getCapacity()` returns bytes. `getSectorSize()` returns 512. Both `readByte(i)` / `writeByte(i, value)` and `readSector(i)` / `writeSector(i, string)` start at 1. Short writes preserve the remaining bytes. |
| `component.storage` | `getDrive()` identifies the backing device. `format(start, count[, label, force])` and `mount(start, count)` return a filesystem address or `nil, reason`. `volumes()` lists start, count and address. `unmount(start)` releases the range. |
| `component.proxy(address)` | A mounted native volume supports the ordinary filesystem callbacks, including labels, directories, space accounting, file handles and seeks. |

From the OpenOS Lua prompt, inspect the first block without changing it.

```lua
local d = require("component").drive; print(d.getCapacity(), d.readSector(1):sub(1, 4))
```

[VolumeManager](core/src/main/java/li/cil/oc/core/device/VolumeManager.java) accepts any contiguous range of at least two sectors. It excludes overlapping mounts and raw writes while allowing raw reads. The built-in OCF1 format reserves the first sector for the volume identity, label, size and CRC. Directory entries, names and file data consume whole sectors. The implementation packs records in path order when flushing modified volumes. It relocates sectors on the medium, including when a rename moves a file with an open handle.

To build a different format, read and write an unmounted range directly from Lua. A driver can supply a table with a unique `address` and filesystem methods to `require("filesystem").mount(driver, "/custom")`. The [standalone test](standalone/src/test/java/li/cil/oc/standalone/OpenOSTest.java) reads a file through a Lua-only driver. The supplied boot script leaves unknown formats alone.

### Drive performance

Choose a profile when installing a drive, for example `new Drive(BlockDevice.wrap(mappedBuffer), DrivePerformance.HDD_ONE)`. The standalone host uses this profile for its 1 MiB drive. A host can use the same image with different hardware. Capacity comes from the backing medium.

| Medium | Platters | Raw sectors R/W | Raw bytes R/W | File reads or seeks | File writes |
| --- | ---: | ---: | ---: | ---: | ---: |
| FLOPPY | 1 | 20 / 10 | 64 / 32 | 1 | 1 |
| ONE | 2 | 30 / 15 | 80 / 40 | 4 | 2 |
| TWO | 4 | 40 / 20 | 96 / 48 | 7 | 3 |
| THREE | 8 | 50 / 25 | 112 / 56 | 10 | 4 |

Rates are per unit of the calling computer’s shared CPU/RAM budget. As in OpenComputers 1.16.5, a managed read costs 1/15 plus the medium’s read cost. This is 1/15 + 1 on the installer or data floppy and 1/15 + 1/10 on a Tier 3 HDD. Reads return up to 2048 bytes. Opens cost 1/4. Seeks, writes and raw transfers pay the corresponding rate per call plus the default direct callback cost of 1/2147483647. Writes still consume energy per byte. Directory listings run on the host thread. A call that exceeds the remaining budget defers to the host.

Only raw sector and byte operations pay the two-tick penalty for moving over 128 tracks. Managed files share the head position but pay only their filesystem costs. This keeps boot speed independent of the physical placement of OpenOS files. A live save records the head position and any outstanding wait.

[DrivePerformance](core/src/main/java/li/cil/oc/core/device/DrivePerformance.java) also accepts custom rates, access latency and seek latency. Set seek latency to zero for nonmechanical media. The machine waits in simulated ticks, keeps incoming signals queued and resumes with the completed result. Engines use the same component-call protocol for every device.

## Virtual display and input

Install a `GraphicsCard(DisplayTier.TWO)` and a `TextScreen(DisplayTier.THREE)` on separate nodes using their `TYPE` contracts for an 80 × 25, 4-bit display. Hosts can also use `GraphicsCard()` with `TextScreen(width, height)` for custom true-color surfaces. Firmware binds the GPU to a visible screen address. Each operation checks the caller's current view. The host reads `isOn()`, `width()`, `height()`, `line(y)` and `cell(x, y)` on the host thread. Coordinates start at one. Each Unicode code point occupies one cell. Resizing preserves the overlapping area. Tiered screens allow portrait resolutions within the same cell count and longest side. Custom screens retain their width and height limits. `setViewport(w,h)` crops the top left without erasing cells. Read `viewportWidth()` and `viewportHeight()` for rendering. Changing resolution resets the viewport. Visible computers receive `screen_resized` with the screen address, width and height.

Binding resets resolution and color depth to the highest common mode. Pass `false` as the second argument to keep compatible settings. If another card selects an incompatible mode, bind again to resume drawing. Use `setDepth(bits)` to change the active depth. In 4-bit and 8-bit modes, `getPaletteColor(index)` and `setPaletteColor(index, rgb)` use indices 0–15. To draw with a palette entry, pass `true` as the second argument to `setForeground` or `setBackground`. Editing an entry recolors existing cells using it. Changing depth converts existing pixels and resets the palette.

### Video memory

- Buffer zero is the bound screen. `allocateBuffer([width, height])` defaults to the GPU tier's full dimensions and works without a screen. Pages have fixed dimensions and independent drawing state. The custom true-color GPU uses Tier 3 memory limits.
- `getActiveBuffer()` returns the current target. `setActiveBuffer(id)` returns the previous one. `buffers()` lists allocated IDs. `getBufferSize([id])`, `totalMemory()` and `freeMemory()` report dimensions and cell counts. `freeBuffer([id])` releases one page and `freeAllBuffers()` returns the number released. Releasing the selected page selects zero.
- `bitblt(dst, x, y, width, height, src, fromX, fromY)` defaults to the screen, its full resolution, the active source and one-based origins. It clips at both ends and handles overlaps. Equal depths preserve palette indices. Other transfers convert colors through RGB.
- Off-screen writes use no screen-call budget. Uploading a changed page costs 0.5, 1 or 2 budget units per full GPU frame by tier, scaled by page area. Repeat uploads cost 0.001. Calls above budget use the runtime's deferred host call.
- Live saves pair `GraphicsCard.writePages` and `readPages` with each screen's state and GPU binding. Restarting releases video RAM. The current basic console keeps its prompt on the screen while remembering the selected page between commands. Existing installed scripts may require selecting page zero before returning to the prompt.

For keyboard input, create a node, construct `new Keyboard(node)` and attach a `Component<>(Keyboard.TYPE, keyboard)` to that node. Call `keyDown(character, keyCode)`, `keyUp(character, keyCode)` or `paste(text)` on the host thread. Each event starts with the emitting device address. A private asynchronous computer uses `new Keyboard(node, machine)` to deliver authorized events directly to the signal queue without touching the network graph. The host translates native keys and authorizes input. The [Lua integration tests](core/lua/src/test/java/li/cil/oc/core/lua/LuaArchitectureTest.java) show the wiring and firmware.

## Standalone Lua

The optional `core/lua` library uses the base core and [OC-JNLua](core/lua/src/main/resources/li/cil/oc/core/lua/LICENSE-jnlua). Both Minecraft jars include the native bindings and Lua 5.3 libraries. For a standalone host, include the Lua module with its runtime dependencies and register `.architecture("lua", LuaArchitecture::new)`. Run `./gradlew -p core test` for both suites or `./gradlew -p core :test` for the base alone.

A machine boots the first visible EEPROM and starts fresh on reboot. It passes the chip address to the firmware as its first argument. Flash `LuaArchitecture.diskFirmware()` through the EEPROM's `set` callback for the bundled [disk BIOS](core/lua/src/main/resources/li/cil/oc/core/lua/bios.lua). The BIOS tries the preferred filesystem, then mounted hard drive volumes, then other filesystems. Each group is sorted by address. Temporary storage is excluded. Filesystems can report removable media with `isRemovable()`. An automatically remembered floppy ranks below bootable HDDs. Use `computer.setBootAddress(address)` for an explicit selection. The BIOS prefixes an explicitly selected removable address with `!` in the EEPROM data. `computer.getBootAddress()` returns the address without that marker and reports the actual boot device during a temporary fallback.

Minecraft and the standalone OpenOS host upgrade the previous unmodified, unlocked disk BIOS on cold boot. Resuming a checkpoint leaves the running guest alone. Locked chips and custom firmware retain their own boot behavior.

With one screen, GPU and keyboard installed, try this as `/init.lua` to display a keystroke.

```lua
local gpu = component.proxy(assert(next(component.list("gpu"))))
assert(gpu.bind(assert(next(component.list("screen")))))
gpu.set(1, 1, "Press a key")
while true do
  local event, _, char = computer.pullSignal()
  if event == "key_down" and char > 0 then
    gpu.set(1, 2, utf8.char(char))
    break
  end
end
```

See [LuaArchitectureTest](core/lua/src/test/java/li/cil/oc/core/lua/LuaArchitectureTest.java) for a complete example. The firmware can use these low-level APIs.

- `component.list([filter, exact])` returns an address-to-type table. Use `next` or `pairs`. Use `component.type`, `methods`, `proxy` and `invoke` for discovery and calls.
- `computer.address()`, `uptime()`, `pullSignal([seconds])`, `pushSignal(name, ...)` and `shutdown([reboot])` use a 20-tick second. Component calls, shutdown and waiting yield from the firmware coroutine. Binary strings cross the Java boundary as byte arrays, including flat table keys.
- Use trusted firmware only. The engine omits host I/O, package loading and debug libraries. See [machine limits](#machine-limits) for scheduling and memory accounting. See [live checkpoints](#live-checkpoints) for resume support.

To host OpenOS, attach `OpenOS.installer()` as a filesystem alongside the raw drive and storage service. A writable floppy uses `new FloppyDisk(medium)` with an exact 512 KiB block device. Attach its `filesystem()` at its `address()` and call `flush()` before saving the medium. The constructor formats only all-zero media and otherwise expects OCF1. Hosts can still use `OpenOS.disk(capacity)` to provision an initial writable system directly. Provide a fresh temporary filesystem each boot and construct `new LuaArchitecture(context, temporaryDiskAddress)`. This enables the guest clock, Unicode and traceback. On Lua 5.3, OpenOS supplies the bit32 library. Only the guest OS supplies file I/O, process and package APIs. See [Computer](standalone/src/main/java/li/cil/oc/standalone/Computer.java) for the host wiring.

## Installation

Use the jar for your loader from `fabric/build/libs/` or `neoforge/build/libs/`. Install the matching [Architectury API](https://modrinth.com/mod/architectury-api) for either loader. Fabric also needs [Fabric API](https://modrinth.com/mod/fabric-api) and [Forge Config API Port](https://modrinth.com/mod/forge-config-api-port) 26.4.4 or later on both client and server. NeoForge has built-in configuration support. The pinned NeoForge version is a beta.

This rewrite shares the `opencomputers` mod ID with [OpenComputers](https://github.com/MightyPirates/OpenComputers). Use a fresh development world. This version cannot load legacy computers or their data.

## Configuration

Both loaders generate `config/opencomputers-local.toml` on first launch. Each installation has its own settings. For multiplayer, edit the server's file. For single-player, edit the client's file. Restart the game or server after editing.

```toml
[computer]
threads = 4
maxSignalQueueSize = 256
unlimitedPower = true
energyPerTick = 0

[hardDrives]
durabilityEnabled = false
durability = 10000
readWearChance = 0.001
writeWearChance = 0.002
```

For [HDD wear](#hard-drive-health), choose a positive initial durability and probabilities between 0 and 1 inclusive. To enable it in the standalone web host, create `hard-drives.properties` beside that computer’s `computer.bin` with `durabilityEnabled=true`. You can also set the other three keys there, one per line, without the section header. Restart the host to apply changes.

To meter Minecraft cases, set `unlimitedPower = false` and choose `energyPerTick` from 0 to 500. Try 2 for normal use. The 500-unit reserve starts empty and charges every loaded tick, including while off. Starting needs 5 units. A supply of 0 requires power from the [network](#power-networks) or an external source. Creative cases always have unlimited power.

`maxSignalQueueSize` sets the number of pending events per machine (minimum 256). `threads` accepts integers from 1 to 64. This sets the maximum number of concurrent guest workers across all dimensions of a Minecraft server. Native Lua also uses a thread for each suspended native stack. The web console has one worker for its single computer.

[ComputerConfig](core/src/main/java/li/cil/oc/core/ComputerConfig.java) defines the immutable settings, defaults, and bounds shared by all hosts. A Java host can use `ComputerConfig.DEFAULT` or supply its own instance. In Minecraft, [OCConfig](common/src/main/java/li/cil/oc/config/OCConfig.java) maps local TOML settings to this value. Call `OCConfig.computerConfig()` after configuration loading, for example at server start. NeoForge loads local settings after mod construction, so avoid reading them in static initializers or `OpenComputers.init()`. Local settings are never synchronized to clients.
