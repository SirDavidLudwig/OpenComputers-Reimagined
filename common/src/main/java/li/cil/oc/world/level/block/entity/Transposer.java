package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static li.cil.oc.world.level.block.entity.RobotUpgrades.describe;
import static li.cil.oc.world.level.block.entity.RobotUpgrades.slot;

// A driver has a fixed face. Controllers and the transposer take a side from Lua.
record Transposer(MachineAccess host, Direction face, BlockPos target) {
    Transposer(MachineAccess host,Direction face) { this(host,face,null); }
    private static final List<String> READS = List.of("getInventoryName","getInventorySize","getAllStacks","getItem",
            "getStackInSlot","getSlotStackSize","getSlotMaxStackSize","compareStacks","areStacksEquivalent");

    static final ComponentType<Transposer> INVENTORY = new ComponentType<>("inventory_controller",inventoryMethods());
    static final ComponentType<Transposer> TANK = new ComponentType<>("tank_controller",tankMethods());
    static final ComponentType<Transposer> TYPE = new ComponentType<>("transposer",methods());

    private static Map<String,Callback<Transposer>> methods() {
        var methods = inventoryMethods();
        methods.putAll(tankMethods());
        methods.put("transferItem",new Callback<>("Move items between two sides",(d,c,a) -> d.transfer(a)));
        methods.put("transferFluid",new Callback<>("Move a bucket between cauldrons",(d,c,a) -> {
            var result = d.fluid(a);
            if (Boolean.TRUE.equals(result[0])) c.pause(5);
            return result;
        }));
        return methods;
    }

    private static Direction side(Arguments args,int index) {
        int value = args.checkInteger(index);
        if (value < 0 || value > 5) throw new IllegalArgumentException("invalid side");
        return Direction.values()[value];
    }

    private BlockPos pos(Direction side) { return target==null ? host.device.getBlockPos().relative(side) : target; }

    private static Map<String,Callback<Transposer>> inventoryMethods() {
        var methods = new HashMap<String,Callback<Transposer>>();
        for (String name : READS)
            methods.put(name,new Callback<>("Inspect adjacent inventory",(d,c,a) -> d.inspect(name,a)));
        for (String name : List.of("store","compareStackToDatabase")) {
            methods.put(name,new Callback<>("Access a database entry",(d,c,a) -> {
                var inv = d.host.inventory(d.pos(side(a,0)));
                if (inv == null) return new Object[]{null,"no inventory"};
                if (!(c.device(UUID.fromString(a.checkString(2))) instanceof RobotDatabase db))
                    return new Object[]{null,"no such database"};
                return new Object[]{db.inspect(inv.getItem(slot(a,1,inv.getContainerSize())),a,3,name.equals("store"))};
            }));
        }
        return methods;
    }

    private Object[] inspect(String name, Arguments a) {
        var pos = pos(face == null ? side(a,0) : face);
        var inv = host.inventory(pos);
        if (inv == null) return new Object[]{null,"no inventory"};
        int size = inv.getContainerSize();
        if (name.equals("getInventoryName")) return new Object[]{BuiltInRegistries.BLOCK.getKey(host.device.getLevel().getBlockState(pos).getBlock()).toString()};
        if (name.equals("getInventorySize")) return new Object[]{size};
        if (name.equals("getAllStacks")) {
            var stacks = new HashMap<Integer,Object>();
            for (int i=0; i<size; i++) if (!inv.getItem(i).isEmpty()) stacks.put(i+1,describe(inv.getItem(i)));
            return new Object[]{stacks};
        }
        int i = face == null ? 1 : 0;
        var stack = inv.getItem(slot(a,i,size));
        return new Object[]{switch (name) {
            case "compareStacks" -> a.isDefined(i+2) && a.checkBoolean(i+2)
                    ? ItemStack.isSameItemSameComponents(stack,inv.getItem(slot(a,i+1,size)))
                    : ItemStack.isSameItem(stack,inv.getItem(slot(a,i+1,size)));
            case "areStacksEquivalent" -> RobotUpgrades.equivalent(stack,inv.getItem(slot(a,i+1,size)));
            case "getSlotStackSize" -> stack.getCount();
            case "getSlotMaxStackSize" -> stack.isEmpty() ? 0 : inv.getMaxStackSize(stack);
            default -> describe(stack);
        }};
    }

    private static int[] slots(Container inv, Direction face) {
        return inv instanceof WorldlyContainer sided ? sided.getSlotsForFace(face)
                : java.util.stream.IntStream.range(0,inv.getContainerSize()).toArray();
    }

    private static int move(Container src, Direction from, int source, Container dst, Direction to, int sink, int count) {
        int moved = 0;
        var targets = slots(dst,to);
        for (int i : slots(src,from)) {
            if (source >= 0 && source != i) continue;
            var stack = src.getItem(i);
            if (stack.isEmpty() || !src.canTakeItem(dst,i,stack)
                    || src instanceof WorldlyContainer sided && !sided.canTakeItemThroughFace(i,stack,from)) continue;
            for (int j : targets) {
                if (sink >= 0 && sink != j || src == dst && i == j || !dst.canPlaceItem(j,stack)
                        || dst instanceof WorldlyContainer sided && !sided.canPlaceItemThroughFace(j,stack,to)) continue;
                int n = Math.min(count-moved,Math.min(stack.getCount(),RobotCargo.room(dst,j,stack)));
                if (n <= 0) continue;
                var taken = src.removeItem(i,n);
                if (taken.isEmpty()) continue;
                moved += taken.getCount();
                dst.setItem(j,taken.copyWithCount(dst.getItem(j).getCount()+taken.getCount()));
                src.setChanged();
                dst.setChanged();
                if (moved == count) return moved;
                stack = src.getItem(i);
                if (stack.isEmpty()) break;
            }
        }
        return moved;
    }

    private Object[] transfer(Arguments a) {
        var from = side(a,0);
        var to = side(a,1);
        var src = host.inventory(pos(from));
        var dst = host.inventory(pos(to));
        if (src == null || dst == null) return new Object[]{null,"no inventory"};
        int count = a.isDefined(2) ? Math.clamp(a.checkInteger(2),0,64) : 64;
        int source = a.isDefined(3) ? slot(a,3,src.getContainerSize()) : -1;
        int sink = a.isDefined(4) ? slot(a,4,dst.getContainerSize()) : -1;
        if (src == dst && (source < 0 || sink < 0)) return new Object[]{0};
        if (!host.device.battery().consume(1)) return new Object[]{null,"not enough energy"};
        return new Object[]{move(src,from.getOpposite(),source,dst,to.getOpposite(),sink,count)};
    }

    private static Map<String,Callback<Transposer>> tankMethods() {
        var methods = new HashMap<String,Callback<Transposer>>();
        for (var name : List.of("getTankCount","getTankLevel","getTankCapacity","getFluidInTank")) {
            methods.put(name,new Callback<>("Inspect a tank",(d,c,a) -> {
                var pos = d.pos(side(a,0));
                var tank = d.host.allowed(pos) ? RobotTanks.contents(d.host.device.getLevel().getBlockState(pos)) : null;
                if (tank == null) return new Object[]{null,"no tank"};
                if (a.isDefined(1)) slot(a,1,1);
                var info = RobotTanks.describe(tank.fluid(),tank.amount(),1000);
                return new Object[]{switch (name) {
                    case "getTankCount" -> 1;
                    case "getTankLevel" -> tank.amount();
                    case "getTankCapacity" -> 1000;
                    default -> a.isDefined(1) ? info : List.of(info);
                }};
            }));
        }
        return methods;
    }

    private Object[] fluid(Arguments a) {
        var src = pos(side(a,0));
        var dst = pos(side(a,1));
        if (a.isDefined(3)) slot(a,3,1);
        if (!host.allowed(src) || !host.allowed(dst) || a.isDefined(2) && a.checkInteger(2)<1000) return new Object[]{false,0};
        var level = host.device.getLevel();
        var state = level.getBlockState(src);
        var tank = RobotTanks.contents(state);
        if (tank == null || tank.amount()!=1000 || state.liquid() || !level.getBlockState(dst).is(Blocks.CAULDRON))
            return new Object[]{false,0};
        if (!host.device.battery().consume(1)) return new Object[]{null,"not enough energy"};
        if (!level.setBlock(src,Blocks.CAULDRON.defaultBlockState(),Block.UPDATE_CLIENTS)) return new Object[]{false,0};
        if (!level.setBlock(dst,state,Block.UPDATE_CLIENTS)) {
            level.setBlockAndUpdate(src,state);
            return new Object[]{false,0};
        }
        level.updateNeighborsAt(src,Blocks.CAULDRON,null);
        level.updateNeighborsAt(dst,state.getBlock(),null);
        return new Object[]{true,1000};
    }

    Component<Transposer> driver(Block block) {
        var level = host.device.getLevel();
        var pos = pos(face);
        var entity = level.getBlockEntity(pos);
        var methods = new HashMap<String,Callback<Transposer>>();
        String name = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (entity instanceof Container) {
            for (var read : READS) methods.put(read,INVENTORY.methods().get(read));
            methods.put("transferStack",new Callback<>("Move between slots",(d,c,a) -> {
                var inv = host.inventory(pos);
                if (inv == null) return new Object[]{null,"no inventory"};
                int n = inv.getContainerSize();
                var side = face.getOpposite();
                return new Object[]{move(inv,side,slot(a,0,n),inv,side,slot(a,1,n),
                        a.isDefined(2) ? Math.clamp(a.checkInteger(2),0,64) : 64)>0};
            }));
        }
        if (block == Blocks.NOTE_BLOCK) {
            methods.put("getPitch",new Callback<>("Pitch from 1 to 25",(d,c,a) -> new Object[]{level.getBlockState(pos).getValue(NoteBlock.NOTE)+1}));
            for (var action : List.of("setPitch","trigger")) methods.put(action,new Callback<>("Tune or play",(d,c,a) -> {
                if (!host.allowed(pos) || !level.getBlockState(pos).is(block)) return new Object[]{false};
                if (a.isDefined(0) || action.equals("setPitch")) {
                    int pitch = slot(a,0,25);
                    level.setBlockAndUpdate(pos,level.getBlockState(pos).setValue(NoteBlock.NOTE,pitch));
                }
                if (action.equals("trigger")) {
                    if (!level.isEmptyBlock(pos.above())) return new Object[]{false};
                    level.blockEvent(pos,block,0,0);
                }
                return new Object[]{true};
            }));
        } else if (entity instanceof AbstractFurnaceBlockEntity) {
            name = "furnace";
            methods.put("getBurnTime",field("lit_time_remaining"));
            methods.put("getCurrentItemBurnTime",field("lit_total_time"));
            methods.put("getCookTime",field("cooking_time_spent"));
            methods.put("getTotalCookTime",field("cooking_total_time"));
            methods.put("isBurning",new Callback<>("Burning",(d,c,a) -> new Object[]{level.getBlockState(pos).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)}));
        } else if (block == Blocks.BREWING_STAND) methods.put("getBrewTime",field("BrewTime"));
        else if (block == Blocks.BEACON) {
            methods.put("getLevels",field("Levels"));
            methods.put("getPrimaryEffect",field("primary_effect"));
            methods.put("getSecondaryEffect",field("secondary_effect"));
        } else if (entity instanceof ComparatorBlockEntity) {
            methods.put("getOutputSignal",new Callback<>("Comparator output",(d,c,a) ->
                    new Object[]{((ComparatorBlockEntity)level.getBlockEntity(pos)).getOutputSignal()}));
        } else if (entity instanceof JukeboxBlockEntity) {
            for (var action : List.of("getRecord","play","stop")) methods.put(action,new Callback<>("Jukebox",(d,c,a) -> {
                if (!(host.inventory(pos) instanceof JukeboxBlockEntity box)) return new Object[]{null,"no jukebox"};
                if (action.equals("getRecord")) return new Object[]{describe(box.getTheItem())};
                if (action.equals("play")) box.tryForcePlaySong();
                else box.getSongPlayer().stop(level,box.getBlockState());
                return new Object[]{box.getSongPlayer().isPlaying()};
            }));
        }
        if (target!=null) methods.replaceAll((key,method)->new Callback<>(method.doc(),(d,c,a)->{
            if (!host.allowed(pos) || !level.getBlockState(pos).is(block) || level.getBlockEntity(pos)!=entity)
                return new Object[]{null,"remote block unavailable"};
            return method.handler().call(d,c,a);
        }));
        return methods.isEmpty() ? null : new Component<>(new ComponentType<>(name,methods),this);
    }

    private static Callback<Transposer> field(String key) {
        return new Callback<>("Read "+key,(d,c,a) -> {
            var level = d.host.device.getLevel();
            var tag = level.getBlockEntity(d.pos(d.face)).saveCustomOnly(level.registryAccess());
            return new Object[]{key.endsWith("_effect") ? tag.getStringOr(key,"") : tag.getIntOr(key,0)};
        });
    }
}
