package li.cil.oc.world.item.crafting;

import li.cil.oc.OpenComputers;
import li.cil.oc.world.item.*;
import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.world.level.block.entity.WorkshopEntity;
import net.minecraft.core.NonNullList;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static li.cil.oc.world.item.HardwareItem.Type.*;
import static net.minecraft.core.component.DataComponents.*;

final class RecraftRecipe extends CustomRecipe {
    static final RecraftRecipe INSTANCE = new RecraftRecipe();

    @Override public RecipeSerializer<RecraftRecipe> getSerializer() { return OCRecipeSerializers.RECRAFT.get(); }
    @Override public boolean matches(CraftingInput input,Level level) { return !assemble(input).isEmpty(); }

    private static boolean part(ItemStack stack, HardwareItem.Type type) {
        return stack.getItem() instanceof HardwareItem hardware && hardware.type==type;
    }

    private static ItemStack disk(String name) {
        return BuiltInRegistries.ITEM.getValue(OpenComputers.id(name+"_disk")).getDefaultInstance();
    }

    @Override public ItemStack assemble(CraftingInput input) {
        if (input.ingredientCount()>2) {
            var dyes=new ArrayList<net.minecraft.world.item.DyeColor>();
            ItemStack boots=ItemStack.EMPTY;
            for (var stack:input.items()) {
                if (stack.isEmpty()) continue;
                if (stack.has(DYE)) dyes.add(stack.get(DYE));
                else if (boots.isEmpty() && stack.is(OCItems.BOOTS.get())) boots=stack;
                else return ItemStack.EMPTY;
            }
            if (boots.isEmpty()) return ItemStack.EMPTY;
            var result=boots.copyWithCount(1);
            result.set(DYED_COLOR,DyedItemColor.applyDyes(boots.get(DYED_COLOR),dyes));
            return result;
        }
        var items=input.items().stream().filter(s->!s.isEmpty()).toList();
        if (items.isEmpty()) return ItemStack.EMPTY;
        var a=items.getFirst();
        if (items.size()==1) {
            if (part(a,INSTALLER)) {
                var order=OCItems.SOFTWARE;
                String name=BuiltInRegistries.ITEM.getKey(a.getItem()).getPath();
                return disk(order.get((order.indexOf(name.substring(0,name.length()-5))+1)%order.size()));
            }
            if (part(a,EEPROM) || part(a,HDD) || part(a,FLOPPY)) return a.getItem().getDefaultInstance();
            if (a.is(OCItems.BOOTS.get()) && a.has(DYED_COLOR)) {
                var result=a.copyWithCount(1);
                result.remove(DYED_COLOR);
                return result;
            }
            return ItemStack.EMPTY;
        }
        var b=items.getLast();
        var result=combine(a,b);
        return result.isEmpty() ? combine(b,a) : result;
    }

    private static ItemStack combine(ItemStack a,ItemStack b) {
        if (part(a,EEPROM)) {
            if (UtilityItem.is(b,UtilityItem.Kind.MANUAL)) return a.getItem().getDefaultInstance();
            if (part(b,EEPROM)) {
                if (b.has(CUSTOM_DATA)) return ItemStack.EMPTY;
                var copies=a.copyWithCount(2);
                copies.set(MAX_STACK_SIZE,2);
                if (a.has(CUSTOM_DATA)) CustomData.update(CUSTOM_DATA,copies,t->t.remove("oc_id"));
                return copies;
            }
            var parts=new ArrayList<>(WorkshopEntity.deviceParts(b));
            if (parts.isEmpty()) return ItemStack.EMPTY;
            parts.set(8,a.copyWithCount(1));
            var device=b.copy();
            device.set(CONTAINER,ItemContainerContents.fromItems(parts));
            return device;
        }
        var out=a.copyWithCount(1);
        if (part(a,LINKED) && part(b,LINKED)) {
            out=a.getItem().getDefaultInstance();
            out.setCount(2);
            CustomData.update(CUSTOM_DATA,out,t->t.store("oc_channel",UUIDUtil.CODEC,UUID.randomUUID()));
        } else if (part(a,FLOPPY)) {
            if (UtilityItem.is(b,UtilityItem.Kind.MANUAL)) return disk("openos");
            if (b.is(BuiltInRegistries.ITEM.getValue(OpenComputers.id("interweb")))) return disk("oppm");
            if (!b.has(DYE)) return ItemStack.EMPTY;
            out.set(ITEM_MODEL,OpenComputers.id("floppy_"+b.get(DYE).getName()));
        } else if (a.getItem() instanceof net.minecraft.world.item.BlockItem cable
                && cable.getBlock() instanceof li.cil.oc.world.level.block.CableBlock && (b.has(DYE) || b.is(Items.WATER_BUCKET))) {
            return new ItemStack(OCBlocks.CABLES.pick(b.getOrDefault(DYE,net.minecraft.world.item.DyeColor.LIGHT_GRAY)).get());
        } else if (a.is(OCItems.BOOTS.get()) && a.has(DYED_COLOR) && b.is(Items.WATER_BUCKET)) {
            out.remove(DYED_COLOR);
        } else if (a.is(OCItems.BOOTS.get()) && b.has(DYE)) {
            out.set(DYED_COLOR,DyedItemColor.applyDyes(a.get(DYED_COLOR),List.of(b.get(DYE))));
        } else if (RobotUpgrade.typeOf(a)==RobotUpgrade.Type.NAVIGATION && b.is(Items.FILLED_MAP) && b.has(MAP_ID)) {
            out.set(MAP_ID,b.get(MAP_ID));
        } else if (a.is(OCBlocks.PRINT.get().asItem()) && a.has(CUSTOM_DATA)) {
            if (b.getItem() instanceof net.minecraft.world.item.BlockItem block
                    && block.getBlock().defaultBlockState().is(net.minecraft.tags.BlockTags.BEACON_BASE_BLOCKS)) {
                if (a.get(CUSTOM_DATA).copyTag().getBooleanOr("beacon",false)) return ItemStack.EMPTY;
                CustomData.update(CUSTOM_DATA,out,t->t.putBoolean("beacon",true));
                return out;
            }
            int light=a.get(CUSTOM_DATA).copyTag().getIntOr("light",0);
            int extra=b.is(Items.GLOWSTONE_DUST) ? 1 : b.is(Items.GLOWSTONE) ? 4 : 0;
            if (light>=15 || extra==0) return ItemStack.EMPTY;
            CustomData.update(CUSTOM_DATA,out,t->t.putInt("light",Math.min(15,light+extra)));
        } else return ItemStack.EMPTY;
        return out;
    }

    @Override public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        var rest=NonNullList.withSize(input.size(),ItemStack.EMPTY);
        for (int i=0;i<input.size();i++) {
            var stack=input.getItem(i);
            if (stack.is(Items.WATER_BUCKET)) rest.set(i,new ItemStack(Items.BUCKET));
            else if (UtilityItem.is(stack,UtilityItem.Kind.MANUAL)) rest.set(i,stack.copyWithCount(1));
            else if (stack.has(CONTAINER)) {
                var parts=WorkshopEntity.deviceParts(stack);
                if (!parts.isEmpty()) rest.set(i,parts.get(8));
            }
        }
        return rest;
    }
}
