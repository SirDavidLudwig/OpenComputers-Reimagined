local component, computer = component, computer

function checkArg(index, value, ...)
  local kind = type(value)
  for i = 1, select("#", ...) do
    if kind == select(i, ...) then return end
  end
  error("bad argument #" .. index .. " (" .. table.concat({...}, " or ") .. " expected, got " .. kind .. ")", 3)
end

function computer.getProgramLocations() return {} end
function computer.addUser() return nil, "user management unavailable" end
function computer.removeUser() return false end
function computer.beep() return false end
local processor = computer.processor
computer.processor = nil
-- Eris can reorder hash keys while lshw is suspended between rows.
local function devicePairs(devices)
  local keys, index = {}, 0
  for id in next, devices do keys[#keys + 1] = id end
  return function()
    index = index + 1
    local id = keys[index]
    if id then return id, devices[id] end
  end
end
function computer.getDeviceInfo()
  local devices = {[computer.address()] = processor()}
  for id, kind in component.list() do
    devices[id] = {class=kind, description=kind, product=kind, vendor="OpenComputers"}
  end
  return setmetatable(devices, {__pairs = devicePairs})
end

local calendar = os.calendar
os.calendar = nil
function os.date(format, time)
  local t = calendar(time or os.time())
  format = (format or "%c"):gsub("^!", "")
  if format == "*t" then return t end
  local date = string.format("%04d-%02d-%02d", t.year, t.month, t.day)
  local clock = string.format("%02d:%02d:%02d", t.hour, t.min, t.sec)
  local fields = {F=date, T=clock, c=date.." "..clock, Y=date:sub(1,4), m=date:sub(6,7),
    d=date:sub(9,10), H=clock:sub(1,2), M=clock:sub(4,5), S=clock:sub(7,8), ["%"]="%"}
  return (format:gsub("%%(.)", fields))
end

-- TextScreen stores one Unicode code point per cell.
local unicode = unicode
unicode.char = utf8.char
-- For binary output, preserve the byte offsets used by the terminal parser.
function unicode.len(s) return utf8.len(s) or #s end
unicode.wlen = unicode.len
function unicode.charWidth(s) return #s > 0 and 1 or 0 end
function unicode.isWide() return false end
function unicode.sub(s, i, j)
  local len = utf8.len(s)
  if not len then return s:sub(i, j) end
  j = j or len
  i = math.max(1, i < 0 and len + i + 1 or i)
  j = math.min(len, j < 0 and len + j + 1 or j)
  if i > j then return "" end
  return s:sub(utf8.offset(s, i), utf8.offset(s, j + 1) - 1)
end
function unicode.wtrunc(s, width)
  return unicode.sub(s, 1, math.max(0, width - 1))
end
