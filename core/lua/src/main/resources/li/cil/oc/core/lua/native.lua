-- Only this bootstrap sees the debug hooks, persistence controls and Java bridge.
local host, boot, environment, secret, seed = ...
eris.settings("spkey", secret)
local setmeta, getmeta = debug.setmetatable, getmetatable
local sethook, traceback, raise = debug.sethook, debug.traceback, error
-- A single counter for the whole VM. Per-thread counters forget work when a short coroutine exits.
local remaining = 250
local function deadline()
  remaining = remaining - 1
  if remaining > 0 then return end
  remaining = 250
  local status = host("count")
  if status > 0 then
    if status == 2 then remaining = 1 end
    raise("too long without yielding", 0)
  end
end
local function watch(thread) sethook(thread, deadline, "", 1) end
local perms, inverse = {}, {}
local function permanent(name, fn)
  perms[fn], inverse[name] = name, fn
end
-- Persist mutable library tables and globals. Only host functions are permanent.
for name, value in pairs(_G) do
  if type(value) == "function" then permanent(name, value)
  elseif type(value) == "table" and value ~= _G then
    for k, fn in pairs(value) do
      if type(fn) == "function" then permanent(name.."."..k, fn) end
    end
  end
end
permanent("host",host)
permanent("deadline",deadline)
permanent("ipairs_iter",ipairs({}))
permanent("utf8_iter",utf8.codes(""))
local pack, unpack = table.pack, table.unpack
local resume, status, gethook = coroutine.resume, coroutine.status, debug.gethook
function coroutine.resume(thread, ...)
  -- Restored children need their native hook reattached.
  if status(thread) == "suspended" and not gethook(thread) then watch(thread) end
  return resume(thread, ...)
end
local rawload = load
function load(source, name, mode, env)
  return rawload(source, name, "t", env or _G)
end
loadstring, _G.unpack = load, table.unpack
dofile, loadfile, print, collectgarbage, string.dump = nil, nil, nil, nil, nil
local persistence = eris
eris, debug = nil, nil
_VERSION = "Lua 5.3"
local pause
local yieldable = coroutine.isyieldable
local function api(names)
  local result = {}
  for name in names:gmatch("%S+") do
    result[name] = function(...)
      if pause and yieldable() and host("sliceDue") then pause("slice") end
      return host(name, ...)
    end
  end
  return result
end
computer = api("address uptime pushSignal totalMemory freeMemory")
computer.installScheduler = function(suspend) pause = suspend end
component = api("list methods doc")
if environment then
  debug = {traceback=traceback}
  computer.processor = function() return host("processor") end
  computer.tmpAddress = function() return host("tmpAddress") end
  os = api("time clock calendar")
  unicode = api("upper lower")
end
-- Darwin's process locale may classify UTF-8 continuation bytes as controls.
local format = string.format
function string.format(fmt, value, ...)
  if fmt == "%q" and type(value) == "string" and utf8.len(value) then
    return '"' .. value:gsub('[%z\1-\31\127"\\]', function(c)
      if c == '"' or c == '\\' or c == '\n' then return '\\' .. c end
      return format("\\%03d", c:byte())
    end) .. '"'
  end
  return format(fmt, value, ...)
end
-- Lua 5.3's gmatch iterator owns an opaque C buffer that Eris cannot save.
local find, sub = string.find, string.sub
function string.gmatch(s, pattern)
  if sub(pattern, 1, 1) == "^" then pattern = "%"..pattern end
  local pos, last = 1
  return function()
    while pos <= #s + 1 do
      local match = pack(find(s, pattern, pos))
      if not match[1] then return end
      if match[2] ~= last then
        last, pos = match[2], match[2] + 1
        if match.n == 2 then return sub(s, match[1], last) end
        return unpack(match, 3, match.n)
      end
      pos = pos + 1
    end
  end
end
-- Lua 5.3 uses the process RNG. Keep a private xorshift64* state in the saved closure.
local integer, check = math.tointeger, assert
function math.randomseed(n)
  seed = check(integer(n), "integer seed expected")
  if seed == 0 then seed = 1 end
end
function math.random(low, high)
  seed = seed ~ (seed >> 12)
  seed = seed ~ (seed << 25)
  seed = seed ~ (seed >> 27)
  local sample = (seed * 2685821657736338717) >> 11
  if low == nil then return sample / 2^53 end
  if high == nil then low, high = 1, low end
  low, high = integer(low), integer(high)
  check(low and high and high >= low and high-low+1 > 0, "invalid random interval")
  return low + sample % (high-low+1)
end
local start = assert(load(boot, "=boot"))
local setup = environment and assert(load(environment, "=OpenOS"))
local function save(...)
  return persistence.persist(perms, {getmeta(""), pack(...), remaining})
end
local function restore(data)
  local restored = persistence.unpersist(inverse, data)
  remaining = restored[3] or 250
  setmeta("", restored[1])
  local values = restored[2]
  watch(values[1])
  return unpack(values, 1, values.n)
end
return coroutine.create(function(...) return pcall(start, ...) end), setup, watch, save, restore
