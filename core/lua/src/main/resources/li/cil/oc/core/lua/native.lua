-- Only this bootstrap sees the debug hooks, persistence controls and Java bridge.
local host, boot, environment = ...
local sethook, traceback = debug.sethook, debug.traceback
local function deadline()
  local status = host("count")
  if status > 0 then
    if status == 2 then sethook(deadline, "", 1) end
    error("too long without yielding", 0)
  end
end
local function watch(thread) sethook(thread, deadline, "", 250) end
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
permanent("ipairs_iter",ipairs({}))
permanent("utf8_iter",utf8.codes(""))
local pack, unpack = table.pack, table.unpack
local resume = coroutine.resume
function coroutine.resume(thread, ...)
  watch(thread)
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
local function api(names)
  local result = {}
  for name in names:gmatch("%S+") do
    result[name] = function(...) return host(name, ...) end
  end
  return result
end
computer = api("address uptime pushSignal totalMemory freeMemory")
component = api("list methods doc")
if environment then
  debug = {traceback=traceback}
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
local start = assert(load(boot, "=boot"))
local setup = environment and assert(load(environment, "=OpenOS"))
local function save(...)
  return persistence.persist(perms, pack(...))
end
local function restore(data)
  local values = persistence.unpersist(inverse, data)
  watch(values[1])
  return unpack(values, 1, values.n)
end
return coroutine.create(function(...) return pcall(start, ...) end), setup, watch, save, restore
