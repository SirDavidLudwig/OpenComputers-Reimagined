-- OCPT v1 occupies sector 1. Eight fixed slots hold big-endian, one-based
-- (start, count) pairs. Empty slots are zero. The last four bytes are the
-- Adler-32 of the preceding bytes, including the zero padding.
local component = require("component")
local partition = {}
local header, slots = "OCPT\1", 8
partition.slots = slots

local function checksum(data)
  local a, b = 1, 0
  for i = 1, #data do
    a = (a + data:byte(i)) % 65521
    b = (b + a) % 65521
  end
  return string.pack(">I2I2", b, a)
end

local function overlaps(entries, start, count)
  for _, entry in pairs(entries) do
    if start < entry.start + entry.count and entry.start < start + count then
      return true
    end
  end
end

local function validate(disk, start, count)
  if start < 2 or count < 1 or start > disk.sectors - count + 1 then
    return nil, "partition outside usable sectors"
  end
  if overlaps(disk.entries, start, count) then
    return nil, "partition would overlap an existing partition"
  end
  return true
end

-- Never choose a destructive target by component enumeration order.
function partition.selectDrive(prefix)
  if prefix ~= nil and (type(prefix) ~= "string" or prefix == "") then
    return nil, "expected --drive=ADDRESS"
  end
  local selected
  for address in component.list("storage", true) do
    local storage = component.proxy(address)
    if not prefix or storage.getDrive():sub(1, #prefix) == prefix then
      if selected then return nil, "multiple drives, use fdisk drives and --drive=ADDRESS" end
      selected = storage
    end
  end
  if not selected then return nil, prefix and "no such drive" or "no storage device" end
  return partition.read(selected)
end

function partition.read(storage)
  if not storage then
    if not component.isAvailable("storage") then return nil, "no storage device" end
    storage = component.storage
  end
  local drive, reason = component.proxy(storage.getDrive())
  if not drive then return nil, reason end
  local raw, err = drive.readSector(1)
  if not raw then return nil, err end
  local disk = {storage = storage, drive = drive, entries = {}, raw = raw,
    sectors = math.floor(drive.getCapacity() / drive.getSectorSize())}
  if raw:sub(1, 4) ~= "OCPT" then
    if raw == string.rep("\0", #raw) then
      disk.kind = "blank"
    elseif raw:sub(1, 4) == "OCF1" then
      disk.kind = "filesystem"
    else
      disk.kind = "unrecognized"
    end
    return disk
  end
  if raw:sub(1, #header) ~= header then return nil, "unsupported partition table version" end
  if checksum(raw:sub(1, -5)) ~= raw:sub(-4) then return nil, "corrupt partition table" end
  disk.kind = "table"
  for i = 1, slots do
    local start, count = string.unpack(">I4I4", raw, #header + 1 + 8 * (i - 1))
    if start ~= 0 or count ~= 0 then
      local ok, err = validate(disk, start, count)
      if not ok then return nil, "corrupt partition table: " .. err end
      disk.entries[i] = {start = start, count = count}
    end
  end
  return disk
end

local function save(disk, index, replacement)
  local raw = header
  for i = 1, slots do
    local entry = disk.entries[i]
    if i == index then entry = replacement end
    raw = raw .. string.pack(">I4I4", entry and entry.start or 0, entry and entry.count or 0)
  end
  raw = raw .. string.rep("\0", #disk.raw - #raw - 4)
  raw = raw .. checksum(raw)
  local current, err = disk.drive.readSector(1)
  if not current then return nil, err end
  if current ~= disk.raw then return nil, "partition table changed" end
  local ok, reason = disk.drive.writeSector(1, raw)
  if not ok then return nil, reason end
  disk.raw, disk.kind = raw, "table"
  if index then disk.entries[index] = replacement end
  return true
end

function partition.init(disk)
  if disk.kind == "table" then return nil, "partition table already exists" end
  if disk.kind ~= "blank" then return nil, "refusing to overwrite " .. disk.kind .. " data" end
  return save(disk)
end

-- Never coerce a fractional or exponential argument to a different index,
-- especially index zero (the entire drive).
local function integer(value)
  if type(value) == "string" and not value:match("^%d+$") then return nil end
  local n = tonumber(value)
  if n and n >= 0 and n % 1 == 0 then return n end
end

function partition.add(disk, count, start)
  if disk.kind ~= "table" then return nil, "no partition table, run fdisk init first" end
  count = integer(count)
  if not count or count < 1 or start and not integer(start) then return nil, "expected positive sector numbers" end
  local slot, ordered = nil, {}
  for i = 1, slots do
    if disk.entries[i] then
      ordered[#ordered + 1] = disk.entries[i]
    elseif not slot then
      slot = i
    end
  end
  if not slot then return nil, "partition table full" end
  local mounted = disk.storage.volumes()
  if not start then
    for _, entry in ipairs(mounted) do ordered[#ordered + 1] = entry end
    table.sort(ordered, function(a, b) return a.start < b.start end)
    start = 2
    for _, entry in ipairs(ordered) do
      if count <= entry.start - start then break end
      start = math.max(start, entry.start + entry.count)
    end
    if count > disk.sectors - start + 1 then return nil, "no free range large enough" end
  else
    start = tonumber(start)
  end
  local ok, reason = validate(disk, start, count)
  if not ok then return nil, reason end
  if overlaps(mounted, start, count) then return nil, "range is mounted" end
  ok, reason = save(disk, slot, {start = start, count = count})
  if ok then return slot end
  return nil, reason
end

function partition.delete(disk, index)
  index = integer(index)
  local entry = disk.entries[index]
  if not entry then return nil, "no such partition" end
  if overlaps(disk.storage.volumes(), entry.start, entry.count) then return nil, "partition is mounted" end
  return save(disk, index)
end

function partition.range(disk, index)
  index = integer(index)
  if index == 0 then
    if disk.kind == "table" then return nil, "disk has a partition table" end
    return {start = 1, count = disk.sectors}
  end
  if not disk.entries[index] then return nil, "no such partition" end
  return disk.entries[index]
end

-- Let OpenOS's ordinary component_added handler mount each newly attached
-- filesystem. An unknown format belongs to its own driver.
function partition.discover(storage)
  local disk, reason = partition.read(storage)
  if not disk then return nil, reason end
  if disk.kind ~= "table" and disk.kind ~= "filesystem" then return end
  local mounted = storage.volumes()
  for i = 0, slots do
    local entry = partition.range(disk, i)
    if entry and not overlaps(mounted, entry.start, entry.count) then
      local raw, err = disk.drive.readSector(entry.start)
      if not raw then return nil, err end
      if raw:sub(1, 4) == "OCF1" then storage.mount(entry.start, entry.count) end
    end
  end
end

return partition
