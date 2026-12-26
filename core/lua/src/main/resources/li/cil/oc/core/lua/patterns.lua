-- Bound native searches. Ambiguous repetition and long scans must pass through
-- the same instruction hooks as guest code, including on short subjects.
local find, match, gsub, sub = string.find, string.match, string.gsub, string.sub
local pack, unpack, concat = table.pack, table.unpack, table.concat
local type, tostring, tonumber, error = type, tostring, tonumber, error
local floor, max, huge, tointeger = math.floor, math.max, math.huge, math.tointeger
local reserve = computer.reserve

local function stringArg(v)
  if type(v) == "number" then return tostring(v) end
  if type(v) ~= "string" then error("string expected", 3) end
  return v
end

local function integer(v, default)
  if v == nil then return default end
  local n = tonumber(v)
  if tointeger then n = tointeger(v) end
  if not n or n == huge or n == -huge or n ~= floor(n) then error("integer expected", 3) end
  return n
end

-- Count even escaped modifiers conservatively. A length threshold alone does
-- not bound the number of ways overlapping optional items can match.
local function small(s, p)
  if #s > 500 or #p > 64 then return false end
  local first = find(p, "[*+?-]")
  return not first or not find(p, "[*+?-]", first + 1)
end

local function classEnd(p, i)
  i = i + 1
  if sub(p, i, i) == "^" then i = i + 1 end
  repeat
    if i > #p then error("malformed pattern (missing ']')") end
    i = i + (sub(p, i, i) == "%" and 2 or 1)
  until sub(p, i, i) == "]"
  return i
end

-- Native Lua handles one character class at a time, preserving its byte and
-- locale rules. Never pass a repetition or an unchecked suffix to the VM.
local function item(p, k)
  local c = sub(p, k, k)
  local last = k
  if c == "[" then last = classEnd(p, k)
  elseif c == "%" then
    if k == #p then error("malformed pattern (ends with '%')") end
    last = k + 1
  end
  local atom = c == "$" and "%$" or sub(p, k, last)
  local op = sub(p, last + 1, last + 1)
  if op ~= "*" and op ~= "+" and op ~= "-" and op ~= "?" then op = "" end
  return {test = "^" .. atom, op = op, next = last + 1 + #op}
end

-- Compare in chunks so a near miss cannot copy a large string on every retry.
local function equalAt(s, pos, value, first, last)
  if pos + last - first > #s then return false end
  for i = first, last, 256 do
    local width = last-i < 255 and last-i or 255
    if sub(s, pos, pos+width) ~= sub(value, i, i+width) then return false end
    pos = pos+256
  end
  return true
end

local function search(s, p, init, anchored)
  local items, starts, parents, ends = {}, {}, {}, {}
  local function attempt(i, k, n, open, depth)
    if depth > 200 then error("pattern too complex") end
    while k <= #p do
      local c, nextChar = sub(p, k, k), sub(p, k+1, k+1)
      if c == "(" then
        n = n + 1
        if n > 32 then error("too many captures") end
        if nextChar == ")" then
          starts[n], ends[n], k = i, false, k+2
        else
          starts[n], parents[n], ends[n] = i, open, nil
          open, k = n, k+1
        end
      elseif c == ")" then
        if not open then error("invalid pattern capture") end
        ends[open] = i-1
        open, k = parents[open], k+1
      elseif c == "$" and k == #p then
        if i <= #s then return end
        k = k+1
      elseif c == "%" and nextChar == "b" then
        local left, right = sub(p, k+2, k+2), sub(p, k+3, k+3)
        if right == "" then error("malformed pattern (missing arguments to '%b')") end
        if sub(s, i, i) ~= left then return end
        local level = 1
        repeat
          i = i+1
          if i > #s then return end
          local ch = sub(s, i, i)
          if ch == right then level = level-1 elseif ch == left then level = level+1 end
        until level == 0
        i, k = i+1, k+4
      elseif c == "%" and nextChar == "f" then
        if sub(p, k+2, k+2) ~= "[" then error("missing '[' after '%f' in pattern") end
        local last = classEnd(p, k+2)
        local test = "^" .. sub(p, k+2, last)
        local before = i == 1 and "\0" or sub(s, i-1, i-1)
        local after = i > #s and "\0" or sub(s, i, i)
        if find(before, test) or not find(after, test) then return end
        k = last+1
      elseif c == "%" and tonumber(nextChar) then
        local index = tonumber(nextChar)
        if index > n or ends[index] == nil then error("invalid capture index %" .. nextChar) end
        if not ends[index] or not equalAt(s, i, s, starts[index], ends[index]) then return end
        i, k = i + ends[index] - starts[index] + 1, k+2
      else
        local a = items[k]
        if not a then a = item(p, k); items[k] = a end
        k = a.next
        if a.op == "" then
          if i > #s or not find(s, a.test, i) then return end
          i = i+1
        elseif a.op == "-" then
          repeat
            local stop, count = attempt(i, k, n, open, depth+1)
            if stop then return stop, count end
            if i > #s or not find(s, a.test, i) then return end
            i = i+1
          until false
        else
          local low = i + (a.op == "+" and 1 or 0)
          while i <= #s and find(s, a.test, i) do
            i = i+1
            if a.op == "?" then break end
          end
          for j = i, low, -1 do
            local stop, count = attempt(j, k, n, open, depth+1)
            if stop then return stop, count end
          end
          return
        end
      end
    end
    if open then error("unfinished capture") end
    return i-1, n
  end
  for i = init, anchored and init or #s+1 do
    local stop, n = attempt(i, 1, 0, nil, 0)
    if stop then
      for j = 1, n do
        if ends[j] then starts[j] = sub(s, starts[j], ends[j]) end
      end
      return i, stop, unpack(starts, 1, n)
    end
  end
  return nil
end

local function lookup(s, p, init, plain, patternOnly)
  -- Only find treats a lone closing parenthesis as literal text.
  local unmatched = patternOnly and find(p, ")", 1, true) and not find(p, "(", 1, true)
  if not unmatched and small(s, p) then return find(s, p, init, plain) end
  local pos = integer(init, 1)
  if pos < 0 then pos = #s + pos + 1 end
  if pos > #s+1 then return nil end
  pos = max(pos, 1)
  if plain or (not unmatched and not find(p, "[%^$(*+?.%%[%-]")) then
    if #p <= 64 or #p * #s <= 65536 then return find(s, p, pos, true) end
    local prefix = sub(p, 1, 64)
    while pos <= #s-#p+1 do
      pos = find(s, prefix, pos, true)
      if not pos then break end
      if equalAt(s, pos+64, p, 65, #p) then return pos, pos+#p-1 end
      pos = pos+1
    end
    return nil
  end
  local anchored = sub(p, 1, 1) == "^"
  return search(s, anchored and sub(p, 2) or p, pos, anchored)
end

function string.find(s, p, init, plain)
  return lookup(stringArg(s), stringArg(p), init, plain)
end

local function captures(s, m)
  if not m[1] then return nil end
  if m.n == 2 then return sub(s, m[1], m[2]) end
  return unpack(m, 3, m.n)
end

function string.match(s, p, init)
  s, p = stringArg(s), stringArg(p)
  if small(s, p) then return match(s, p, init) end
  return captures(s, pack(lookup(s, p, init, false, true)))
end

-- A Lua iterator also keeps its cursor serializable by Eris.
function string.gmatch(s, p)
  s, p = stringArg(s), stringArg(p)
  if sub(p, 1, 1) == "^" then p = "%"..p end
  local pos, last = 1
  return function()
    while pos <= #s+1 do
      local m = pack(lookup(s, p, pos, false, true))
      if not m[1] then return end
      if m[2] ~= last then
        last, pos = m[2], m[2]+1
        return captures(s, m)
      end
      pos = pos+1
    end
  end
end
if string.gfind then string.gfind = string.gmatch end

function string.gsub(s, p, replacement, limit)
  s, p = stringArg(s), stringArg(p)
  local kind = type(replacement)
  if kind == "number" then replacement, kind = tostring(replacement), "string" end
  if kind ~= "function" and kind ~= "table" and kind ~= "string" then error("invalid replacement value") end
  if small(s, p) then
    return gsub(s, p, replacement, limit)
  end
  limit = integer(limit, #s+1)
  local anchored = sub(p, 1, 1) == "^"
  if anchored then p = sub(p, 2) end
  local parts, count, pos, copied, last, size = {}, 0, 1, 1, nil, 0
  local function add(value)
    value = stringArg(value)
    size = size + #value
    if value ~= "" then parts[#parts+1] = value end
  end
  -- Single-byte substitutions can run in bounded blocks without splitting
  -- a match. Avoid allocating one result table per input byte.
  if #p == 1 and not anchored and p ~= "$" and kind == "string" and #replacement <= 64 then
    while pos <= #s and count < limit do
      local chunk, n = gsub(sub(s, pos, pos+255), p, replacement, limit-count)
      add(chunk)
      count, pos = count+n, pos+256
    end
    copied = pos
  end
  while count < limit and pos <= #s+1 do
    local m = pack(search(s, p, pos, anchored))
    local a, b = m[1], m[2]
    if not a then break end
    if b == last then pos = pos+1
    else
      add(sub(s, copied, a-1))
      local whole = sub(s, a, b)
      if kind == "string" then
        local start = 1
        while true do
          local i = find(replacement, "%", start, true)
          if not i then add(sub(replacement, start)); break end
          add(sub(replacement, start, i-1))
          local code = sub(replacement, i+1, i+1)
          if code == "%" then add("%")
          elseif code == "0" or (code == "1" and m.n == 2) then add(whole)
          elseif tonumber(code) then add(m[tonumber(code)+2] or error("invalid capture index %" .. code))
          else error("invalid use of '%' in replacement string") end
          start = i+2
        end
      else
        local value
        if kind == "table" then value = replacement[captures(s, m)]
        else value = replacement(captures(s, m)) end
        add(value or whole)
      end
      count, pos, copied, last = count+1, b+1, b+1, b
    end
    if anchored then break end
  end
  if count == 0 then return s, 0 end
  add(sub(s, copied))
  if reserve then reserve(size) end
  return concat(parts), count
end
