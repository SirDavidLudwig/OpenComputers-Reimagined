local fs = require("filesystem")

-- Keep a writable home during a live boot without modifying the installer.
if fs.get("/").isReadOnly() and require("computer").tmpAddress() then
  if not fs.exists("/tmp/home") then assert(fs.makeDirectory("/tmp/home")) end
  assert(fs.mount(assert(fs.proxy("/tmp/home", {bind = true})), "/home"))
end

-- there doesn't seem to be a reason to update $HOSTNAME after the init signal
-- as user space /etc/profile comes after this point anyways
if fs.exists("/etc/hostname") then
  loadfile("/bin/hostname.lua")("--update")
end
os.setenv("SHELL","/bin/sh.lua")
