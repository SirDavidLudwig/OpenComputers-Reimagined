local component, computer = component, computer
local root = coroutine.running()
local resume, running, suspend = coroutine.resume, coroutine.running, coroutine.yield
local host = {}
-- Carry host calls through process coroutines without consuming ordinary Lua yields.
local function yield(...)
  if running() == root then return suspend(...) end
  return suspend(host, ...)
end
computer.installScheduler(yield)
computer.installScheduler = nil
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
local function call(address, method, ...)
  return checked(yield("invoke", address, method, ...))
end
-- Keep keys as encoded strings across VM suspension. Java validates each key on use.
local function key(bytes, kind)
  return {
    serialize = function() return bytes end,
    isPublic = function() return kind == "ec-public" end,
    keyType = function() return kind end
  }
end
component.invoke = function(address, method, ...)
  if (method == "request" or method == "connect") and component.type(address) == "internet" then
    local id, reason = call(address, method, ...)
    if not id then return nil, reason end
    local handle = {id = function() return id end}
    for _, op in ipairs({"read", "finishConnect", "close", method == "request" and "response" or "write"}) do
      handle[op] = function(...) return call(address, op, id, ...) end
    end
    return handle
  elseif method == "setBundledOutput" and select("#", ...) == 1 and type(...) == "table" then
    -- The host call bridge accepts flat tables. Validate all indices before merging sides.
    local channels = {}
    for side, values in pairs(...) do
      assert(type(side) == "number" and side % 1 == 0 and side >= 0 and side < 6, "invalid side")
      for color, value in pairs(values) do
        assert(type(color) == "number" and color % 1 == 0 and color >= 0 and color < 16, "invalid color")
        channels[16 * side + color] = value
      end
    end
    return call(address, method, channels)
  elseif method == "generateKeyPair" then
    local pub, priv = call(address, method, ...)
    return key(pub, "ec-public"), key(priv, "ec-private")
  elseif method == "deserializeKey" then
    return key(call(address, method, ...), select(2, ...))
  elseif method == "ecdsa" then
    local data, k, signature = ...
    return call(address, method, data, k.serialize(), signature)
  elseif method == "ecdh" then
    local priv, pub = ...
    return call(address, method, priv.serialize(), pub.serialize())
  end
  return call(address, method, ...)
end
local invoke, address = component.invoke, computer.address
computer.beep = function(...) return invoke(address(), "beep", ...) end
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
