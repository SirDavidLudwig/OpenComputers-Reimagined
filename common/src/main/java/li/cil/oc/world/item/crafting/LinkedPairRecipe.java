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

/** Assign one channel to the two cards at assembly, including automated crafting. */
final class LinkedPairRecipe extends ShapedRecipe {
    private final ShapedRecipePattern pattern;
    private final ItemStackTemplate result;

    private LinkedPairRecipe(CommonInfo common, CraftingBookInfo book, ShapedRecipePattern pattern, ItemStackTemplate result) {
        super(common, book, pattern, result);
        this.pattern = pattern;
        this.result = result;
    }

    static RecipeSerializer<ShapedRecipe> serializer() {
        return new RecipeSerializer<>(RecordCodecBuilder.mapCodec(i -> i.group(
                CommonInfo.MAP_CODEC.forGetter(r -> ((LinkedPairRecipe) r).commonInfo),
                CraftingBookInfo.MAP_CODEC.forGetter(r -> ((LinkedPairRecipe) r).bookInfo),
                ShapedRecipePattern.MAP_CODEC.forGetter(r -> ((LinkedPairRecipe) r).pattern),
                ItemStackTemplate.CODEC.fieldOf("result").forGetter(r -> ((LinkedPairRecipe) r).result)
        ).apply(i, LinkedPairRecipe::new)), StreamCodec.composite(
                CommonInfo.STREAM_CODEC, r -> ((LinkedPairRecipe) r).commonInfo,
                CraftingBookInfo.STREAM_CODEC, r -> ((LinkedPairRecipe) r).bookInfo,
                ShapedRecipePattern.STREAM_CODEC, r -> ((LinkedPairRecipe) r).pattern,
                ItemStackTemplate.STREAM_CODEC, r -> ((LinkedPairRecipe) r).result, LinkedPairRecipe::new));
    }

    @Override public RecipeSerializer<ShapedRecipe> getSerializer() { return OCRecipeSerializers.LINKED_PAIR.get(); }

    @Override public ItemStack assemble(CraftingInput input) {
        var stack = super.assemble(input);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.store("oc_channel", UUIDUtil.CODEC, UUID.randomUUID()));
        return stack;
    }
}
