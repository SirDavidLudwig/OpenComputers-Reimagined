package li.cil.oc.world.level.block.entity;

import li.cil.oc.world.level.block.OCBlocks;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Microcontroller;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.item.RobotUpgrade;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NEIGHBORS;
import static li.cil.oc.core.network.Visibility.NETWORK;
import static li.cil.oc.world.level.block.entity.WorkshopEntity.CASE;

public final class MicrocontrollerEntity extends ComputerCaseEntity implements Microcontroller.Host {
    private List<ItemStack> frame = List.of();
    private RobotChunkloader loader;
    private boolean solar;
    private MotionSensor sensor;
    final MachineAccess access = new MachineAccess(this);
    private Microcontroller controller;
    private int mask = 63;

    MicrocontrollerEntity(BlockPos pos, BlockState state) { super(pos,state); }

    @Override int tier() { return frame.isEmpty() ? 1 : WorkshopEntity.microTier(frame.getFirst()); }

    @Override Node createPort() {
        // A suspended EEPROM can retain a proxy to its own controller.
        var id = UUID.nameUUIDFromBytes((address() + "/controller").getBytes(StandardCharsets.UTF_8));
        var inside = poweredPort(grid.network.addNode(grid.network.contains(id) ? UUID.randomUUID() : id, NETWORK));
        controller = new Microcontroller(grid.network,address(),this,inside,front().ordinal(),mask);
        return inside;
    }

    @Override Node port(Direction face) { return controller.side(face.ordinal()); }

    @Override void removePort() {
        if (controller != null) {
            mask = controller.mask();
            controller.close();
            controller = null;
        }
        super.removePort();
    }

    @Override public boolean toggle() { return !frame.isEmpty() && super.toggle(); }

    public void swapChip(Player player, ItemStack chip) {
        if (frame.isEmpty() || !CaseSocket.EEPROM.accepts(chip,1)) return;
        if (powered()) toggle();
        int slot = CaseSocket.EEPROM.ordinal();
        var old = parts.getItem(slot);
        parts.setItem(slot,chip.copy());
        chip.consume(1,player);
        Block.popResource(level,worldPosition,old);
    }

    void attach(CaseComputer session) {
        loader = null;
        for (int i=3; i<frame.size(); i++) {
            var stack = frame.get(i);
            if (stack.isEmpty()) continue;
            var type = RobotUpgrade.typeOf(stack);
            var node = session.neighbor(address(),"upgrade/"+i);
            if (stack.is(OCBlocks.TRANSPOSER.get().asItem())) {
                node.attach(new Component<>(Transposer.TYPE,new Transposer(access,null)),NEIGHBORS);
                continue;
            }
            switch (type) {
                case CHUNKLOADER -> {
                    loader = new RobotChunkloader(this);
                    node.attach(new Component<>(RobotChunkloader.TYPE,loader),NEIGHBORS);
                }
                case BATTERY_1, BATTERY_2, BATTERY_3, SOLAR_GENERATOR -> {}
                case GEOLYZER -> node.attach(Geolyzer.component(this),NEIGHBORS);
                case MOTION_SENSOR -> {
                    if (sensor == null) sensor = new MotionSensor(this);
                    sensor.connect(node,NEIGHBORS);
                }
                case SIGN -> node.attach(new Component<>(RobotTools.SIGN,new RobotTools(this,false)),NEIGHBORS);
                case PISTON, STICKY_PISTON -> node.attach(new Component<>(RobotTools.PISTON,
                        new RobotTools(this,type == RobotUpgrade.Type.STICKY_PISTON)),NEIGHBORS);
                default -> throw new IllegalArgumentException("unsupported upgrade");
            }
        }
    }

    @Override int capacity() {
        int capacity = super.capacity();
        for (var stack : frame) {
            var type = RobotUpgrade.typeOf(stack);
            if (type == RobotUpgrade.Type.BATTERY_1 || type == RobotUpgrade.Type.BATTERY_2 || type == RobotUpgrade.Type.BATTERY_3)
                capacity += 5000 * (1 + type.tier);
        }
        return capacity;
    }

    private void installFrame(List<ItemStack> frame) {
        this.frame = frame;
        solar = frame.stream().anyMatch(stack -> RobotUpgrade.typeOf(stack) == RobotUpgrade.Type.SOLAR_GENERATOR);
        if (port != null) power().resize(capacity());
    }

    @Override void tick() {
        if (!power().unlimited()) {
            var above = worldPosition.above();
            if (solar && level.isBrightOutside() && level.getBlockState(above).propagatesSkylightDown()
                    && level.canSeeSky(above) && !level.isRainingAt(above)) power().charge(1);
            for (var side : Direction.values()) {
                var supply = port(side).networkPower();
                if (supply == null) continue;
                double amount = Math.min(5,Math.min(supply.totalStored(),power().capacity()-power().stored()));
                if (amount > 0 && supply.consume(amount)) power().charge(amount);
            }
        }
        super.tick();
        if (session() != null && loader != null) loader.tick();
        if (session() != null && sensor != null) sensor.tick();
    }

    @Override protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        var contents = components.get(DataComponents.CONTAINER);
        if (contents == null || level.isClientSide()) return;
        var items = contents.itemCopies().toList();
        if (WorkshopEntity.complexity(items)<0 || WorkshopEntity.microTier(items.get(CASE))==0) return;
        installFrame(List.copyOf(items.subList(CASE,items.size())));
        for (int i=0; i<CASE; i++) parts.getItems().set(i,items.get(i));
        parts.setChanged();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!frame.isEmpty() && !level.isClientSide()) {
            powerOff();
            var items = new ArrayList<>(parts.getItems().subList(0,CASE));
            items.addAll(frame);
            Block.popResource(level,pos,WorkshopEntity.pack(items));
            parts.getItems().clear();
            frame = List.of();
        }
        super.preRemoveSideEffects(pos,state);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("outputs",controller == null ? mask : controller.mask());
        if (sensor != null) output.putDouble("sensitivity",sensor.sensitivity);
        if (!frame.isEmpty()) output.store("frame",ItemContainerContents.CODEC,ItemContainerContents.fromItems(frame));
    }

    @Override protected void loadAdditional(ValueInput input) {
        installFrame(input.read("frame",ItemContainerContents.CODEC).orElse(ItemContainerContents.EMPTY).itemCopies().toList());
        mask = input.getIntOr("outputs",63);
        if (input.getDoubleOr("sensitivity",-1) >= 0) {
            sensor = new MotionSensor(this);
            sensor.setSensitivity(input.getDoubleOr("sensitivity",0.4));
        }
        super.loadAdditional(input);
    }
}
