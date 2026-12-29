package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.menu.ExtendedMenuDataProvider;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.inventory.WorkshopMenu;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.item.OCItems;
import li.cil.oc.world.item.PortableItem;
import li.cil.oc.world.item.RobotUpgrade;
import li.cil.oc.world.item.RobotContainer;
import li.cil.oc.world.level.block.ComputerCaseBlock;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.NormalCraftingRecipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;

import static net.minecraft.core.component.DataComponents.CONTAINER;
import static net.minecraft.core.component.DataComponents.MAX_STACK_SIZE;

public final class WorkshopEntity extends WiredEntity implements ExtendedMenuDataProvider<Boolean> {
    public static final int CASE = CaseSocket.CASE_SLOTS, SCREEN = CASE + 1, KEYBOARD = SCREEN + 1, DEVICE = KEYBOARD + 1;
    public static final int BAYS = DEVICE + 1 + 6, SLOTS = BAYS + 3;
    public final SimpleContainer slots = new SimpleContainer(SLOTS) {
        @Override public void setChanged() {
            super.setChanged();
            WorkshopEntity.this.setChanged();
        }
    };
    private final boolean reverse;
    private int remaining, total;
    private double reserve;
    private boolean stalled;

    public WorkshopEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.WORKSHOP.get(), pos, state);
        reverse = state.is(OCBlocks.DISASSEMBLER.get());
    }

    @Override Node createPort() {
        var node = super.createPort();
        node.addBuffer().configure(100, reserve, OCConfig.UNLIMITED_POWER.get());
        return node;
    }

    public static int microTier(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!id.getNamespace().equals(OpenComputers.MOD_ID)) return 0;
        return switch (id.getPath()) {
            case "microcontroller_case_1" -> 1;
            case "microcontroller_case_2" -> 2;
            case "microcontroller_case_creative" -> 4;
            default -> 0;
        };
    }

    public static int portableTier(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!id.getNamespace().equals(OpenComputers.MOD_ID)) return 0;
        return switch (id.getPath()) {
            case "drone_case_1","tablet_case_1" -> 1;
            case "drone_case_2","tablet_case_2" -> 2;
            case "drone_case_creative","tablet_case_creative" -> 4;
            default -> 0;
        };
    }

    public static boolean droneCase(ItemStack stack) {
        return portableTier(stack) > 0 && BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().startsWith("drone");
    }

    public static int portableLimit(int index, int tier, boolean drone) {
        if (index >= BAYS) return 0;
        if (index > DEVICE) {
            int slot = index - DEVICE;
            if (tier == 4) return 3;
            if (drone) return Math.max(0,tier + 2 - slot);
            return slot == 1 ? 3 : slot == 2 ? 2 : slot == 3 ? tier : 0;
        }
        if (index == KEYBOARD) return drone ? 0 : 1;
        if (index >= CASE) return 0;
        return switch (CaseSocket.values()[index]) {
            case CPU -> tier == 4 ? 4 : drone ? 1 : tier + 1;
            case RAM2 -> drone && tier == 1 ? 0 : tier == 4 ? 3 : drone ? 1 : 2;
            case RAM1 -> tier == 4 ? 3 : drone ? 1 : 2;
            case CARD1 -> tier == 4 || !drone && tier == 2 ? 3 : 2;
            case CARD2 -> tier == 4 ? 3 : drone && tier == 1 ? 1 : 2;
            case CARD3 -> tier == 4 ? 3 : 0;
            case HDD1 -> drone ? 0 : tier == 4 ? 3 : 2;
            case FLOPPY -> drone ? 0 : 1;
            case EEPROM -> 1;
            default -> 0;
        };
    }

    private static boolean portableAccepts(int index, ItemStack stack, int tier, boolean drone) {
        int limit = portableLimit(index,tier,drone);
        if (limit == 0) return false;
        if (index == KEYBOARD) return stack.is(OCBlocks.KEYBOARD.get().asItem());
        if (index > DEVICE) {
            var type = RobotUpgrade.typeOf(stack);
            if (type == null || type.tier > limit) return false;
            return switch (type) {
                case CRAFTING, HOVER_1, HOVER_2 -> false;
                case BATTERY_1, BATTERY_2, BATTERY_3, SOLAR_GENERATOR, GEOLYZER, NAVIGATION, MOTION_SENSOR, SIGN, PISTON, STICKY_PISTON -> true;
                default -> drone;
            };
        }
        if (!(stack.getItem() instanceof HardwareItem item) || item.tier() > limit
                || !CaseSocket.values()[index].accepts(stack,4)) return false;
        return switch (item.type) {
            case MODEM -> false;
            case REDSTONE -> item.model == 2;
            case GPU, APU -> !drone;
            default -> true;
        };
    }

    static int tier(ItemStack stack) {
        if (portableTier(stack) != 0) return portableTier(stack);
        if (stack.is(OCBlocks.MICROCONTROLLER.get().asItem())) return 0;
        if (microTier(stack) > 0) return microTier(stack);
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof ComputerCaseBlock pc ? pc.tier : 0;
    }

    public static boolean accepts(int index, ItemStack stack, ItemStack base) {
        if (index == CASE) return tier(stack) > 0;
        if (index >= BAYS) {
            if (index >= SLOTS || portableTier(base)>0 || microTier(base)>0 || tier(base)==0) return false;
            boolean drive=stack.is(OCBlocks.DISK_DRIVE.get().asItem());
            if (!drive && !(stack.getItem() instanceof RobotContainer)) return false;
            int limit = switch (tier(base)) {
                case 1 -> index == BAYS ? 2 : 1;
                case 2 -> SLOTS-index;
                case 3 -> index == BAYS ? 3 : 2;
                case 4 -> 3;
                default -> 0;
            };
            var contents = stack.getOrDefault(CONTAINER,ItemContainerContents.EMPTY);
            int code=drive ? RobotContainer.DRIVE : ((RobotContainer)stack.getItem()).code;
            return (drive || ((RobotContainer)stack.getItem()).tier()<=limit)
                    && (contents.size()==0 || contents.size()==1 && RobotContainer.accepts(code,contents.copyOne()));
        }
        int portable = portableTier(base);
        if (portable > 0 && index != DEVICE) return portableAccepts(index,stack,portable,droneCase(base));
        int micro = microTier(base);
        if (micro > 0 && index != DEVICE) {
            if (index > DEVICE) {
                if (index > DEVICE+1 && micro != 4) return false;
                if (stack.is(OCBlocks.TRANSPOSER.get().asItem())) return true;
                return switch (RobotUpgrade.typeOf(stack)) {
                    case PISTON, STICKY_PISTON, SIGN, GEOLYZER, MOTION_SENSOR, BATTERY_1, BATTERY_2 -> true;
                    case CHUNKLOADER, SOLAR_GENERATOR, BATTERY_3 -> micro > 1;
                    case null, default -> false;
                };
            }
            if (index >= SCREEN || index == CaseSocket.HDD1.ordinal() || index == CaseSocket.HDD2.ordinal()
                    || index == CaseSocket.FLOPPY.ordinal() || index == CaseSocket.RAM2.ordinal() && micro == 1) return false;
            if (stack.getItem() instanceof HardwareItem item && (item.type == HardwareItem.Type.GPU || item.type == HardwareItem.Type.APU)) return false;
            var socket = CaseSocket.values()[index];
            return socket.accepts(stack, micro == 4 || socket.kind != null ? micro : 1);
        }
        if (index == SCREEN) return stack.is(OCBlocks.SCREENS.getFirst().get().asItem());
        if (index == KEYBOARD) return stack.is(OCBlocks.KEYBOARD.get().asItem());
        if (index == DEVICE) return BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(OpenComputers.MOD_ID);
        if (index > DEVICE) {
            var type = RobotUpgrade.typeOf(stack);
            return type != null && type != RobotUpgrade.Type.LEASH && type.tier <= tier(base);
        }
        return tier(base) > 0 && CaseSocket.values()[index].accepts(stack, tier(base));
    }

    static int complexity(List<ItemStack> parts) {
        // Packed containers omit trailing empty slots, including both robot peripherals on a bare controller.
        if (parts.size() <= CASE || parts.size() >= SLOTS || parts.get(CASE).isEmpty()) return -1;
        boolean controller = microTier(parts.get(CASE)) > 0 || portableTier(parts.get(CASE)) > 0;
        if (!controller && (parts.size() < DEVICE || parts.get(SCREEN).isEmpty() || parts.get(KEYBOARD).isEmpty())) return -1;
        if (parts.get(CaseSocket.CPU.ordinal()).isEmpty()
                || parts.get(CaseSocket.RAM1.ordinal()).isEmpty() && parts.get(CaseSocket.RAM2.ordinal()).isEmpty()
                || parts.get(CaseSocket.EEPROM.ordinal()).isEmpty()) return -1;
        int cost = controller ? 0 : 2;
        for (int i = 0; i < Math.min(DEVICE,parts.size()); i++) {
            var stack = parts.get(i);
            if (stack.isEmpty()) continue;
            if (stack.getCount() != 1 || !accepts(i, stack, parts.get(CASE))) return -1;
            if (stack.getItem() instanceof HardwareItem item && i != CaseSocket.CPU.ordinal()
                    && i != CaseSocket.EEPROM.ordinal()) cost += item.tier();
        }
        boolean transposer = false;
        boolean floppy = !parts.get(CaseSocket.FLOPPY.ordinal()).isEmpty();
        var unique = java.util.EnumSet.noneOf(RobotUpgrade.Type.class);
        for (int i = DEVICE; i < parts.size(); i++) {
            var stack = parts.get(i);
            if (stack.isEmpty()) continue;
            if (stack.getCount() != 1 || !accepts(i + 1, stack, parts.get(CASE))) return -1;
            if (i >= BAYS-1) {
                if (stack.is(OCBlocks.DISK_DRIVE.get().asItem())) {
                    if (floppy) return -1;
                    floppy = true;
                    cost += 2;
                } else cost += 2*((RobotContainer)stack.getItem()).tier();
                stack = stack.getOrDefault(CONTAINER,ItemContainerContents.EMPTY).copyOne();
                if (stack.isEmpty() || stack.getItem() instanceof HardwareItem) continue;
            }
            var type = RobotUpgrade.typeOf(stack);
            if (stack.is(OCBlocks.TRANSPOSER.get().asItem())) {
                if (transposer) return -1;
                transposer = true;
                cost++;
                continue;
            }
            if (!unique.add(type) && !type.repeatable()) return -1;
            if (unique.contains(RobotUpgrade.Type.PISTON) && unique.contains(RobotUpgrade.Type.STICKY_PISTON)) return -1;
            if (i < BAYS-1) cost += type.tier;
        }
        return cost;
    }

    // Removable equipment can change after assembly. Never strand an existing robot over budget.
    private static int limit(List<ItemStack> parts) {
        int tier = tier(parts.get(CASE));
        if (microTier(parts.get(CASE)) > 0) return tier == 1 ? 4 : tier == 2 ? 5 : 9001;
        int cpu = ((HardwareItem)parts.get(CaseSocket.CPU.ordinal()).getItem()).tier();
        if (droneCase(parts.get(CASE))) return tier == 4 ? 9001 : tier == 1 ? 5 : 8;
        int limit = switch (tier) { case 1 -> 12; case 2 -> 24; case 3 -> 32; default -> 9001; };
        limit -= 6 * (Math.min(tier, 3) - cpu);
        return portableTier(parts.get(CASE)) > 0 ? limit / 2 + 5 : limit;
    }

    public static ItemStack samplePortable(boolean drone) {
        var parts = new SimpleContainer(DEVICE+3);
        var names = drone
                ? java.util.Map.of(CASE,"drone_case_creative",0,"cpu_3",1,"ram_4",3,"wireless_network_card_2",
                        8,"eeprom",DEVICE,"inventory_upgrade",DEVICE+1,"geolyzer",DEVICE+2,"leash_upgrade")
                : java.util.Map.of(CASE,"tablet_case_creative",0,"apu_creative",1,"ram_4",2,"ram_4",
                        3,"wireless_network_card_2",6,"hard_drive_2",8,"eeprom",9,"openos_disk",DEVICE,"geolyzer");
        names.forEach((index,name) -> parts.setItem(index,new ItemStack(BuiltInRegistries.ITEM.getValue(OpenComputers.id(name)))));
        if (drone) net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                parts.getItem(8),tag -> tag.putBoolean("oc_hover",true));
        return pack(parts.getItems());
    }

    public static ItemStack sampleController() {
        var parts = new SimpleContainer(DEVICE);
        var names = java.util.Map.of(CASE,"microcontroller_case_creative",0,"cpu_3",1,"ram_4",3,"redstone_card",8,"eeprom");
        names.forEach((index,name) -> parts.setItem(index,new ItemStack(BuiltInRegistries.ITEM.getValue(OpenComputers.id(name)))));
        return pack(parts.getItems());
    }

    static ItemStack pack(List<ItemStack> parts) {
        var base = parts.get(CASE);
        var robot = portableTier(base) > 0 ? new ItemStack(droneCase(base) ? OCItems.DRONE.get() : OCItems.TABLET.get())
                : new ItemStack(microTier(base) > 0 ? OCBlocks.MICROCONTROLLER.get() : OCBlocks.ROBOT.get());
        robot.set(MAX_STACK_SIZE, 1);
        robot.set(CONTAINER, ItemContainerContents.fromItems(parts));
        return robot;
    }

    private List<ItemStack> parts() {
        // Keep the original device slot at 13 in saved machines. Packed robots omit this slot.
        var parts = new ArrayList<>(slots.getItems());
        parts.remove(DEVICE);
        return parts;
    }

    static List<ItemStack> portableParts(ItemStack device) {
        if (device.getCount()!=1 || !(device.getItem() instanceof PortableItem item)) return List.of();
        var parts = device.getOrDefault(CONTAINER,ItemContainerContents.EMPTY).itemCopies().toList();
        if (complexity(parts)<0 || portableTier(parts.get(CASE))==0 || droneCase(parts.get(CASE))!=item.drone
                || complexity(parts)>limit(parts)) return List.of();
        return parts;
    }

    public static List<ItemStack> deviceParts(ItemStack device) {
        if (device.getCount()!=1) return List.of();
        var parts = device.getOrDefault(CONTAINER,ItemContainerContents.EMPTY).itemCopies().toList();
        return complexity(parts) < 0 || !device.is(pack(parts).getItem()) ? List.of() : parts;
    }

    public boolean canDisassemble(ItemStack stack) {
        return !stack.isEmpty() && !recover(stack.copyWithCount(1)).isEmpty();
    }

    private List<ItemStack> recover(ItemStack stack) {
        if (stack.getCount() != 1 || !accepts(DEVICE, stack, ItemStack.EMPTY)) return List.of();
        boolean micro = stack.is(OCBlocks.MICROCONTROLLER.get().asItem());
        if (micro || stack.getItem() instanceof PortableItem || stack.is(OCBlocks.ROBOT.get().asItem())) {
            // Plain Creative and legacy chassis have a built-in frame but no installed components.
            if (stack.is(OCBlocks.ROBOT.get().asItem()) && stack.getComponentsPatch().isEmpty()) return List.of(new ItemStack(OCBlocks.CASES.get(2).get()),
                    new ItemStack(OCBlocks.SCREENS.getFirst().get()), new ItemStack(OCBlocks.KEYBOARD.get()));
            return deviceParts(stack);
        }
        // Only reverse a matching single-output recipe. Never turn a configured drive into raw materials.
        var key = ResourceKey.create(Registries.RECIPE, BuiltInRegistries.ITEM.getKey(stack.getItem()));
        var holder = ((ServerLevel)level).recipeAccess().byKey(key).orElse(null);
        if (holder == null || !(holder.value() instanceof NormalCraftingRecipe recipe)
                || recipe.getClass() != ShapedRecipe.class && recipe.getClass() != ShapelessRecipe.class
                || !ItemStack.matches(stack, recipe.assemble(CraftingInput.EMPTY))) return List.of();
        var result = new ArrayList<ItemStack>();
        for (var ingredient : recipe.placementInfo().ingredients()) {
            var part = ingredient.items().findFirst().orElse(null);
            if (part == null || part.value().getCraftingRemainder() != null || result.size() >= DEVICE) return List.of();
            result.add(part.value().getDefaultInstance());
        }
        return result;
    }

    public int duration() {
        if (reverse) return 0;
        if (!slots.getItem(DEVICE).isEmpty()) return 0;
        var parts = parts();
        int cost = complexity(parts);
        if (cost < 0 || cost > limit(parts)) return 0;
        if (portableTier(parts.get(CASE)) > 0)
            return droneCase(parts.get(CASE)) ? 500 + 300 * cost : 400 + 100 * cost;
        return 1000 + 200 * cost;
    }

    public boolean running() { return remaining > 0; }
    public int progress() { return running() ? 1 + (total - remaining) * 99 / total : 0; }
    public boolean stalled() { return stalled; }

    public boolean command(int id) { return command(id, false); }

    public boolean command(int id, boolean creative) {
        if (id == 0 && !running()) {
            if (reverse) return disassemble(creative);
            total = duration();
            if (total == 0) return false;
            if (creative) assemble();
            else remaining = total;
        } else if (id == 1 && running() && !reverse) {
            remaining = 0;
            stalled = false;
        } else return false;
        setChanged();
        return true;
    }

    private boolean disassemble(boolean creative) {
        var recovered = recover(slots.getItem(DEVICE));
        if (recovered.isEmpty() || parts().stream().anyMatch(s -> !s.isEmpty())) return false;
        total = 80 * (int)recovered.stream().filter(s -> !s.isEmpty()).count();
        remaining = creative ? 0 : total;
        if (creative) {
            unpack(recovered);
            releaseParts(true);
        }
        setChanged();
        return true;
    }

    private void unpack(List<ItemStack> recovered) {
        // Keep pending parts in the old output slots so their socket indices survive saves.
        slots.removeItemNoUpdate(DEVICE);
        for (int i = 0; i < recovered.size(); i++) slots.setItem(i < DEVICE ? i : i + 1, recovered.get(i));
    }

    public void tick() {
        if (port == null) return;
        if (reverse) {
            if (slots.isEmpty()) return;
            if (!running()) {
                releaseParts(true); // Flush outputs left in a pre-update Disassembler.
                if (!disassemble(false)) return;
            }
        }
        if (!running()) return;
        stalled = !battery().consume(reverse ? 25 : 50);
        if (stalled) return;
        setChanged();
        remaining--;
        if (reverse) {
            if (remaining % 80 != 0) return;
            // Keep the original device intact until the first part has been paid for.
            if (!slots.getItem(DEVICE).isEmpty()) {
                var recovered = recover(slots.getItem(DEVICE));
                if (recovered.isEmpty()) {
                    remaining = 0;
                    return;
                }
                unpack(recovered);
            }
            releaseParts(remaining == 0);
        } else if (remaining == 0 && duration() == total) assemble();
    }

    private void releaseParts(boolean all) {
        // The case has to arrive before tier-dependent sockets can accept their parts.
        for (int i = 0; i < SLOTS; i++) {
            int index = (CASE + i) % SLOTS;
            if (index == DEVICE || slots.getItem(index).isEmpty()) continue;
            var stack = slots.removeItemNoUpdate(index);
            output(stack, index);
            setChanged();
            if (!all) return;
        }
    }

    private void output(ItemStack stack, int index) {
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (!level.isLoaded(pos) || !(level.getBlockEntity(pos) instanceof WorkshopEntity builder)
                    || builder.reverse || builder.running() || !builder.slots.getItem(DEVICE).isEmpty()) continue;
            for (int i = 0; i < SLOTS; i++) {
                int slot = (index + i) % SLOTS;
                if (slot != DEVICE && builder.slots.getItem(slot).isEmpty()
                        && accepts(slot, stack, builder.slots.getItem(CASE))) {
                    builder.slots.setItem(slot, stack);
                    return;
                }
            }
        }
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            if (!level.isLoaded(pos)) continue;
            var inventory = HopperBlockEntity.getContainerAt(level, pos);
            if (inventory == null) continue;
            stack = HopperBlockEntity.addItem(null, inventory, stack, side.getOpposite());
            if (stack.isEmpty()) return;
        }
        var drop = new ItemEntity(level, worldPosition.getX() + 0.5, worldPosition.getY() + 1.1,
                worldPosition.getZ() + 0.5, stack);
        drop.setDefaultPickUpDelay();
        if (!level.addFreshEntity(drop)) slots.setItem(index, stack);
    }

    private void assemble() {
        var robot = pack(parts());
        slots.clearContent();
        slots.setItem(DEVICE, robot);
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) Containers.dropContents(level, pos, slots);
        super.preRemoveSideEffects(pos, state);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output, slots.getItems());
        output.putInt("remaining", remaining);
        output.putInt("total", total);
        output.putDouble("energy", port == null ? reserve : battery().stored());
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        slots.getItems().clear();
        ContainerHelper.loadAllItems(input, slots.getItems());
        total = Math.clamp(input.getIntOr("total", 0), 0, 10000);
        remaining = Math.clamp(input.getIntOr("remaining", 0), 0, total);
        reserve = input.getDoubleOr("energy", 0);
        if (!Double.isFinite(reserve) || reserve < 0 || reserve > 100) reserve = 0;
    }

    @Override public Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public WorkshopMenu createMenu(int id, Inventory inventory, Player player) {
        return new WorkshopMenu(id, inventory, reverse, this);
    }
    @Override public Boolean getExtraData(ServerPlayer player) { return reverse; }
    @Override public StreamCodec<? super RegistryFriendlyByteBuf, Boolean> getExtraDataCodec() {
        return ByteBufCodecs.BOOL;
    }
}
