package li.cil.oc.world.level.block.entity;

import com.mojang.serialization.Codec;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Robot;
import li.cil.oc.world.inventory.RobotMenu;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.core.runtime.Machine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;

import static net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING;

public final class RobotComputer extends ComputerCaseEntity {
    public static final int CARGO_SIZE = 27;
    Robot robot;
    private RobotEntity chassis;
    private boolean running;
    private boolean resizePending;
    long swingEnd;
    public final EmbeddedScreen terminal;
    final RobotCargo cargo = new RobotCargo(this);

    RobotComputer(RobotEntity chassis) {
        super(chassis);
        this.chassis = chassis;
        terminal = new EmbeddedScreen(chassis) {
            @Override void link() { port.connect(RobotComputer.this.port); }
            @Override public boolean accessible(Player player) {
                return RobotComputer.this.accessible(player);
            }
            @Override public DisplayTier tier() { return DisplayTier.ONE; }
            @Override public RobotMenu createMenu(int id, Inventory inventory, Player player) {
                return new RobotMenu(id, inventory, RobotComputer.this);
            }
        };
        robot = new Robot(cargo, "Robot", Robot.Direction.valueOf(chassis.getBlockState().getValue(FACING).name()));
    }

    @Override Direction front() { return Direction.valueOf(robot.facing().name()); }
    public int selectedSlot() { return robot.selectedSlot(); }
    public Container cargo() { return cargo; }
    @Override public EnergyBuffer power() { return robot.battery(); }
    @Override void supply(Machine machine) { machine.usePower(power(), Robot.COST_PER_TICK); }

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

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        Containers.dropContents(level, pos, cargo);
    }

    @Override void tick() {
        super.tick();
        if (isRemoved()) return;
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
        setLevel(chassis.getLevel());
        clearRemovalFlag();
        grid = LevelComputers.grid(level);
        port = createPort();
        terminal.setLevel(level);
        terminal.clearRemovalFlag();
        terminal.grid = grid;
        terminal.port = terminal.createPort();
        terminal.link();
        sample();
        updateStandby();
    }

    @Override void leave() {
        terminal.setRemoved();
        removePort();
        grid = null;
    }

    @Override public BlockPos getBlockPos() { return chassis.getBlockPos(); }
    @Override public void setChanged() { chassis.setChanged(); }
    @Override public Component getDisplayName() { return chassis.getBlockState().getBlock().getName(); }
    @Override public boolean accessible(Player player) {
        return !isRemoved() && Container.stillValidBlockEntity(chassis, player);
    }

    @Override int tier() { return 3; }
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
        chassis.sync(null);
        return true;
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output.child("cargo"), cargo.getItems());
        terminal.saveAdditional(output.child("screen"));
        output.putBoolean("running", running);
        if (!resizePending) output.putInt("screenTier", 1);
        try {
            output.store("controller", Codec.BYTE_BUFFER, ByteBuffer.wrap(robot.snapshot()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        running = input.getBooleanOr("running", false);
        super.loadAdditional(input);
        resizePending = running && hasCheckpoint() && input.getIntOr("screenTier", 3) != 1;
        cargo.getItems().clear();
        ContainerHelper.loadAllItems(input.childOrEmpty("cargo"), cargo.getItems());
        terminal.loadAdditional(input.childOrEmpty("screen"));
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
