package li.cil.oc.world.entity;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.DroneEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class OCEntityTypes {
    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(OpenComputers.MOD_ID, Registries.ENTITY_TYPE);
    public static final RegistrySupplier<EntityType<DroneEntity>> DRONE = TYPES.register("drone",
            () -> EntityType.Builder.of(DroneEntity::new, MobCategory.MISC).sized(.875f,.25f)
                    .clientTrackingRange(8).updateInterval(1)
                    .build(ResourceKey.create(Registries.ENTITY_TYPE, OpenComputers.id("drone"))));

    private OCEntityTypes() {}
    public static void register() { TYPES.register(); }
}
