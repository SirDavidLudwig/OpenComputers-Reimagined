local shell = require("shell")
local args, ops = shell.parse(...)
local hostname = args[1]

if hostname then
  local ok, reason = require("filesystem").internal.writeFile("/etc/hostname", function(file)
    return file:write(hostname)
  end)
  if not ok then
    io.stderr:write(reason, "\n")
    return 1
  end
  ops.update = true
else
  local file = io.open("/etc/hostname")
  if file then
    local reason
    hostname, reason = file:read("*l")
    file:close()
    if reason then
      io.stderr:write(reason, "\n")
      return 1
    end
  end
end

if ops.update then
  os.setenv("HOSTNAME_SEPARATOR", hostname and #hostname > 0 and ":" or "")
  os.setenv("HOSTNAME", hostname)
elseif hostname then
  print(hostname)
else
  io.stderr:write("Hostname not set\n")
  return 1
end
