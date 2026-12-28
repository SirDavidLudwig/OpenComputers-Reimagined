local component = require("component")
local args, opts = require("shell").parse(...)
local usage = [[Usage: raid [status | create LEVEL [BAY ...] | rebuild BAY [MEMBER] | scrub]
Levels: jbod, 0, 1, 5, 6, 10. Creation requires blank disks.
Use --controller=ADDRESS to select a controller by prefix.]]

local function run()
  if opts.h or opts.help then return print(usage) end
  local selected
  for address in component.list("raid", true) do
    if not opts.controller or address:sub(1, #opts.controller) == opts.controller then
      assert(not selected, "multiple controllers, use --controller=ADDRESS")
      selected = address
    end
  end
  local r = component.proxy((assert(selected, "no RAID controller")))
  local action = args[1] or "status"
  if action == "create" and args[2] then
    local bays = {}
    for i = 3, #args do bays[i-2] = assert(tonumber(args[i]), usage) end
    if #bays == 0 then r.create(args[2]) else r.create(args[2], bays) end
  elseif action == "rebuild" and #args >= 2 and #args <= 3 then
    local bay = assert(tonumber(args[2]), usage)
    if args[3] then r.rebuild(bay, (assert(tonumber(args[3]), usage))) else r.rebuild(bay) end
  elseif action == "scrub" and #args == 1 then
    r.scrub()
  elseif action ~= "status" or #args > 1 then
    error(usage, 0)
  end

  local status = r.getStatus()
  print(("RAID %s %s  %d bytes"):format(r.getLevel(), status, r.getCapacity()))
  if status == "rebuilding" or status == "scrubbing" then
    print(("Progress %.1f%%"):format(100 * r.getRebuildProgress()))
  end
  if r.getErrors() > 0 then print("Mismatched stripes: " .. r.getErrors()) end
  local drive = r.getDrive()
  if drive then print("Drive " .. drive) end
  for _, disk in ipairs(r.getDisks()) do
    print(("%d  %s  %s  member %d"):format(disk.slot, disk.id:sub(1, 8), disk.status, disk.member))
  end
end

local ok, reason = pcall(run)
if not ok then
  io.stderr:write("raid: ", tostring(reason), "\n")
  os.exit(1)
end
