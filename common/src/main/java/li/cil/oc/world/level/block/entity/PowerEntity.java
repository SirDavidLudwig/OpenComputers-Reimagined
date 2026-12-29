package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

public class PowerEntity extends WiredEntity {
    private final List<Node> ports = new ArrayList<>();
    private final List<EnergyBuffer> cells = new ArrayList<>();
    private final double[] saved = new double[6];

    public PowerEntity(BlockPos pos, BlockState state) {
        this(OCBlockEntityTypes.POWER.get(), pos, state);
    }

    PowerEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override Node createPort() {
        boolean distributor = this instanceof RackEntity || getBlockState().is(OCBlocks.DISTRIBUTOR.get());
        int size = getBlockState().is(OCBlocks.CHARGER.get()) ? 200 : distributor ? 500 : getBlockState().is(OCBlocks.CONVERTER.get()) ? 1000 : 8800;
        for (int i = 0; i < (distributor ? 6 : 1); i++) {
            var node = grid.network.addNode(Visibility.NONE);
            ports.add(node);
            var cell = node.addBuffer();
            cell.configure(size, Math.min(size, saved[i]), false);
            cells.add(cell);
        }
        return ports.getFirst();
    }

    @Override Node port(Direction side) { return ports.size() == 1 ? port : ports.get(side.ordinal()); }

    private boolean capacitor() {
        return getBlockState().is(OCBlocks.CAPACITOR.get()) || getBlockState().is(OCBlocks.CARPETED_CAPACITOR.get());
    }

    void updateCapacity() {
        if (!capacitor()) return;
        int size = 1600;
        for (var side : Direction.values()) {
            for (int distance = 1; distance <= 2; distance++) {
                var neighbor = grid.blocks.get(worldPosition.relative(side, distance));
                if (neighbor instanceof PowerEntity cell && cell.active && cell.capacitor())
                    size += 800 / distance;
            }
        }
        cells.getFirst().resize(size);
    }

    void balance(List<EnergyBuffer> cells) { EnergyBuffer.balance(cells); }

    private int carpetTicks;
    private long nextShock;

    private void generate(EntityType<?> type, int power) {
        var animals = level.getEntitiesOfClass(LivingEntity.class,
                new AABB(worldPosition.above()), e -> e.getType() == type && e.isAlive());
        if (animals.size() < 2) return;
        battery().charge(power);
        if (level.getGameTime() < nextShock) return;
        for (var animal : animals) {
            if (level.getRandom().nextDouble() >= 0.001) continue;
            animal.hurtServer((ServerLevel)level, level.damageSources().generic(), 1);
            nextShock = level.getGameTime() + 1200;
            break;
        }
    }

    private double charge(EnergyBuffer target,double budget) {
        double amount = Math.min(budget,target.capacity()-target.stored());
        if (amount<=0 || target.unlimited() || !battery().consume(amount)) return 0;
        target.charge(amount);
        return amount;
    }

    void tickPower() {
        if (getBlockState().is(OCBlocks.CARPETED_CAPACITOR.get()) && ++carpetTicks >= 20) {
            carpetTicks = 0;
            generate(EntityTypes.SHEEP, 3);
            generate(EntityTypes.OCELOT, 6);
        }
        if (cells.size() > 1) balance(cells);
        if (getBlockState().is(OCBlocks.CHARGER.get())) {
            double budget = Math.min(100, battery().totalStored());
            for (var side : Direction.values()) {
                var pos = worldPosition.relative(side);
                if (budget <= 0 || !level.isLoaded(pos) || !level.shouldTickBlocksAt(pos)
                        || !(level.getBlockEntity(pos) instanceof RobotEntity robot)) continue;
                double charged = charge(robot.computer().power(),budget);
                if (charged>0) robot.setChanged();
                budget -= charged;
            }
            var area = new AABB(worldPosition).inflate(1);
            if (budget>0) for (var drone : level.getEntitiesOfClass(DroneEntity.class,area)) {
                budget -= charge(drone.computer.power(),budget);
                if (budget<=0) break;
            }
            if (budget>0) for (var player : level.players()) {
                if (player.isSpectator() || !area.intersects(player.getBoundingBox())) continue;
                var nano=grid.nanos.get(player);
                if (nano!=null) budget-=nano.charge(budget,battery());
                budget-=li.cil.oc.world.item.HoverBoots.charge(player,budget,battery());
                var inventory = player.getInventory();
                for (int i=0; i<inventory.getContainerSize() && budget>0; i++) {
                    var stack = inventory.getItem(i);
                    if (!stack.is(li.cil.oc.world.item.OCItems.TABLET.get())) continue;
                    var pc = grid.tablets.get(stack);
                    if (pc!=null) {
                        budget -= charge(pc.power(),budget);
                    } else {
                        var data = net.minecraft.core.component.DataComponents.CUSTOM_DATA;
                        double stored = stack.getOrDefault(data,net.minecraft.world.item.component.CustomData.EMPTY)
                                .copyTag().getDoubleOr("oc_energy",Double.NaN);
                        if (!Double.isFinite(stored) || stored<0) continue;
                        var parts = WorkshopEntity.portableParts(stack);
                        if (parts.isEmpty()) continue;
                        double amount = Math.min(budget,TabletComputer.capacity(parts)-stored);
                        if (amount>0 && battery().consume(amount)) {
                            net.minecraft.world.item.component.CustomData.update(data,stack,tag -> tag.putDouble("oc_energy",stored+amount));
                            budget -= amount;
                        }
                    }
                }
            }
        }
        for (int i = 0; i < cells.size(); i++) {
            double current = cells.get(i).stored();
            if (current != saved[i]) {
                saved[i] = current;
                level.getChunkAt(worldPosition).markUnsaved();
            }
        }
    }

    @Override void removePort() {
        for (int i = 0; i < cells.size(); i++) {
            saved[i] = cells.get(i).stored();
            ports.get(i).remove();
        }
        ports.clear();
        cells.clear();
        port = null;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (port != null) return;
        for (int i = 0; i < saved.length; i++) {
            double value = input.getDoubleOr("energy" + i, 0);
            saved[i] = Double.isFinite(value) && value >= 0 ? value : 0;
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        for (int i = 0; i < saved.length; i++)
            output.putDouble("energy" + i, i < cells.size() ? cells.get(i).stored() : saved[i]);
    }
}
