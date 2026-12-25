local component, computer = component, computer
if computer.reserve then
  -- Guard bulk operations before Cobalt allocates their backing arrays.
  local reserve, limit = computer.reserve, computer.totalMemory()
  computer.reserve = nil
  local tostring, type, tonumber, max, min = tostring, type, tonumber, math.max, math.min
  local rep, unpack, concat, move = string.rep, table.unpack, table.concat, table.move
  local pack, gsub, gmatch = string.pack, string.gsub, string.gmatch
  -- Both libraries allocate a result array indexed by byte position, even for UTF-8.
  local function range(fn)
    return function(s, first, last)
      if last ~= nil then
        local length = #tostring(s)
        first, last = tonumber(first or 1), tonumber(last)
        if first < 0 then first = length + 1 + first end
        if last < 0 then last = length + 1 + last end
        reserve(8 * max(0, min(length, last) - max(1, first) + 1))
      end
      return fn(s, first, last)
    end
  end
  string.byte, utf8.codepoint = range(string.byte), range(utf8.codepoint)
  local function copy(fn)
    return function(s)
      reserve(#tostring(s))
      return fn(s)
    end
  end
  string.reverse, string.upper, string.lower = copy(string.reverse), copy(string.upper), copy(string.lower)
  function string.rep(value, n, separator)
    n = tonumber(n)
    if n and n > 1 then
      reserve(#tostring(value) * n + #tostring(separator or "") * (n - 1))
    end
    return rep(value, n, separator)
  end
  function table.unpack(t, first, last)
    first, last = tonumber(first or 1), tonumber(last or #t)
    if last >= first then reserve((last - first + 1) * 8) end
    return unpack(t, first, last)
  end
  _G.unpack = table.unpack
  function table.move(t, first, last, dest, target)
    first, last = tonumber(first), tonumber(last)
    if last >= first then reserve((last - first + 1) * 8) end
    return move(t, first, last, dest, target)
  end
  function table.concat(t, sep, first, last)
    first, last = first or 1, last or #t
    local size = max(0, last - first) * #tostring(sep or "")
    -- Snapshot the values once so an __index handler cannot change the sizes after validation.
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
  local format, select = string.format, select
  function string.format(fmt, ...)
    local size, index = 0, 1
    for precision, code in gmatch(fmt, "%%[-+ #0%d]*([.%d]*)(.)") do
      if code ~= "%" then
        local value = select(index, ...)
        if type(value) == "string" and (code == "s" or code == "q") then
          local digits = precision ~= "" and tonumber(precision:sub(2))
          size = size + min(#value, digits or #value)
        end
        index = index + 1
      end
    end
    reserve(size)
    return format(fmt, ...)
  end
  function string.pack(fmt, ...)
    local size, index, align = 0, 1, false
    for code, width in gmatch(fmt, "(%a)(%d*)") do
      if align then
        align = false
      elseif code == "X" then
        align = true
      elseif code ~= "x" then
        if code == "c" then size = size + (tonumber(width) or 0) end
        if code == "s" or code == "z" then size = size + #tostring((select(index, ...))) end
        index = index + 1
      end
    end
    reserve(size)
    return pack(fmt, ...)
  end
  function string.gsub(s, pattern, replacement, n)
    local kind = type(replacement)
    if kind == "table" or kind == "function" then
      local size = 0
      return gsub(s, pattern, function(...)
        local value
        if kind == "table" then value = replacement[(...)] else value = replacement(...) end
        if value then
          size = size + #tostring(value)
          if size > limit then error("not enough memory", 0) end
        end
        return value
      end, n)
    end
    -- Count matches first only when expansion could exceed the entire heap.
    local length = #tostring(s)
    local width = #tostring(replacement)
    if width * (length + 1) > limit / 2 then
      local _, count = gsub(s, pattern, "", n)
      if count > 0 then
        local _, captures = gsub(replacement, "%%%d", "")
        reserve(count * (width - 2 * captures) + captures * length)
      end
    end
    return gsub(s, pattern, replacement, n)
  end

end
local root = coroutine.running()
local resume, running, suspend = coroutine.resume, coroutine.running, coroutine.yield
local host = {}
-- Carry host calls through process coroutines without consuming ordinary Lua yields.
local function yield(...)
  if running() == root then return suspend(...) end
  return suspend(host, ...)
end
if computer.installScheduler then
  computer.installScheduler(yield)
  computer.installScheduler = nil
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
