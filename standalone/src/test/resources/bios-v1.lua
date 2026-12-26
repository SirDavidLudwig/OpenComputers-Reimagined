local computer = computer
local eeprom = component.proxy(...)
computer.getBootAddress = function() return eeprom.getData() end
computer.setBootAddress = function(address)
  eeprom.setData(address or "")
  return computer.getBootAddress() == (address or "")
end

local drives = component.list("filesystem", true)
local preferred = computer.getBootAddress()
local candidates = {}
for address in pairs(drives) do
  if address ~= preferred then candidates[#candidates + 1] = address end
end
table.sort(candidates)
if drives[preferred] then table.insert(candidates, 1, preferred) end

for _, address in ipairs(candidates) do
  local disk = component.proxy(address)
  if disk.exists("/init.lua") and not disk.isDirectory("/init.lua") then
    local file = assert(disk.open("/init.lua", "r"))
    local chunks = {}
    while true do
      local bytes, reason = disk.read(file, 2048)
      if not bytes then
        disk.close(file)
        if reason then error(reason) end
        break
      end
      chunks[#chunks + 1] = bytes
    end
    local init = assert(loadstring(table.concat(chunks), "=/init.lua"))
    if address ~= preferred then computer.setBootAddress(address) end
    return init()
  end
end
error("No bootable filesystem")
