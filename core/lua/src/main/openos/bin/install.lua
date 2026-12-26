local computer = require("computer")
local component = require("component")

local function progress(done, total, item)
  if not io.stdout.tty then return end
  local unicode = require("unicode")
  local width = require("tty").getViewport()
  local line = string.format("%3d%%  %d/%d  %s", math.floor(done * 100 / total), done, total, item)
  -- Keep the status on one row and erase the tail of a longer previous path.
  line = unicode.wtrunc(line:gsub("%c", "?"), width)
  io.write("\r" .. line .. (" "):rep(width - 1 - unicode.wlen(line)))
  if done == total then io.write("\n") end
end

local function installDisk(index, target)
  local partition = require("partition")
  local disk = assert(partition.selectDrive(target))
  local storage = disk.storage
  local mounted = storage.volumes()
  local sector = disk.drive.getSectorSize()
  local entry
  if index then
    entry = assert(partition.range(disk, index))
  else
    assert(disk.kind == "blank" and #mounted == 0, "drive is not blank, specify an empty partition with install INDEX")
    entry = {start = 2, count = disk.sectors - 1}
  end

  -- Walk the boot component directly so /tmp, /dev and other mounts are never copied.
  local source = require("filesystem").get("/")
  assert(source.size("/init.lua") > 0, "missing init.lua")
  local entries, required, files = {}, 1, 0
  local function scan(path)
    for _, name in ipairs(assert(source.list(path))) do
      local file = path .. name
      local directory = file:sub(-1) == "/"
      required = required + math.ceil((#file + (directory and 5 or 6)) / sector)
      if file ~= "/init.lua" then entries[#entries + 1] = file end
      if directory then
        scan(file)
      else
        files = files + 1
        required = required + math.ceil(source.size(file) / sector)
      end
    end
  end
  scan("/")
  assert(required <= entry.count, "target is too small for OpenOS")

  if not index then
    print("Checking for existing data...")
    local zero = string.rep("\0", sector)
    for i = 2, disk.sectors do
      local bytes = assert(disk.drive.readSector(i))
      assert(bytes == zero, "drive is not blank")
      if i % 128 == 0 or i == disk.sectors then progress(i, disk.sectors, "sectors") end
    end
    assert(partition.init(disk))
    assert(partition.add(disk, entry.count))
  end

  local address
  for _, volume in ipairs(mounted) do
    if volume.start == entry.start and volume.count == entry.count then address = volume.address end
  end
  if not address then
    if assert(disk.drive.readSector(entry.start)):sub(1, 4) == "OCF1" then
      address = assert(storage.mount(entry.start, entry.count))
    else
      -- Native formatting verifies the entire range and refuses to erase existing bytes.
      address = assert(storage.format(entry.start, entry.count, "OpenOS"))
    end
  end
  local target = assert(component.proxy(address))
  assert(target.spaceUsed() == 0, "target is not empty")

  local copied = 0
  local function copy(from, to)
    local input, output
    local ok, err = pcall(function()
      input = assert(source.open(from, "r"))
      output = assert(target.open(to, "w"))
      while true do
        local bytes, reason = source.read(input, 2048)
        if not bytes then
          assert(not reason, reason)
          break
        end
        assert(target.write(output, bytes))
      end
    end)
    if input then source.close(input) end
    if output then target.close(output) end
    assert(ok, err)
    copied = copied + 1
    progress(copied, files, from)
  end

  print("Installing OpenOS...")
  for _, path in ipairs(entries) do
    if path:sub(-1) == "/" then
      assert(target.makeDirectory(path))
    else
      copy(path, path)
    end
  end
  -- The EEPROM must not boot an interrupted copy.
  local staging, suffix = "/.init.tmp", 0
  while target.exists(staging) do
    suffix = suffix + 1
    staging = "/.init.tmp" .. suffix
  end
  copy("/init.lua", staging)
  assert(target.rename(staging, "/init.lua"))
  local ok, reason = computer.setBootAddress(address)
  assert(ok, reason or "could not set boot address")
  print("Installation complete! Run reboot to boot from the hard drive.")
end

local args, flags = require("shell").parse(...)
local target = flags.drive
flags.drive = nil
local usage = [[Usage: install         Partition and format a blank hard drive
       install INDEX   Use an empty partition (0 for an unpartitioned drive)
Use --drive=ADDRESS with a unique drive prefix from fdisk drives.]]
-- shell.parse treats negative indices as flags. Never let an invalid disk
-- request fall through to the interactive mounted-filesystem installer.
local switches = {h = true, help = true, u = true, update = true, nosetlabel = true,
  nolabelset = true, nosetboot = true, noboot = true, noreboot = true}
local parameters = {from = true, to = true, fromDir = true, root = true, toDir = true}
for key, value in pairs(flags) do
  if not (switches[key] and value == true or parameters[key] and type(value) == "string" or key == "label") then
    io.stderr:write(usage .. "\n")
    return 1
  end
end
if flags.help or flags.h then
  print(usage)
  if flags.h then return end
elseif target or component.isAvailable("storage") and (#args == 0 and not next(flags) or args[1] and args[1]:match("^%d+$")) then
  if #args > 1 or next(flags) or args[1] and not args[1]:match("^%d+$") then
    io.stderr:write(usage .. "\n")
    return 1
  end
  local ok, reason = pcall(installDisk, args[1], target)
  if not ok then
    if io.stdout.tty and require("tty").getCursor() > 1 then io.write("\n") end
    io.stderr:write("install: " .. tostring(reason) .. "\n")
    return 1
  end
  return
end

local options

do
  local basic, reason = loadfile("/lib/core/install_basics.lua", "bt", _G)
  if not basic then
    io.stderr:write("failed to load install: " .. tostring(reason) .. "\n")
    return 1
  end
  options, reason = basic(...)
  if reason then
    io.stderr:write("install: " .. reason .. "\n")
    return 1
  end
end

if not options then
  return
end

if computer.freeMemory() < 50000 then
  print("Low memory, collecting garbage")
  for i = 1, 20 do
    os.sleep(0)
  end
end

local transfer = require("tools/transfer")
for _, inst in ipairs(options.cp_args) do
  local ec = transfer.batch(table.unpack(inst))
  if ec ~= nil and ec ~= 0 then
    return ec
  end
end

if options.setlabel then
  pcall(options.target.dev.setLabel, options.label)
end

if options.setboot then
  local address = options.target.dev.address
  local ok, reason = computer.setBootAddress(address)
  if not ok then
    io.stderr:write("install: " .. (reason or "could not set boot address") .. "\n")
    return 1
  end
  print("Boot address set to " .. address)
end

print("Installation complete!")

if options.reboot then
  io.write("Reboot now? [Y/n] ")
  if ((io.read() or "n") .. "y"):match("^%s*[Yy]") then
    print("\nRebooting now!\n")
    computer.shutdown(true)
  end
end

print("Returning to shell.\n")
