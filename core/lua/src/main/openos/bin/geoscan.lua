local component = require("component")
local mode, cutoff = ...
local port, tag = 4732, "geoscan1"
local sending, receiving = mode == "send", mode == "receive"
local minimum = tonumber(sending and (cutoff or "0") or mode or "0")
if not receiving and (not minimum or minimum < 0) then
  print("Usage: geoscan [send] [minimum hardness] | geoscan receive")
  return
end

local h, modem
if not sending then h = assert(component.hologram, "Connect a hologram projector") end
if sending or receiving then modem = assert(component.modem, "Install a modem") end

-- A 16-block cube fits in one modem packet, with one byte per reading.
local data
if receiving then
  local event = require("event")
  local opened, reason = modem.open(port)
  assert(opened ~= nil, reason)
  print("Waiting for a scan on port " .. port)
  local ok, name, _, _, _, _, _, bytes = pcall(event.pull, 60, "modem_message", modem.address, nil, port, nil, tag)
  if opened then modem.close(port) end
  assert(ok, name)
  assert(name, "Scan timed out")
  assert(type(bytes) == "string" and #bytes == 4096 and not bytes:find("[^%z\1-\3]"), "Invalid scan")
  data = bytes
else
  local g = assert(component.geolyzer, "Connect a Geolyzer")
  print("Scanning 16 x 16 x 16...")
  local blocks = {}
  for x = 0, 15, 4 do
    for z = 0, 15, 4 do
      for y = 0, 15, 4 do
        local scan = assert(g.scan(x - 8, z - 8, y - 12, 4, 4, 4, true))
        for i = 0, 63 do
          local v = scan[i + 1]
          local color = 0
          if v > 0 and v >= minimum then
            color = v >= 2.5 and 3 or v >= 1.2 and 2 or 1
          end
          local column = (x + i % 4) * 16 + z + math.floor(i / 4) % 4
          blocks[column * 16 + y + math.floor(i / 16) + 1] = string.char(color)
        end
      end
    end
  end
  data = table.concat(blocks)
  if sending then
    assert(modem.broadcast(port, tag, data))
    print("Scan broadcast on port " .. port)
    return
  end
end

local mono = h.maxDepth() == 1
if mono then data = data:gsub("[\2\3]", "\1") end
-- Center the 16 x 16 footprint in the 48 x 48 display. Y varies fastest.
local image = {}
local blank = string.rep("\0", 32)
local padding = string.rep("\0", 16)
for x = 0, 47 do
  for z = 0, 47 do
    local column = blank
    if x >= 16 and x < 32 and z >= 16 and z < 32 then
      local offset = ((x - 16) * 16 + z - 16) * 16
      column = data:sub(offset + 1, offset + 16) .. padding
    end
    image[#image + 1] = column
  end
end
h.setPaletteColor(1, 0x22ddff)
if not mono then
  h.setPaletteColor(2, 0x39ff91)
  h.setPaletteColor(3, 0xffbc37)
end
h.setRaw(table.concat(image))
print(mono and "Scan projected" or "Hardness: cyan < 1.2, green < 2.5, gold >= 2.5")
