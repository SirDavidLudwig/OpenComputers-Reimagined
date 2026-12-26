-- Discover after the initial component list has been announced, so each
-- filesystem gets exactly one component_added signal (including autorun).
require("event").listen("init", function()
  local component = require("component")
  for address in component.list("storage", true) do
    require("partition").discover(component.proxy(address))
  end
  require("event").listen("component_added", function(_, id, kind)
    if kind == "storage" and component.type(id) == kind then
      require("partition").discover(component.proxy(id))
    end
  end)
  return false
end)
