local controller = require("component").robot
local robot = setmetatable({}, {__index = controller})

function robot.forward() return controller.move(3) end
function robot.back() return controller.move(2) end
function robot.up() return controller.move(1) end
function robot.down() return controller.move(0) end
function robot.turnLeft() return controller.turn(false) end
function robot.turnRight() return controller.turn(true) end
function robot.turnAround()
  local ok, reason = robot.turnRight()
  if not ok then return ok, reason end
  return robot.turnRight()
end

for _, action in ipairs({"detect", "swing", "use", "place"}) do
  for suffix, side in pairs({[""] = 3, Up = 1, Down = 0}) do
    robot[action .. suffix] = function(...) return controller[action](side, ...) end
  end
end

return robot
