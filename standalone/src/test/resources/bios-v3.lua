local computer = computer
local eeprom = component.proxy(...)
computer.getBootAddress = function() return eeprom.getData() end
computer.setBootAddress = function(address)
  local _, reason = eeprom.setData(address or "")
  if reason then return nil, reason end
  if computer.getBootAddress() ~= (address or "") then return nil, "could not set boot address" end
  return true
end

-- Validate the entire OCPT v1 table before mounting anything.
local function ranges(data, sectors)
  if data:sub(1, 4) == "OCF1" then return {{1, sectors}} end
  if data:sub(1, 5) ~= "OCPT\1" then return {} end
  local a, b = 1, 0
  for i = 1, 508 do
    a = (a + data:byte(i)) % 65521
    b = (b + a) % 65521
  end
  if data:sub(509) ~= string.pack(">I2I2", b, a) then return {} end
  local entries = {}
  for i = 6, 62, 8 do
    local start, count = string.unpack(">I4I4", data, i)
    if start ~= 0 or count ~= 0 then
      if start < 2 or count < 1 or start > sectors - count + 1 then return {} end
      for _, entry in ipairs(entries) do
        if start < entry[1] + entry[2] and entry[1] < start + count then return {} end
      end
      entries[#entries + 1] = {start, count}
    end
  end
  return entries
end

local mounted, readError = {}
local function discover(address)
  local storage = component.proxy(address)
  local drive = component.proxy(storage.getDrive())
  local sector, reason = drive.readSector(1)
  if not sector then
    readError = reason
    return
  end
  local entries = ranges(sector, drive.getCapacity() / drive.getSectorSize())
  local active = storage.volumes()
  for _, entry in ipairs(entries) do
    local id
    for _, volume in ipairs(active) do
      if volume.start == entry[1] and volume.count == entry[2] then id = volume.address end
    end
    id = id or storage.mount(entry[1], entry[2])
    if id then mounted[id] = true end
  end
end

local function sorted(kind)
  local ids = {}
  for id in component.list(kind, true) do ids[#ids + 1] = id end
  table.sort(ids)
  return ids
end

for _, id in ipairs(sorted("storage")) do pcall(discover, id) end

local function loadInit(address)
  local disk = component.proxy(address)
  local file = disk.open("/init.lua", "r")
  if not file then return end
  local chunks = {}
  while true do
    local ok, bytes, reason = pcall(disk.read, file, 2048)
    if not ok or not bytes then
      disk.close(file)
      if ok and not reason then return loadstring(table.concat(chunks), "=/init.lua") end
      if ok then readError = reason end
      return
    end
    chunks[#chunks + 1] = bytes
  end
end

local preferred = computer.getBootAddress()
local tmp = computer.tmpAddress and computer.tmpAddress()
local candidates, other = {}, {}
for _, id in ipairs(sorted("filesystem")) do
  if id ~= tmp then
    if id == preferred then table.insert(candidates, 1, id)
    elseif mounted[id] then candidates[#candidates + 1] = id
    else other[#other + 1] = id end
  end
end
for _, id in ipairs(other) do candidates[#candidates + 1] = id end

for _, address in ipairs(candidates) do
  local ok, init = pcall(loadInit, address)
  if ok and init then
    if address ~= preferred then assert(computer.setBootAddress(address)) end
    return init()
  end
end
error(readError or "No bootable filesystem")
