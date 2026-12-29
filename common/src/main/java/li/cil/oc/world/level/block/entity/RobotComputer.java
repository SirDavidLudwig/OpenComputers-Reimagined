package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Robot;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.world.inventory.RobotMenu;
import li.cil.oc.world.item.RobotContainer;
import li.cil.oc.world.item.RobotUpgrade;
import net.minecraft.world.SimpleContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static li.cil.oc.world.level.block.entity.WorkshopEntity.CASE;
import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class RobotComputer extends ComputerCaseEntity {
    public static final int CARGO_SIZE = 27, MAX_CARGO = 64;
    Robot robot;
    final DroneEntity drone;
    private RobotEntity chassis;
    private List<ItemStack> frame = List.of();
    private boolean running;
    private boolean resizePending;
    long swingEnd;
    public final EmbeddedScreen terminal;
    final RobotCargo cargo = new RobotCargo(this);
    final RobotUpgrades upgrades = new RobotUpgrades(this);

    RobotComputer(RobotEntity chassis) {
        super(chassis);
        drone = null;
        this.chassis = chassis;
        terminal = new EmbeddedScreen(chassis) {
            @Override void link() { port.connect(RobotComputer.this.port); }
            @Override public boolean accessible(Player player) {
                return RobotComputer.this.accessible(player);
            }
            @Override public DisplayTier tier() { return DisplayTier.ONE; }
            @Override public RobotMenu createMenu(int id, Inventory inventory, Player player) {
                return new RobotMenu(id, inventory, RobotComputer.this, cargo.size());
            }
        };
        robot = new Robot(cargo, "Robot", Robot.Direction.valueOf(chassis.getBlockState().getValue(FACING).name()));
    }

    RobotComputer(DroneEntity drone) {
        super(drone.blockPosition(),li.cil.oc.world.level.block.OCBlocks.CASES.get(2).get().defaultBlockState());
        this.drone = drone;
        terminal = null;
        robot = new Robot(cargo,"Drone", Robot.Direction.SOUTH);
    }

    @Override Direction front() { return Direction.valueOf(robot.facing().name()); }
    public int selectedSlot() { return robot.selectedSlot(); }
    public int cargoSize() { return cargo.size(); }
    public Container cargo() { return cargo; }
    @Override public EnergyBuffer power() { return robot.battery(); }
    @Override void supply(Machine machine) { machine.usePower(power(), drone == null ? Robot.COST_PER_TICK : 0.4); }

    boolean relocate(BlockPos to, Direction direction) {
        var from = getBlockPos();
        var state = chassis.getBlockState().setValue(FACING, front());
        var replaced = level.getBlockState(to);
        if (!level.setBlock(to, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return false;
        if (!(level.getBlockEntity(to) instanceof RobotEntity next)) {
            if (level.getBlockState(to) == state) level.setBlockAndUpdate(to, replaced);
            return false;
        }
        // Detach before removal so the old block neither drops hardware nor closes the VM.
        chassis.computer = null;
        if (!level.removeBlock(from, false)) {
            chassis.computer = this;
            level.setBlockAndUpdate(to, replaced);
            return false;
        }
        chassis = next;
        next.computer = this;
        next.sync(direction.getOpposite());
        if (session() != null) session().moved();
        setChanged();
        sample();
        level.updateNeighborsAt(to, state.getBlock(), null);
        if (!replaced.isAir() && !replaced.liquid())
            level.levelEvent(2001, to, Block.getId(replaced));
        return true;
    }

    void install(List<ItemStack> items, double charge) {
        frame = List.copyOf(items.subList(CASE, items.size()));
        for (int i = 0; i < CASE; i++) parts.getItems().set(i, items.get(i));
        loadBays();
        double capacity = upgrades.capacity();
        power().configure(capacity, Double.isFinite(charge) ? Math.clamp(charge, 0, capacity) : 0, false);
        parts.setChanged();
    }

    private static final int FIRST_BAY = WorkshopEntity.BAYS - 1 - CASE;
    public final SimpleContainer bays = new SimpleContainer(3) {
        @Override public void setChanged() {
            super.setChanged();
            int oldSize = cargo.size();
            installUpgrades();
            if (cargo.size()!=oldSize) {
                var tool = cargo.getItems().set(oldSize,ItemStack.EMPTY);
                cargo.getItems().set(cargo.size(),tool);
            }
            power().resize(upgrades.capacity());
            updateStandby();
            RobotComputer.this.setChanged();
        }
    };

    public int bayCode(int slot) {
        if (frame.size()<=FIRST_BAY) return 0; // Preserve the original sockets on existing chassis.
        if (FIRST_BAY+slot>=frame.size()) return -1;
        var stack=frame.get(FIRST_BAY+slot);
        if (stack.is(li.cil.oc.world.level.block.OCBlocks.DISK_DRIVE.get().asItem())) return RobotContainer.DRIVE;
        return stack.getItem() instanceof RobotContainer bay ? bay.code : -1;
    }

    private void loadBays() {
        for (int i=0;i<3;i++) bays.getItems().set(i,bayCode(i)>0
                ? frame.get(FIRST_BAY+i).getOrDefault(DataComponents.CONTAINER,ItemContainerContents.EMPTY).copyOne()
                : ItemStack.EMPTY);
        installUpgrades();
    }

    private void installUpgrades() {
        var hardware = new ArrayList<>(frame);
        hardware.addAll(bays.getItems());
        upgrades.install(hardware);
    }

    private void saveBays() {
        upgrades.save();
        for (int i=0;i<3;i++) if (bayCode(i)>0) {
            var bay = frame.get(FIRST_BAY+i);
            if (bays.getItem(i).isEmpty()) bay.remove(DataComponents.CONTAINER);
            else bay.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(bays.getItem(i))));
        }
    }

    public boolean fits(int slot, ItemStack stack) {
        if (!RobotContainer.accepts(bayCode(slot),stack)) return false;
        var type = RobotUpgrade.typeOf(stack);
        if (type==null || type.repeatable()) return true;
        if (upgrades.has(type) && RobotUpgrade.typeOf(bays.getItem(slot))!=type) return false;
        return switch (type) {
            case PISTON -> !upgrades.has(RobotUpgrade.Type.STICKY_PISTON);
            case STICKY_PISTON -> !upgrades.has(RobotUpgrade.Type.PISTON);
            default -> true;
        };
    }

    public boolean removable(int slot) {
        if (powered() || !editable()) return false;
        if (RobotUpgrade.typeOf(bays.getItem(slot))==RobotUpgrade.Type.INVENTORY) {
            int size=CARGO_SIZE;
            for (var part:frame) if (RobotUpgrade.typeOf(part)==RobotUpgrade.Type.INVENTORY) size+=16;
            for (int i=0;i<3;i++) if (i!=slot && RobotUpgrade.typeOf(bays.getItem(i))==RobotUpgrade.Type.INVENTORY) size+=16;
            for (int i=size;i<cargo.size();i++) if (!cargo.getItem(i).isEmpty()) return false;
        }
        upgrades.save();
        return true;
    }

    boolean assembled() { return !frame.isEmpty(); }

    ItemStack packed() {
        powerOff();
        var items = new ArrayList<>(parts.getItems().subList(0, CASE));
        items.addAll(frame);
        saveBays();
        var stack = WorkshopEntity.pack(items);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putDouble("oc_energy", power().stored()));
        return stack;
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (assembled() && !level.isClientSide()) {
            Block.popResource(level, pos, packed());
            parts.getItems().clear();
        }
        super.preRemoveSideEffects(pos, state);
        Containers.dropContents(level, pos, cargo);
    }

    @Override void tick() {
        super.tick();
        if (isRemoved()) return;
        upgrades.tick();
        if (drone != null) return;
        // OpenOS can retain the former 160x50 viewport even after the physical screen was replaced.
        if (resizePending && session() != null && terminal.display() != null) {
            var display = terminal.display();
            resizePending = !session().machine.signal("screen_resized", terminal.address().toString(),
                    display.viewportWidth(), display.viewportHeight());
        }
        if (chassis.getBlockState().getValue(FACING) != front()) {
            level.setBlockAndUpdate(getBlockPos(), chassis.getBlockState().setValue(FACING, front()));
            sample();
        }
        chassis.sync(null);
    }

    void mount() {
        setLevel(drone == null ? chassis.getLevel() : drone.level());
        clearRemovalFlag();
        grid = LevelComputers.grid(level);
        port = createPort();
        if (drone != null) { updateStandby(); return; }
        terminal.setLevel(level);
        terminal.clearRemovalFlag();
        terminal.grid = grid;
        terminal.port = terminal.createPort();
        terminal.link();
        sample();
        updateStandby();
    }

    @Override void powerOff() {
        if (drone != null && upgrades.has(li.cil.oc.world.item.RobotUpgrade.Type.LEASH)) drone.unleash();
        cargo.abortMining();
        super.powerOff();
    }

    @Override void leave() {
        cargo.abortMining();
        if (terminal != null) terminal.setRemoved();
        removePort();
        grid = null;
    }

    @Override public BlockPos getBlockPos() { return drone == null ? chassis.getBlockPos() : drone.blockPosition(); }
    @Override public void setChanged() { if (chassis != null) chassis.setChanged(); }
    @Override public Component getDisplayName() { return drone == null ? chassis.getBlockState().getBlock().getName() : drone.getName(); }
    @Override public boolean accessible(Player player) {
        return !isRemoved() && (drone == null ? Container.stillValidBlockEntity(chassis, player) : drone.accessible(player));
    }

    @Override public int tier() { return assembled() ? Math.max(drone == null ? 1 : 3, WorkshopEntity.tier(frame.getFirst())) : 3; }
    @Override public boolean powered() { return running; }

    @Override public boolean toggle() {
        if (port == null || isRemoved()) return false;
        running = !running;
        if (!running) {
            resizePending = false;
            powerOff();
        }
        updateStandby();
        setChanged();
        if (drone == null) chassis.sync(null);
        else if (running) drone.startFlight();
        return true;
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        saveBays();
        if (assembled()) output.store("frame", ItemContainerContents.CODEC, ItemContainerContents.fromItems(frame));
        ContainerHelper.saveAllItems(output.child("cargo"), cargo.getItems());
        if (terminal != null) terminal.saveAdditional(output.child("screen"));
        output.putBoolean("running", running);
        // A pending Lua swing must not restart against a replacement block after a reload.
        if (cargo.mining() || cargo.interrupted) output.putBoolean("mining", true);
        if (!resizePending) output.putInt("screenTier", 1);
        try {
            output.store("controller", Codec.BYTE_BUFFER, ByteBuffer.wrap(robot.snapshot()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        running = input.getBooleanOr("running", false);
        frame = input.read("frame", ItemContainerContents.CODEC).orElse(ItemContainerContents.EMPTY).itemCopies().toList();
        loadBays();
        super.loadAdditional(input);
        cargo.interrupted = hasCheckpoint() && input.getBooleanOr("mining", false);
        resizePending = running && hasCheckpoint() && input.getIntOr("screenTier", 3) != 1;
        cargo.getItems().clear();
        ContainerHelper.loadAllItems(input.childOrEmpty("cargo"), cargo.getItems());
        if (terminal != null) terminal.loadAdditional(input.childOrEmpty("screen"));
        input.read("controller", Codec.BYTE_BUFFER).ifPresent(data -> {
            byte[] image = new byte[data.remaining()];
            data.get(image);
            try {
                robot = Robot.restore(cargo, image);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
