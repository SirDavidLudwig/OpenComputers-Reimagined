package li.cil.oc.neoforge;

import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(OpenComputers.MOD_ID)
public final class OpenComputersNeoForge {
    public OpenComputersNeoForge(ModContainer container) {
        container.registerConfig(ModConfig.Type.LOCAL, OCConfig.SPEC);
        OpenComputers.init();
    }
}
