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
            SERIALIZERS.register("linked_pair", LinkedPairRecipe::serializer);

    private OCRecipeSerializers() {}

    public static void register() {
        SERIALIZERS.register();
    }
}
