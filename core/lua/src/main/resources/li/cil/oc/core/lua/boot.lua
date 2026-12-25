local component, computer = component, computer
-- Guard bulk operations before Cobalt allocates their backing arrays.
local reserve = computer.reserve
computer.reserve = nil
local rep, unpack, concat = string.rep, table.unpack, table.concat
function string.rep(value, n, separator)
  if n > 1 then
    reserve(#tostring(value) * n + #tostring(separator or "") * (n - 1))
  end
  return rep(value, n, separator)
end
function table.unpack(t, first, last)
  first, last = first or 1, last or #t
  if last >= first then reserve((last - first + 1) * 8) end
  return unpack(t, first, last)
end
_G.unpack = table.unpack
function table.concat(t, sep, first, last)
  first, last = first or 1, last or #t
  local size = math.max(0, last - first) * #tostring(sep or "")
  local values = {}
  for i = first, last do
    local value = t[i]
    if type(value) ~= "string" and type(value) ~= "number" then error("invalid value in table.concat", 2) end
    size = size + #tostring(value)
    values[i - first + 1] = value
  end
  reserve(size)
  return concat(values, sep)
end

local root = coroutine.running()
local resume, running, suspend = coroutine.resume, coroutine.running, coroutine.yield
local host = {}
-- Carry host calls through process coroutines without consuming ordinary Lua yields.
local function yield(...)
  if running() == root then return suspend(...) end
  return suspend(host, ...)
end
function coroutine.resume(co, ...)
  local result = table.pack(resume(co, ...))
  while result[1] and result[2] == host do
    result = table.pack(resume(co, yield(table.unpack(result, 3, result.n))))
  end
  return table.unpack(result, 1, result.n)
end
function coroutine.wrap(fn)
  local co = coroutine.create(fn)
  return function(...)
    local result = table.pack(coroutine.resume(co, ...))
    if not result[1] then error(result[2], 2) end
    return table.unpack(result, 2, result.n)
  end
end

local list = component.list
component.list = function(filter, exact)
  local devices = list(filter, filter ~= nil and exact)
  local key
  return setmetatable(devices, {__call = function()
    key = next(devices, key)
    if key then return key, devices[key] end
  end})
end
computer.pullSignal = function(timeout)
  if timeout ~= nil and type(timeout) ~= "number" then error("expected timeout in seconds", 2) end
  return yield("pull", timeout)
end
computer.shutdown = function(reboot) yield("shutdown", reboot) end
local function checked(ok, ...)
  if not ok then error((...), 3) end
  return ...
end
component.invoke = function(address, method, ...)
  return checked(yield("invoke", address, method, ...))
end
component.type = function(address) return component.list()[address] end
component.proxy = function(address)
  local proxy = {address = address, type = assert(component.type(address), "no such component")}
  for method in pairs(component.methods(address)) do
    proxy[method] = function(...) return component.invoke(address, method, ...) end
  end
  return proxy
end
local firmware, chip, environment = ...
if environment then environment() end
return assert(loadstring(firmware, "=EEPROM"))(chip)
