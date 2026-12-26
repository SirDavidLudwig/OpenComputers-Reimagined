-- Only this bootstrap sees the debug hooks, persistence controls and Java bridge.
local host, boot, environment, secret, seed, patterns = ...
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
computer = api("address uptime energy maxEnergy pushSignal totalMemory freeMemory")
computer.installScheduler = function(suspend) pause = suspend end
component = api("list methods doc")
if environment then
  debug = {traceback=traceback}
  computer.devices = api("devices").devices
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
-- Old images refer to the C functions by their public names. Resolve those
-- references to the guarded functions, including captured method aliases.
for _, name in ipairs({"find", "match", "gsub", "gmatch"}) do
  permanent("native."..name, string[name])
end
assert(load(patterns, "=patterns"))()
for _, name in ipairs({"find", "match", "gsub", "gmatch"}) do
  permanent("string."..name, string[name])
end
do
  local type, rawget, rawset, pcall, select = type, rawget, rawset, pcall, select
  local integer, maxint = math.tointeger, math.maxinteger
  local function guard(lib, key, name, wrapper)
    permanent("native."..name, lib[key])
    lib[key] = wrapper
    permanent(name, wrapper)
  end

  -- Lua disables instruction hooks in finalizers. As in OC, keep the guest
  -- metatable intact without registering the table for finalization.
  local assign = setmetatable
  guard(_G, "setmetatable", "setmetatable", function(t, mt)
    if type(mt) ~= "table" or rawget(mt, "__gc") == nil then return assign(t, mt) end
    local gc = rawget(mt, "__gc")
    rawset(mt, "__gc", nil)
    local ok, result = pcall(assign, t, mt)
    rawset(mt, "__gc", gc)
    if not ok then raise(result, 2) end
    return result
  end)

  -- Repeating zero bytes never hits the allocator limit.
  local rep = string.rep
  guard(string, "rep", "string.rep", function(s, n, separator)
    if s == "" and (separator == nil or separator == "") and integer(n) then return "" end
    return rep(s, n, separator)
  end)

  -- Sparse ranges and virtual lengths can be much larger than the Lua heap.
  local move, insert, remove, sort = table.move, table.insert, table.remove, table.sort
  local function shift(t, first, last, dest, target)
    first, last, dest = integer(first), integer(last), integer(dest)
    if not first or not last or not dest then raise("integer expected", 2) end
    if last < first or (last - first >= 0 and last - first < 256) then
      return move(t, first, last, dest, target)
    end
    local span = last - first
    if span < 0 or span == maxint or dest > maxint - span then raise("invalid move range", 2) end
    if target == nil then target = t end
    if dest > first and dest <= last and t == target then
      for offset = span, 0, -1 do target[dest + offset] = t[first + offset] end
    else
      for offset = 0, span do target[dest + offset] = t[first + offset] end
    end
    return target
  end
  guard(table, "move", "table.move", shift)
  guard(table, "insert", "table.insert", function(t, ...)
    if select("#", ...) ~= 2 or (getmeta(t) == nil and #t < 256) then return insert(t, ...) end
    local pos, value = ...
    local n = integer(#t)
    pos = integer(pos)
    if not n or not pos or pos < 1 or pos > n+1 then raise("position out of bounds", 2) end
    if pos <= n then shift(t, pos, n, pos+1) end
    t[pos] = value
  end)
  guard(table, "remove", "table.remove", function(t, pos)
    if pos == nil or (getmeta(t) == nil and #t < 256) then return remove(t, pos) end
    local n = integer(#t)
    pos = integer(pos)
    if not n or not pos or (pos ~= n and (pos < 1 or pos-1 > n)) then raise("position out of bounds", 2) end
    local value = t[pos]
    if pos < n then shift(t, pos+1, n, pos); pos = n end
    t[pos] = nil
    return value
  end)
  local function less(a, b) return a < b end
  guard(table, "sort", "table.sort", function(t, compare)
    if compare == nil then return sort(t, less) end
    if type(compare) ~= "function" then return sort(t, compare) end
    return sort(t, function(a, b) return compare(a, b) end)
  end)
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
