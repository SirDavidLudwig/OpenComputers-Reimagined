package li.cil.oc.fabric;

import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.PowerInput;
import li.cil.oc.world.level.block.entity.WiredEntity;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.fabric.api.transfer.v1.transaction.base.SnapshotParticipant;
import net.minecraft.core.Direction;
import team.reborn.energy.api.EnergyStorage;

final class FabricPower extends SnapshotParticipant<Long> implements EnergyStorage {
    private final PowerInput input;

    private FabricPower(PowerInput input) { this.input = input; }

    static void register() {
        EnergyStorage.SIDED.registerForBlockEntity(FabricPower::find, OCBlockEntityTypes.COMPUTER_CASE.get());
        EnergyStorage.SIDED.registerForBlockEntity(FabricPower::find, OCBlockEntityTypes.RELAY.get());
        EnergyStorage.SIDED.registerForBlockEntity(FabricPower::find, OCBlockEntityTypes.RACK.get());
        EnergyStorage.SIDED.registerForBlockEntity(FabricPower::find, OCBlockEntityTypes.POWER.get());
    }

    private static EnergyStorage find(WiredEntity block, Direction side) {
        var input = PowerInput.find(block, side);
        return input == null ? null : new FabricPower(input);
    }

    @Override public long getAmount() { return input.amount(); }
    @Override public long getCapacity() { return input.capacity(); }
    @Override public boolean supportsExtraction() { return false; }
    @Override public long extract(long amount, TransactionContext tx) { return 0; }

    @Override public long insert(long amount, TransactionContext tx) {
        updateSnapshots(tx);
        return input.insert(amount);
    }

    @Override protected Long createSnapshot() { return input.pending(); }
    @Override protected void readSnapshot(Long snapshot) { input.rollback(snapshot); }
    @Override protected void onFinalCommit() { input.commit(); }
}
