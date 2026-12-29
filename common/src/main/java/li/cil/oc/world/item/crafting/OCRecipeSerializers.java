package li.cil.oc.world.item.crafting;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCRecipeSerializers {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(MOD_ID, Registries.RECIPE_SERIALIZER);
    public static final RegistrySupplier<RecipeSerializer<ShapedRecipe>> LINKED_PAIR =
            SERIALIZERS.register("linked_pair", () -> HardwareRecipe.serializer(false));
    public static final RegistrySupplier<RecipeSerializer<ShapedRecipe>> NAVIGATION =
            SERIALIZERS.register("navigation", () -> HardwareRecipe.serializer(true));

    public static final RegistrySupplier<RecipeSerializer<RecraftRecipe>> RECRAFT = SERIALIZERS.register("recraft",
            () -> new RecipeSerializer<>(com.mojang.serialization.MapCodec.unit(RecraftRecipe.INSTANCE),
                    net.minecraft.network.codec.StreamCodec.unit(RecraftRecipe.INSTANCE)));

    private OCRecipeSerializers() {}

    public static void register() {
        SERIALIZERS.register();
    }
}
