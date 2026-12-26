local partition = require("partition")
local args, opts = require("shell").parse(...)
local action = args[1] or "list"
local usage = [[
Usage: fdisk [list]                    Show sector ranges
       fdisk init                      Initialize a blank partition table
       fdisk add COUNT [START]         Reserve sectors (first fit by default)
       fdisk delete INDEX --force      Remove entry, leaving its data intact
       fdisk mount INDEX               Attach an OCF1 filesystem
       fdisk unmount INDEX             Release a filesystem for raw access
Sector 1 holds the table. Index 0 selects a whole unpartitioned drive.
Use mkfs to format a range. Use mount to see OpenOS mount points.
Use --drive=ADDRESS with a unique drive prefix from fdisk drives.
]]

local function mounted(volumes, entry)
  for _, volume in ipairs(volumes) do
    if volume.start == entry.start and volume.count == entry.count then return volume.address end
  end
end

local function run()
  if opts.h or opts.help then return usage end
  local target = opts.drive
  opts.drive = nil
  for key, value in pairs(opts) do
    if action ~= "delete" or key ~= "force" or value ~= true then return nil, usage end
  end
  if action == "drives" and #args == 1 and not target then
    local component = require("component")
    for address in component.list("storage", true) do
      local drive = component.proxy(address).getDrive()
      print(drive, component.invoke(drive, "getCapacity"), "bytes")
    end
    return true
  end
  local disk, reason = partition.selectDrive(target)
  if not disk then return nil, reason end
  local storage = disk.storage
  if action == "list" and #args <= 1 then
    print(string.format("%d sectors of %d bytes", disk.sectors, disk.drive.getSectorSize()))
    if disk.kind ~= "table" then print("No partition table (" .. disk.kind .. ")") end
    local volumes = storage.volumes()
    print("Index  Start  Count  Mounted filesystem")
    for i = 0, partition.slots do
      local entry = partition.range(disk, i)
      if entry then
        print(string.format("%d  %d  %d  %s", i, entry.start, entry.count, mounted(volumes, entry) or "-"))
      end
    end
    return true
  elseif action == "init" and #args == 1 then
    local ok, err = partition.init(disk)
    return ok and "Initialized partition table", err
  elseif action == "add" and (#args == 2 or #args == 3) then
    local index, err = partition.add(disk, args[2], args[3])
    return index and "Added partition " .. index, err
  elseif action == "delete" and #args == 2 then
    if not opts.force then return nil, "deleting a partition requires --force" end
    local ok, err = partition.delete(disk, args[2])
    return ok and "Deleted partition " .. args[2], err
  elseif (action == "mount" or action == "unmount") and #args == 2 then
    local entry, err = partition.range(disk, args[2])
    if not entry then return nil, err end
    if action == "mount" then
      local address, why = storage.mount(entry.start, entry.count)
      return address and "Mounted " .. address, why
    end
    local address = mounted(storage.volumes(), entry)
    if not address then return nil, "partition not mounted" end
    if address == require("filesystem").get("/").address then
      return nil, "cannot unmount the root filesystem"
    end
    local ok, why = storage.unmount(entry.start)
    return ok and "Unmounted", why
  end
  return nil, usage
end

local ok, message, reason = pcall(run)
if not ok or not message then
  io.stderr:write("fdisk: ", tostring(ok and reason or message), "\n")
  os.exit(1)
elseif message ~= true then
  print(message)
end
