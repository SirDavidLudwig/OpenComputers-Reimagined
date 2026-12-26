local gpu = component.proxy(next(component.list("gpu")))
function screenAddress(number)
  for address in pairs(component.list("screen", true)) do
    if component.invoke(address, "getIndex") == number then return address end
  end
end
local screen = component.proxy(screenAddress(1))
screen.turnOn()
gpu.bind(screen.address)
local w, h = gpu.maxResolution()
gpu.setResolution(w, h)
gpu.setBackground(0x000000)
gpu.fill(1, 1, w, h, " ")
local mint, white, muted, gold = 0x44ee88, 0xdbe7e6, 0x8da8ae, 0xffbf76
local row = 1
local function advance()
  if row == h then
    gpu.copy(1, 2, w, h-1, 0, -1)
    gpu.fill(1, h, w, 1, " ")
  else row = row + 1 end
end
local function write(text, color)
  gpu.setForeground(color or white)
  for line in (text .. "\n"):gmatch("([^\n]*)\n") do
    if not utf8.len(line) then line = "[binary data]" end
    repeat
      local n = utf8.offset(line, w + 1) or #line + 1
      gpu.set(1, row, line:sub(1, n - 1))
      advance()
      line = line:sub(n)
    until line == ""
  end
end
function print(...)
  local words = {}
  for i = 1, select("#", ...) do words[i] = tostring(select(i, ...)) end
  write(table.concat(words, " "))
end
disk = component.proxy(computer.getBootAddress())
_G.gpu = gpu
local function help()
  write("help      Show commands        devices    List hardware", muted)
  write("ls        List disk files      clear      Clear screen", muted)
  write("reboot    Restart              shutdown   Power off", muted)
end
-- The prompt always draws on the screen, even when commands leave a page selected.
local selected = 0
local function execute(line)
  if line == "" then return end
  if line == "help" then return help() end
  if line == "clear" then gpu.fill(1, 1, w, h, " "); row = 1; return end
  if line == "devices" then
    for address, name in pairs(component.list()) do print(address, name) end
    return
  end
  if line == "ls" then
    for _, name in ipairs(assert(disk.list("/"))) do print(name) end
    return
  end
  if line == "shutdown" or line == "reboot" then return computer.shutdown(line == "reboot") end
  local chunk = loadstring("return " .. line, "=console") or assert(loadstring(line, "=console"))
  local function display(ok, ...)
    selected = gpu.setActiveBuffer(0)
    gpu.bind(screen.address, false)
    if not ok then error((...), 0) end
    if select("#", ...) > 0 then print(...) end
  end
  if selected ~= 0 then gpu.setActiveBuffer(selected) end
  display(pcall(chunk))
end

write(" ██████   ██████     OpenComputers", mint)
write(" ██  ██   ██         Standalone Lua console", mint)
write(" ██████   ██████     " .. _VERSION, mint)
advance()
write("Booted from /init.lua", muted)
write("Enter Lua or type help for commands.")
advance()
local line, history, index = "", {}, 1
local function prompt()
  local start = utf8.offset(line, -(w - 3)) or 1
  gpu.setForeground(mint)
  local shown = line:sub(start)
  gpu.set(1, row, "> " .. shown .. "█" .. string.rep(" ", w - 3 - utf8.len(shown)))
end
prompt()
while true do
  local event, _, char, key = computer.pullSignal()
  if event == "clipboard" then
    line = line .. char:gsub("[\r\n]+", " ")
    prompt()
  elseif event == "key_down" then
    if key == 28 or char == 13 then
      gpu.fill(1, row, w, 1, " ")
      write("> " .. line, mint)
      if line ~= "" then
        if #history == 50 then table.remove(history, 1) end
        history[#history + 1] = line
      end
      local ok, message = pcall(execute, line)
      if not ok then write(tostring(message), gold) end
      line, index = "", #history + 1
    elseif key == 14 or char == 8 then
      line = line:sub(1, (utf8.offset(line, -1) or 1) - 1)
    elseif key == 200 or key == 208 then
      index = math.max(1, math.min(#history + 1, index + (key == 200 and -1 or 1)))
      line = history[index] or ""
    elseif char >= 32 then
      line = line .. utf8.char(char)
    end
    prompt()
  end
end
