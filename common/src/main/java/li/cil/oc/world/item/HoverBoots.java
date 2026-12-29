package li.cil.oc.world.item;

import li.cil.oc.OpenComputers;
import li.cil.oc.core.runtime.EnergyBuffer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class HoverBoots {
    private static final int CAPACITY=15000;
    private static final AttributeModifier STEP=new AttributeModifier(OpenComputers.id("hover_step"),0.45,AttributeModifier.Operation.ADD_VALUE);

    private static double stored(ItemStack boots) {
        var value=boots.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getDoubleOr("oc_energy",CAPACITY);
        return Double.isFinite(value) ? Math.clamp(value,0,CAPACITY) : 0;
    }

    public static double charge(Player player,double budget,EnergyBuffer source) {
        var boots=player.getItemBySlot(EquipmentSlot.FEET);
        if (!boots.is(OCItems.BOOTS.get())) return 0;
        double stored=stored(boots);
        double amount=Math.min(budget,CAPACITY-stored);
        if (amount<=0 || !source.consume(amount)) return 0;
        CustomData.update(DataComponents.CUSTOM_DATA,boots,t->t.putDouble("oc_energy",stored+amount));
        return amount;
    }

    public static boolean use(Player player,double cost) {
        var boots=player.getItemBySlot(EquipmentSlot.FEET);
        if (!boots.is(OCItems.BOOTS.get()) || player.isShiftKeyDown() || player.isSpectator()) return false;
        if (player.isCreative()) return true;
        double energy=stored(boots);
        if (energy<=0 || energy<cost) return false;
        if (cost>0 && !player.level().isClientSide())
            CustomData.update(DataComponents.CUSTOM_DATA,boots,t->t.putDouble("oc_energy",energy-cost));
        return true;
    }

    public static void tick(Player player) {
        var velocity=player.getDeltaMovement();
        boolean active=use(player,velocity.horizontalDistanceSqr()>0.001 || velocity.y< -0.1 ? 1 : 0);
        var step=player.getAttribute(Attributes.STEP_HEIGHT);
        if (step!=null) {
            if (active && !step.hasModifier(STEP.id())) step.addTransientModifier(STEP);
            if (!active && step.hasModifier(STEP.id())) step.removeModifier(STEP.id());
        }
        if (active && velocity.y< -0.1 && player.fallDistance<5 && !player.isFallFlying())
            player.setDeltaMovement(velocity.multiply(1,0.9,1));
    }
}
