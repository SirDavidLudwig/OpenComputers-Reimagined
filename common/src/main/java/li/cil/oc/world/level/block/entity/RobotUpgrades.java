package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.world.item.RobotUpgrade;
import li.cil.oc.world.item.RobotUpgrade.Type;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Map.entry;
import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static li.cil.oc.world.item.RobotUpgrade.Type.*;
import static net.minecraft.core.component.DataComponents.*;

final class RobotUpgrades {
    private final RobotComputer owner;
    private final RobotCargo cargo;
    private final EnumMap<Type, ItemStack> installed = new EnumMap<>(Type.class);
    int cargoSize = RobotComputer.CARGO_SIZE;
    private int baseCapacity = 20000;
    private final List<RobotDatabase> databases = new ArrayList<>();
    private final Map<String,RobotDatabase> addresses = new java.util.HashMap<>();
    RobotTanks tanks;
    private RobotChunkloader loader;
    private MotionSensor sensor;
    private double xp;
    private int burn;
    private ItemStack fuel = ItemStack.EMPTY;

    RobotUpgrades(RobotComputer owner) {
        this.owner = owner;
        cargo = owner.cargo;
        tanks = new RobotTanks(owner);
    }

    void install(List<ItemStack> frame) {
        installed.clear();
        databases.clear();
        tanks = new RobotTanks(owner);
        cargoSize = owner.drone == null ? RobotComputer.CARGO_SIZE : 0;
        baseCapacity = owner.drone == null ? 20000 : 5000;
        for (var stack : frame) {
            var type = RobotUpgrade.typeOf(stack);
            if (type == null) continue;
            installed.put(type, stack);
            switch (type) {
                case DATABASE_1, DATABASE_2, DATABASE_3 -> databases.add(new RobotDatabase(owner,stack,type.tier));
                case TANK -> tanks.add(stack);
                case INVENTORY -> cargoSize = owner.drone == null ? Math.min(RobotComputer.MAX_CARGO, cargoSize + 16) : Math.min(8,cargoSize+4);
                case BATTERY_1, BATTERY_2, BATTERY_3 -> baseCapacity += 5000 * (1 + type.tier);
            }
        }
        sensor = has(MOTION_SENSOR) ? new MotionSensor(owner) : null;
        if (sensor != null) sensor.setSensitivity(installed.get(MOTION_SENSOR).getOrDefault(CUSTOM_DATA,CustomData.EMPTY)
                .copyTag().getDoubleOr("oc_sensitivity",0.4));
        var generator = installed.getOrDefault(GENERATOR, ItemStack.EMPTY);
        fuel = generator.getOrDefault(CONTAINER, ItemContainerContents.EMPTY).copyOne();
        burn = generator.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag().getIntOr("oc_burn", 0);
        xp = installed.getOrDefault(EXPERIENCE, ItemStack.EMPTY).getOrDefault(CUSTOM_DATA, CustomData.EMPTY)
                .copyTag().getDoubleOr("oc_xp", 0);
    }

    void save() {
        tanks.save();
        if (sensor != null) CustomData.update(CUSTOM_DATA,installed.get(MOTION_SENSOR),
                tag -> tag.putDouble("oc_sensitivity",sensor.sensitivity));
        databases.forEach(RobotDatabase::save);
        if (installed.containsKey(GENERATOR)) {
            var stack = installed.get(GENERATOR);
            stack.set(CONTAINER, ItemContainerContents.fromItems(List.of(fuel)));
            CustomData.update(CUSTOM_DATA, stack, tag -> tag.putInt("oc_burn", burn));
        }
        if (installed.containsKey(EXPERIENCE))
            CustomData.update(CUSTOM_DATA, installed.get(EXPERIENCE), tag -> tag.putDouble("oc_xp", xp));
    }

    boolean has(Type type) { return installed.containsKey(type); }

    private <T> void attach(CaseComputer session, ComponentType<T> type, T device) {
        session.neighbor(owner.address(),type.name()).attach(new Component<>(type,device),NEIGHBORS);
    }

    RobotDatabase database(String address) {
        var db = addresses.get(address);
        if (db == null) throw new IllegalArgumentException("no such database");
        return db;
    }

    void attach(CaseComputer session) {
        if (owner.drone != null && has(LEASH)) attach(session,DroneEntity.LEASH,owner.drone);
        if (sensor != null) sensor.connect(session.neighbor(owner.address(),"motion_sensor"),NEIGHBORS);
        addresses.clear();
        for (int i = 0; i < databases.size(); i++) {
            var node = session.neighbor(owner.address(),"database/" + i);
            addresses.put(node.address().toString(),databases.get(i));
            node.attach(new Component<>(RobotDatabase.TYPE,databases.get(i)),NEIGHBORS);
        }
        if (has(TANK_CONTROLLER)) attach(session,RobotTanks.TYPE,tanks);
        if (has(TRADING)) attach(session,RobotTrading.TYPE,new RobotTrading(owner));
        if (has(NAVIGATION)) attach(session,RobotNavigation.TYPE,new RobotNavigation(owner,installed.get(NAVIGATION)));
        if (has(SIGN)) attach(session,RobotTools.SIGN,new RobotTools(owner,false));
        if (has(PISTON) || has(STICKY_PISTON)) attach(session,RobotTools.PISTON,new RobotTools(owner,has(STICKY_PISTON)));
        if (has(CHUNKLOADER)) {
            loader = new RobotChunkloader(owner);
            attach(session,RobotChunkloader.TYPE,loader);
        }
        if (installed.containsKey(GEOLYZER))
            session.neighbor(owner.address(), "geolyzer").attach(Geolyzer.component(owner), NEIGHBORS);
        for (var type : installed.keySet()) {
            var contract = switch (type) {
                case INVENTORY_CONTROLLER -> CONTROLLER;
                case CRAFTING -> CRAFTER;
                case GENERATOR -> GENERATOR_API;
                case TRACTOR_BEAM -> BEAM;
                case EXPERIENCE -> EXPERIENCE_API;
                default -> null;
            };
            if (contract != null) attach(session,contract,this);
        }
    }

    private static final ComponentType<RobotUpgrades> BEAM = new ComponentType<>("tractor_beam", Map.of(
            "suck", new Callback<>("Collect a nearby item stack", (d,c,a) -> {
                int n = d.cargo.collect(new AABB(d.owner.getBlockPos()).inflate(3), 64);
                if (n > 0) c.pause(8);
                return new Object[]{n > 0};
            })));

    private static final ComponentType<RobotUpgrades> CONTROLLER = new ComponentType<>("inventory_controller", Map.ofEntries(
            entry("storeInternal", databaseEntry(false,true)),
            entry("compareToDatabase", databaseEntry(false,false)),
            entry("store", databaseEntry(true,true)),
            entry("compareStackToDatabase", databaseEntry(true,false)),
            entry("equip", new Callback<>("Swap selected item and tool", (d,c,a) -> {
                if (d.cargoSize==0) return new Object[]{false,"no inventory"};
                int slot = d.owner.selectedSlot();
                if (d.cargo.count(slot) > 1) return new Object[]{false, "select a single item"};
                d.cargo.swap(slot, d.cargoSize);
                return new Object[]{true};
            })),
            entry("getStackInInternalSlot", new Callback<>("Inspect cargo", (d,c,a) -> new Object[]{
                    d.cargoSize==0 ? null : describe(d.cargo.getItem(a.isDefined(0) ? slot(a, 0, d.cargoSize) : d.owner.selectedSlot()))})),
            entry("isEquivalentTo", new Callback<>("Compare item tags", (d,c,a) -> new Object[]{
                    equivalent(d.cargo.getItem(d.owner.selectedSlot()), d.cargo.getItem(slot(a,0,d.cargoSize)))})),
            entry("areStacksEquivalent", external((inv,a) -> equivalent(stack(inv,a,1), stack(inv,a,2)))),
            entry("getItemInventorySize", new Callback<>("Size of a carried shulker box", (d,c,a) ->
                    d.box(a).isEmpty() ? new Object[]{0, "no item inventory"} : new Object[]{27})),
            entry("dropIntoItemInventory", new Callback<>("Load a carried box", (d,c,a) -> d.transferBox(a,true))),
            entry("suckFromItemInventory", new Callback<>("Unload a carried box", (d,c,a) -> d.transferBox(a,false))),
            entry("getInventoryName", external((inv,a) -> BuiltInRegistries.BLOCK.getKey(
                    ((net.minecraft.world.level.block.entity.BlockEntity)inv).getBlockState().getBlock()).toString())),
            entry("getAllStacks", external((inv,a) -> {
                var stacks = new java.util.LinkedHashMap<Integer,Object>();
                for (int i = 0; i < inv.getContainerSize(); i++)
                    if (!inv.getItem(i).isEmpty()) stacks.put(i + 1, describe(inv.getItem(i)));
                return stacks;
            })),
            entry("getInventorySize", external((inv,a) -> inv.getContainerSize())),
            entry("getStackInSlot", external((inv,a) -> describe(stack(inv,a,1)))),
            entry("getSlotStackSize", external((inv,a) -> stack(inv,a,1).getCount())),
            entry("getSlotMaxStackSize", external((inv,a) -> {
                var item = stack(inv,a,1);
                return item.isEmpty() ? 0 : inv.getMaxStackSize(item);
            })),
            entry("compareStacks", external((inv,a) -> a.isDefined(3) && a.checkBoolean(3)
                    ? ItemStack.isSameItemSameComponents(stack(inv,a,1), stack(inv,a,2))
                    : ItemStack.isSameItem(stack(inv,a,1), stack(inv,a,2)))),
            entry("dropIntoSlot", new Callback<>("Insert into a slot", (d,c,a) -> d.exchange(a,true))),
            entry("suckFromSlot", new Callback<>("Extract from a slot", (d,c,a) -> d.exchange(a,false)))
    ));

    static boolean equivalent(ItemStack left, ItemStack right) {
        if (left.isEmpty() || right.isEmpty()) return left.isEmpty() && right.isEmpty();
        return left.typeHolder().tags().anyMatch(right.typeHolder()::is);
    }

    private ItemStack box(Arguments args) {
        var stack = cargo.getItem(slot(args, 0, cargoSize));
        return stack.is(ItemTags.SHULKER_BOXES) && stack.getCount() == 1 && !stack.has(LOCK)
                && !stack.has(CONTAINER_LOOT) && !stack.has(BLOCK_ENTITY_DATA)
                && stack.getOrDefault(CONTAINER, ItemContainerContents.EMPTY).size() <= 27 ? stack : ItemStack.EMPTY;
    }

    private Object[] transferBox(Arguments args, boolean drop) {
        var box = box(args);
        if (box.isEmpty()) return new Object[]{0, "no item inventory"};
        int index = slot(args, 1, 27);
        if (drop && !cargo.getItem(owner.selectedSlot()).getItem().canFitInsideContainerItems()) return new Object[]{0};
        var contents = new SimpleContainer(27);
        box.getOrDefault(CONTAINER, ItemContainerContents.EMPTY).copyInto(contents.getItems());
        int moved = cargo.exchange(contents, null, index, count(args, 2), drop);
        if (moved > 0) box.set(CONTAINER, ItemContainerContents.fromItems(contents.getItems()));
        return new Object[]{moved};
    }

    private static Callback<RobotUpgrades> databaseEntry(boolean external, boolean store) {
        return new Callback<>(store ? "Store an item descriptor" : "Compare against an item descriptor",(d,c,a) -> {
            var inv = external ? d.cargo.adjacent(d.side(a)) : d.cargo;
            if (inv == null) return new Object[]{null,"no inventory"};
            int index = external ? 1 : 0;
            var stack = inv.getItem(slot(a,index,external ? inv.getContainerSize() : d.cargoSize));
            return new Object[]{d.database(a.checkString(index+1)).inspect(stack,a,index+2,store)};
        });
    }

    static int slot(Arguments args, int index, int size) {
        int slot = args.checkInteger(index);
        if (slot < 1 || slot > size) throw new IllegalArgumentException("invalid slot");
        return slot - 1;
    }

    private static ItemStack stack(Container inv, Arguments args, int index) {
        return inv.getItem(slot(args, index, inv.getContainerSize()));
    }

    static Map<String,Object> describe(ItemStack stack) {
        if (stack.isEmpty()) return null;
        return Map.of("name", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                "label", stack.getHoverName().getString(), "size", stack.getCount(), "maxSize", stack.getMaxStackSize(),
                "damage", stack.getDamageValue(), "maxDamage", stack.getMaxDamage(), "hasTag", !stack.getComponentsPatch().isEmpty());
    }

    Direction side(Arguments args) {
        if (owner.drone != null) {
            int side = args.checkInteger(0);
            if (side >= 0 && side < 6) return Direction.values()[side];
            throw new IllegalArgumentException("unsupported side");
        }
        return switch (args.checkInteger(0)) {
            case 0 -> Direction.DOWN;
            case 1 -> Direction.UP;
            case 3 -> owner.front();
            default -> throw new IllegalArgumentException("unsupported side");
        };
    }

    private static Callback<RobotUpgrades> external(java.util.function.BiFunction<Container,Arguments,Object> read) {
        return new Callback<>("Inspect an adjacent inventory", (d,c,a) -> {
            var inv = d.cargo.adjacent(d.side(a));
            return inv == null ? new Object[]{null, "no inventory"} : new Object[]{read.apply(inv,a)};
        });
    }

    private static int count(Arguments args, int index) {
        return args.isDefined(index) ? Math.clamp(args.checkInteger(index), 0, 64) : 64;
    }

    private Object[] exchange(Arguments args, boolean drop) {
        var side = side(args);
        var inv = cargo.adjacent(side);
        if (inv == null) return new Object[]{null, "no inventory"};
        int index = slot(args, 1, inv.getContainerSize());
        int moved = cargo.exchange(inv, side.getOpposite(), index, count(args, 2), drop);
        return new Object[]{drop || moved == 0 ? moved > 0 : moved};
    }

    private static final ComponentType<RobotUpgrades> CRAFTER = new ComponentType<>("crafting", Map.of(
            "craft", new Callback<>("Craft in the top left 3x3 cargo slots", (d,c,a) -> d.craft(count(a,0)))));

    private Object[] craft(int wanted) {
        var level = (ServerLevel)owner.getLevel();
        int made = 0;
        net.minecraft.world.item.crafting.CraftingRecipe first = null;
        while (made < wanted) {
            var grid = new ArrayList<ItemStack>();
            for (int i = 0; i < 9; i++) grid.add(cargo.getItem(i + i / 3).copy());
            var positioned = CraftingInput.ofPositioned(3, 3, grid);
            var input = positioned.input();
            var match = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level).orElse(null);
            if (match == null || first != null && first != match.value()) break;
            first = match.value();
            var result = first.assemble(input);
            if (result.isEmpty() || !result.isItemEnabled(level.enabledFeatures())) break;
            // Commit one whole recipe, including buckets and other remainders, or nothing.
            var next = new SimpleContainer(cargoSize);
            for (int i = 0; i < cargoSize; i++) next.setItem(i, cargo.getItem(i).copy());
            var leftovers = first.getRemainingItems(input);
            for (int i = 0; i < input.size(); i++) {
                int slot = (positioned.top() + i / input.width()) * 4 + positioned.left() + i % input.width();
                if (!input.getItem(i).isEmpty()) next.removeItem(slot, 1);
                var rest = leftovers.get(i);
                if (rest.isEmpty()) continue;
                if (next.getItem(slot).isEmpty()) next.setItem(slot, rest);
                else if (cargo.insert(next, rest, rest.getCount(), false) != rest.getCount()) return new Object[]{made > 0, made};
            }
            if (cargo.insert(next, result, result.getCount(), false) != result.getCount()) break;
            for (int i = 0; i < cargoSize; i++) cargo.setItem(i, next.getItem(i));
            made += result.getCount();
        }
        return new Object[]{made > 0, made};
    }

    private static final ComponentType<RobotUpgrades> GENERATOR_API = new ComponentType<>("generator", Map.of(
            "count", new Callback<>("Queued fuel", (d,c,a) -> d.fuel.isEmpty() ? new Object[]{0}
                    : new Object[]{d.fuel.getCount(), d.fuel.getHoverName().getString()}),
            "insert", new Callback<>("Queue selected fuel", (d,c,a) -> d.queue(count(a,0))),
            "remove", new Callback<>("Return unburned fuel", (d,c,a) -> {
                int n = d.cargo.insert(d.cargo, d.fuel, count(a,0), false);
                d.fuel.shrink(n);
                return new Object[]{n > 0, n};
            })));

    private int burnTime(ItemStack stack) {
        var fuel = stack.get(COOKING_FUEL);
        if (fuel == null) return 0;
        var level = (ServerLevel)owner.getLevel();
        var pos = owner.getBlockPos();
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.BLOCK_ENTITY, owner.drone == null ? level.getBlockEntity(pos) : owner)
                .withParameter(LootContextParams.BLOCK_STATE, owner.drone == null ? level.getBlockState(pos) : owner.getBlockState())
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withParameter(LootContextParams.CONTAINER, cargo).create(LootContextParamSets.CONTAINER_PROCESS);
        return fuel.burnTime().get(new LootContext.Builder(params).create(Optional.empty()), 0);
    }

    private Object[] queue(int count) {
        if (cargoSize==0) return new Object[]{false,"no inventory"};
        var stack = cargo.getItem(owner.selectedSlot());
        if (burnTime(stack) <= 0) return new Object[]{null, "not fuel"};
        if (!fuel.isEmpty() && !ItemStack.isSameItemSameComponents(fuel, stack)) return new Object[]{null, "different fuel"};
        int n = Math.min(Math.min(count, stack.getCount()), stack.getMaxStackSize() - fuel.getCount());
        if (n <= 0) return new Object[]{false};
        fuel = stack.copyWithCount(fuel.getCount() + n);
        cargo.removeItem(owner.selectedSlot(), n);
        return new Object[]{true, n};
    }

    void tick() {
        if (loader != null) loader.tick();
        if (sensor != null) sensor.tick();
        var power = owner.power();
        if (power.unlimited() || power.stored() >= power.capacity()) return;
        var level = owner.getLevel();
        var above = owner.getBlockPos().above();
        if (installed.containsKey(SOLAR_GENERATOR) && level.isBrightOutside()
                && level.getBlockState(above).propagatesSkylightDown() && level.canSeeSky(above)
                && !level.isRainingAt(above) && power.charge(1) > 0) owner.setChanged();
        if (burn <= 0 && !fuel.isEmpty()) {
            int ticks = burnTime(fuel);
            if (ticks <= 0) return;
            var container = fuel.getItem().getCraftingRemainder();
            if (container != null && cargo.insert(cargo, container.create(), 1, false) == 0) return;
            fuel.shrink(1);
            burn = ticks;
        }
        if (burn > 0) {
            burn--;
            power.charge(4);
            owner.setChanged();
        }
    }

    private static final ComponentType<RobotUpgrades> EXPERIENCE_API = new ComponentType<>("experience", Map.of(
            "level", new Callback<>("Current experience level", (d,c,a) -> new Object[]{d.level()}),
            "consume", new Callback<>("Consume a bottle or enchanted item", (d,c,a) -> {
                if (d.cargoSize==0) return new Object[]{false,"no inventory"};
                var stack = d.cargo.getItem(d.owner.selectedSlot());
                int points = stack.is(Items.EXPERIENCE_BOTTLE) ? 7 : 0;
                var enchants = stack.getOrDefault(STORED_ENCHANTMENTS, stack.getEnchantments());
                for (var entry : enchants.entrySet()) points += entry.getKey().value().getMinCost(entry.getIntValue());
                if (points <= 0 || d.level() >= 30 || stack.has(CONTAINER)) return new Object[]{false};
                d.cargo.removeItem(d.owner.selectedSlot(), 1);
                d.gain(points);
                return new Object[]{true};
            })));

    private double level() { return Math.min(30, xp < 50 ? xp / 50 : 1 + Math.sqrt(xp - 50) / 8); }
    int capacity() { return baseCapacity + (int)level() * 5000; }

    void gain(double points) {
        if (!installed.containsKey(EXPERIENCE)) return;
        xp += points;
        owner.power().resize(capacity());
        owner.setChanged();
    }
}
