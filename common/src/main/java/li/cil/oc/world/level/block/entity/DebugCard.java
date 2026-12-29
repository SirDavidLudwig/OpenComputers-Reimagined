package li.cil.oc.world.level.block.entity;

import dev.architectury.platform.Platform;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;

import java.util.Map;

/** Read-only diagnostics. Possession of an item never confers operator permissions. */
final class DebugCard {
    static final ComponentType<ComputerCaseEntity> TYPE = new ComponentType<>("debug", Map.of(
            "getX", new Callback<>("Block X", (d,c,a) -> new Object[]{d.getBlockPos().getX()}),
            "getY", new Callback<>("Block Y", (d,c,a) -> new Object[]{d.getBlockPos().getY()}),
            "getZ", new Callback<>("Block Z", (d,c,a) -> new Object[]{d.getBlockPos().getZ()}),
            "getWorlds", new Callback<>("Loaded dimensions", (d,c,a) -> new Object[]{
                    d.getLevel().getServer().levelKeys().stream().map(key -> key.identifier().toString()).sorted().toList()}),
            "isModLoaded", new Callback<>("Check a mod ID", (d,c,a) -> new Object[]{Platform.isModLoaded(a.checkString(0))})
    ));
}
