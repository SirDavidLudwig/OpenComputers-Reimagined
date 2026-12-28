package li.cil.oc.fabric;

import fuzs.forgeconfigapiport.fabric.api.v6.ConfigRegistry;
import fuzs.forgeconfigapiport.fabric.fml.config.ModConfig;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import net.fabricmc.api.ModInitializer;

public final class OpenComputersFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        ConfigRegistry.INSTANCE.register(OpenComputers.MOD_ID, ModConfig.Type.LOCAL, OCConfig.SPEC);
        OpenComputers.init();
        FabricPower.register();
    }
}
