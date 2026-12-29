package li.cil.oc.world.item.crafting;

import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.*;

import java.util.UUID;

/** Shaped hardware recipes whose output needs data assigned during crafting. */
final class HardwareRecipe extends ShapedRecipe {
    private final boolean navigation;
    private final ShapedRecipePattern pattern;
    private final ItemStackTemplate result;

    private HardwareRecipe(boolean navigation, CommonInfo common, CraftingBookInfo book, ShapedRecipePattern pattern, ItemStackTemplate result) {
        super(common, book, pattern, result);
        this.navigation = navigation;
        this.pattern = pattern;
        this.result = result;
    }

    static RecipeSerializer<ShapedRecipe> serializer(boolean navigation) {
        return new RecipeSerializer<>(RecordCodecBuilder.mapCodec(i -> i.group(
                CommonInfo.MAP_CODEC.forGetter(r -> ((HardwareRecipe) r).commonInfo),
                CraftingBookInfo.MAP_CODEC.forGetter(r -> ((HardwareRecipe) r).bookInfo),
                ShapedRecipePattern.MAP_CODEC.forGetter(r -> ((HardwareRecipe) r).pattern),
                ItemStackTemplate.CODEC.fieldOf("result").forGetter(r -> ((HardwareRecipe) r).result)
        ).apply(i, (c,b,p,r) -> new HardwareRecipe(navigation,c,b,p,r))), StreamCodec.composite(
                CommonInfo.STREAM_CODEC, r -> ((HardwareRecipe) r).commonInfo,
                CraftingBookInfo.STREAM_CODEC, r -> ((HardwareRecipe) r).bookInfo,
                ShapedRecipePattern.STREAM_CODEC, r -> ((HardwareRecipe) r).pattern,
                ItemStackTemplate.STREAM_CODEC, r -> ((HardwareRecipe) r).result, (c,b,p,r) -> new HardwareRecipe(navigation,c,b,p,r)));
    }

    @Override public RecipeSerializer<ShapedRecipe> getSerializer() {
        return navigation ? OCRecipeSerializers.NAVIGATION.get() : OCRecipeSerializers.LINKED_PAIR.get();
    }

    @Override public ItemStack assemble(CraftingInput input) {
        var stack = super.assemble(input);
        if (navigation) {
            stack.set(DataComponents.MAP_ID, input.getItem(1,1).get(DataComponents.MAP_ID));
        } else CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.store("oc_channel", UUIDUtil.CODEC, UUID.randomUUID()));
        return stack;
    }
}
