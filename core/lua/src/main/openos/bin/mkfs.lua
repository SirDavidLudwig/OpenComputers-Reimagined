local partition = require("partition")
local args, opts = require("shell").parse(...)
local usage = [[
Usage: mkfs INDEX [LABEL] [-f]
Format and mount an OCF1 filesystem. Use fdisk to list partition indices.
Index 0 selects the entire unpartitioned drive.
-f, --force   Erase all existing data in the selected range.
Use --drive=ADDRESS with a unique drive prefix from fdisk drives.
]]

local function run()
  if opts.h or opts.help then return usage end
  if #args < 1 or #args > 2 then return nil, usage end
  local target = opts.drive
  opts.drive = nil
  for key, value in pairs(opts) do
    if (key ~= "f" and key ~= "force") or value ~= true then return nil, usage end
  end
  local disk, reason = partition.selectDrive(target)
  if not disk then return nil, reason end
  local entry, err = partition.range(disk, args[1])
  if not entry then return nil, err end
  local force = opts.f or opts.force or false
  local address, why = disk.storage.format(entry.start, entry.count, args[2], force)
  if not address then
    if not force and why:find("force") then why = why .. " (-f)" end
    return nil, why
  end
  return "Formatted and mounted " .. address
end

local ok, message, reason = pcall(run)
if not ok or not message then
  io.stderr:write("mkfs: ", tostring(ok and reason or message), "\n")
  os.exit(1)
end
print(message)
