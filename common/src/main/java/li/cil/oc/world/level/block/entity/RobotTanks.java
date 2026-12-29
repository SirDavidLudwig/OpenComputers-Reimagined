package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Robot;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static li.cil.oc.world.level.block.entity.RobotUpgrades.slot;
import static java.util.Map.entry;

final class RobotTanks {
    private static final int BUCKET = 1000, CAPACITY = 16 * BUCKET;
    private final RobotComputer owner;
    private final List<Tank> tanks = new ArrayList<>();
    private int selected;

    RobotTanks(RobotComputer owner) { this.owner = owner; }

    private static final class Tank {
        final ItemStack upgrade;
        Fluid fluid;
        int amount;

        Tank(ItemStack upgrade) {
            this.upgrade = upgrade;
            var tag = upgrade.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
            amount = Math.clamp(tag.getIntOr("oc_amount",0),0,CAPACITY);
            fluid = amount == 0 ? Fluids.EMPTY : tag.getBooleanOr("oc_lava",false) ? Fluids.LAVA : Fluids.WATER;
        }

        void change(Fluid type, int delta) {
            amount += delta;
            fluid = amount == 0 ? Fluids.EMPTY : type;
        }

        int space(Fluid type) { return amount == 0 || fluid == type ? CAPACITY - amount : 0; }
    }

    void add(ItemStack upgrade) {
        if (upgrade.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getBooleanOr("oc_selected",false))
            selected = tanks.size();
        tanks.add(new Tank(upgrade));
    }

    void save() {
        for (var tank : tanks) CustomData.update(DataComponents.CUSTOM_DATA,tank.upgrade,tag -> {
            tag.putInt("oc_amount",tank.amount);
            tag.putBoolean("oc_lava",tank.fluid == Fluids.LAVA);
            tag.putBoolean("oc_selected",tank == tanks.get(selected));
        });
    }

    private Tank tank(Arguments args) {
        return tanks.get(args.isDefined(0) ? slot(args,0,tanks.size()) : selected);
    }

    private static int amount(Arguments args, int index) {
        return args.isDefined(index) ? Math.clamp(args.checkInteger(index),0,CAPACITY) : BUCKET;
    }

    Component<Robot> controller() {
        var methods = new HashMap<>(Robot.TYPE.methods());
        methods.put("tankCount",new Callback<>("Number of tanks",(d,c,a) -> new Object[]{tanks.size()}));
        methods.put("selectTank",new Callback<>("Get or select the active tank",(d,c,a) -> {
            if (a.isDefined(0)) {
                selected = slot(a,0,tanks.size());
                owner.setChanged();
            }
            return new Object[]{selected+1};
        }));
        methods.put("tankLevel",new Callback<>("Stored millibuckets",(d,c,a) -> new Object[]{tanks.isEmpty() ? 0 : tank(a).amount}));
        methods.put("tankSpace",new Callback<>("Free millibuckets",(d,c,a) -> new Object[]{tanks.isEmpty() ? 0 : CAPACITY-tank(a).amount}));
        methods.put("compareFluidTo",new Callback<>("Compare two tanks",(d,c,a) -> new Object[]{
                tanks.get(slot(a,0,tanks.size())).fluid == tanks.get(selected).fluid}));
        methods.put("transferFluidTo",new Callback<>("Move fluid between tanks",(d,c,a) -> {
            var to = tanks.get(slot(a,0,tanks.size()));
            var from = tanks.get(selected);
            int count = amount(a,1);
            if (from == to || count == 0) return new Object[]{true};
            int moved = Math.min(Math.min(count,from.amount),to.space(from.fluid));
            if (moved > 0) {
                to.change(from.fluid,moved);
                from.change(from.fluid,-moved);
            } else if (count >= from.amount) {
                var fluid = to.fluid;
                int volume = to.amount;
                to.fluid = from.fluid;
                to.amount = from.amount;
                from.fluid = fluid;
                from.amount = volume;
            } else return new Object[]{null,"incompatible or no fluid"};
            owner.setChanged();
            return new Object[]{true};
        }));
        methods.put("compareFluid",new Callback<>("Compare with an adjacent fluid",(d,c,a) -> {
            var other = adjacent(a);
            return new Object[]{!tanks.isEmpty() && other != null && other.amount > 0 && other.fluid == tanks.get(selected).fluid};
        }));
        methods.put("drain",new Callback<>("Take a source or cauldron of fluid",(d,c,a) -> exchange(a,false,true)));
        methods.put("fill",new Callback<>("Place fluid or fill a cauldron",(d,c,a) -> exchange(a,false,false)));
        if (owner.drone != null) owner.drone.callbacks(methods);
        return new Component<>(new ComponentType<>(owner.drone == null ? "robot" : "drone",methods),owner.robot);
    }

    static final ComponentType<RobotTanks> TYPE = new ComponentType<>("tank_controller",Map.ofEntries(
            entry("getTankLevel",info(false,"amount")),
            entry("getTankCapacity",info(false,"capacity")),
            entry("getTankCount",info(false,"count")),
            entry("getFluidInTank",info(false,"fluid")),
            entry("getTankLevelInSlot",info(true,"amount")),
            entry("getTankCapacityInSlot",info(true,"capacity")),
            entry("getFluidInTankInSlot",info(true,"fluid")),
            entry("getFluidInInternalTank",new Callback<>("Inspect a robot tank",(d,c,a) -> {
                if (d.tanks.isEmpty()) return new Object[]{null,"no tank"};
                var tank = d.tank(a);
                return new Object[]{tank.amount == 0 ? null : describe(tank.fluid,tank.amount,CAPACITY)};
            })),
            entry("drain",new Callback<>("Empty a selected bucket",(d,c,a) -> d.exchange(a,true,true))),
            entry("fill",new Callback<>("Fill a selected bucket",(d,c,a) -> d.exchange(a,true,false)))
    ));

    static Map<String,Object> describe(Fluid fluid, int amount, int capacity) {
        return Map.of("name",BuiltInRegistries.FLUID.getKey(fluid).toString(),"label",fluid == Fluids.LAVA ? "Lava" : fluid == Fluids.WATER ? "Water" : "Empty",
                "amount",amount,"capacity",capacity,"hasTag",false);
    }

    private static Callback<RobotTanks> info(boolean item, String key) {
        return new Callback<>("Inspect a fluid container",(d,c,a) -> {
            var contents = item ? d.bucket(a.isDefined(0) ? slot(a,0,d.owner.cargo.size()) : d.owner.selectedSlot()) : d.adjacent(a);
            if (contents == null) return new Object[]{null,"no tank"};
            if (!item && a.isDefined(1)) slot(a,1,1);
            var description = describe(contents.fluid,contents.amount,BUCKET);
            return new Object[]{switch (key) {
                case "count" -> 1;
                case "fluid" -> !item && !a.isDefined(1) ? List.of(description) : description;
                default -> description.get(key);
            }};
        });
    }

    record Contents(Fluid fluid, int amount) {}

    private Contents bucket(int index) {
        if (owner.cargo.size()==0) return null;
        var stack = owner.cargo.getItem(index);
        if (stack.is(Items.BUCKET)) return new Contents(Fluids.EMPTY,0);
        if (stack.is(Items.WATER_BUCKET)) return new Contents(Fluids.WATER,BUCKET);
        if (stack.is(Items.LAVA_BUCKET)) return new Contents(Fluids.LAVA,BUCKET);
        return null;
    }

    private Contents adjacent(Arguments args) {
        var pos = owner.getBlockPos().relative(owner.upgrades.side(args));
        if (!owner.cargo.allowed(pos)) return null;
        return contents(owner.getLevel().getBlockState(pos));
    }

    static Contents contents(net.minecraft.world.level.block.state.BlockState state) {
        if (state.is(Blocks.CAULDRON)) return new Contents(Fluids.EMPTY,0);
        if (state.is(Blocks.WATER_CAULDRON))
            return new Contents(Fluids.WATER,state.getValue(LayeredCauldronBlock.LEVEL)*BUCKET/3);
        if (state.is(Blocks.LAVA_CAULDRON)) return new Contents(Fluids.LAVA,BUCKET);
        if ((state.is(Blocks.WATER) || state.is(Blocks.LAVA)) && state.getFluidState().isSource())
            return new Contents(state.getFluidState().getType(),BUCKET);
        return null;
    }

    private Object[] exchange(Arguments args, boolean item, boolean drain) {
        if (tanks.isEmpty()) return new Object[]{null,"no tank selected"};
        var tank = tanks.get(selected);
        int index = owner.selectedSlot();
        var other = item ? bucket(index) : adjacent(args);
        if (amount(args,item ? 0 : 1) < BUCKET) return new Object[]{null,"whole bucket required"};
        if (drain ? other == null || other.amount != BUCKET || tank.space(other.fluid) < BUCKET
                : tank.amount < BUCKET || other != null && other.amount != 0)
            return new Object[]{null,"incompatible or no fluid"};
        var fluid = drain ? other.fluid : tank.fluid;
        if (item) {
            var stack = owner.cargo.getItem(index);
            if (other == null || !stack.getComponentsPatch().isEmpty()) return new Object[]{null,"unsupported container"};
            var result = new ItemStack(drain ? Items.BUCKET : fluid == Fluids.LAVA ? Items.LAVA_BUCKET : Items.WATER_BUCKET);
            if (stack.getCount() == 1) owner.cargo.setItem(index,result);
            else {
                if (owner.cargo.insert(owner.cargo,result,1,false) == 0) return new Object[]{null,"no space"};
                stack.shrink(1);
            }
        } else {
            var level = owner.getLevel();
            var pos = owner.getBlockPos().relative(owner.upgrades.side(args));
            if (!owner.cargo.allowed(pos)) return new Object[]{null,"not allowed"};
            var state = level.getBlockState(pos);
            if (!drain && other == null && !state.isAir()) return new Object[]{null,"occupied"};
            boolean cauldron = state.is(Blocks.CAULDRON) || state.is(Blocks.WATER_CAULDRON) || state.is(Blocks.LAVA_CAULDRON);
            if (!cauldron && !drain && fluid == Fluids.WATER && level.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES,pos))
                return new Object[]{null,"water would evaporate"};
            if (drain && !owner.cargo.canRemove(pos,state)) return new Object[]{null,"not allowed"};
            var result = drain ? (cauldron ? Blocks.CAULDRON : Blocks.AIR).defaultBlockState()
                    : !cauldron ? fluid.defaultFluidState().createLegacyBlock()
                    : fluid == Fluids.LAVA ? Blocks.LAVA_CAULDRON.defaultBlockState()
                    : Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL,3);
            if (!level.setBlockAndUpdate(pos,result)) return new Object[]{null,"transfer failed"};
        }
        tank.change(fluid,drain ? BUCKET : -BUCKET);
        owner.setChanged();
        return new Object[]{true,BUCKET};
    }
}
