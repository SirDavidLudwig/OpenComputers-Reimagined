package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.world.level.block.entity.RobotUpgrades.describe;

final class RobotTrading {
    static final ComponentType<RobotTrading> TYPE = new ComponentType<>("trading", Map.of(
            "getTrades", new Callback<>("List nearby villagers' offers", (d,c,a) -> d.list()),
            "trade", new Callback<>("Accept a listed offer by id", (d,c,a) -> d.trade(a.checkInteger(0)))));

    private record Offer(UUID merchant, MerchantOffer recipe, int price) {}
    private final Map<Integer,Offer> offers = new HashMap<>();
    private final RobotComputer owner;
    private int nextId;

    RobotTrading(RobotComputer owner) { this.owner = owner; }

    private boolean available(AbstractVillager trader) {
        return trader.isAlive() && !trader.isBaby() && !trader.isTrading()
                && trader.distanceToSqr(Vec3.atCenterOf(owner.getBlockPos())) <= 64 && owner.cargo.allowed(trader.blockPosition());
    }

    private Object[] list() {
        offers.clear();
        var result = new ArrayList<Map<String,Object>>();
        var merchants = owner.getLevel().getEntitiesOfClass(AbstractVillager.class,
                new AABB(owner.getBlockPos()).inflate(8),this::available);
        merchants.sort(Comparator.comparing(AbstractVillager::getUUID));
        int merchant = 0;
        for (var trader : merchants) {
            merchant++;
            for (var recipe : trader.getOffers()) {
                int id = ++nextId;
                offers.put(id,new Offer(trader.getUUID(),recipe,recipe.getCostA().getCount()));
                var row = new HashMap<String,Object>();
                row.put("id",id);
                row.put("merchantId",merchant);
                row.put("input",describe(recipe.getCostA()));
                if (!recipe.getCostB().isEmpty()) row.put("input2",describe(recipe.getCostB()));
                row.put("output",describe(recipe.getResult()));
                row.put("enabled",!recipe.isOutOfStock());
                result.add(row);
            }
        }
        return new Object[]{result};
    }

    private Object[] trade(int id) {
        var offer = offers.get(id);
        if (offer == null || !(((ServerLevel)owner.getLevel()).getEntity(offer.merchant) instanceof AbstractVillager trader)
                || !available(trader) || !trader.getOffers().contains(offer.recipe)
                || offer.recipe.isOutOfStock() || offer.recipe.getCostA().getCount() != offer.price)
            return new Object[]{null,"trade unavailable"};
        var cargo = owner.cargo;
        var next = new SimpleContainer(cargo.size());
        for (int i = 0; i < cargo.size(); i++) next.setItem(i,cargo.getItem(i).copy());
        var recipe = offer.recipe;
        if (!pay(next,recipe.getItemCostA(),offer.price)
                || recipe.getItemCostB().isPresent() && !pay(next,recipe.getItemCostB().get(),recipe.getCostB().getCount()))
            return new Object[]{null,"missing ingredients"};
        ItemStack result = recipe.assemble();
        if (cargo.insert(next,result,result.getCount(),false) != result.getCount()) return new Object[]{null,"no space"};
        for (int i = 0; i < cargo.size(); i++) cargo.setItem(i,next.getItem(i));
        trader.notifyTrade(recipe);
        return new Object[]{true};
    }

    private static boolean pay(SimpleContainer cargo, ItemCost cost, int left) {
        for (int i = 0; i < cargo.getContainerSize() && left > 0; i++) {
            if (cost.test(cargo.getItem(i))) left -= cargo.removeItem(i,left).getCount();
        }
        return left == 0;
    }
}
