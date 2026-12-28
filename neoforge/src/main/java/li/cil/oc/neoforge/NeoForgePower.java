package li.cil.oc.neoforge;

import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.entity.OCBlockEntityTypes;
import li.cil.oc.world.level.block.entity.PowerInput;
import li.cil.oc.world.level.block.entity.WiredEntity;
import net.minecraft.core.Direction;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

@EventBusSubscriber(modid = OpenComputers.MOD_ID)
public final class NeoForgePower extends SnapshotJournal<Long> implements EnergyHandler {
    private final PowerInput input;

    private NeoForgePower(PowerInput input) { this.input = input; }

    @SubscribeEvent
    public static void register(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Energy.BLOCK, OCBlockEntityTypes.COMPUTER_CASE.get(), NeoForgePower::find);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, OCBlockEntityTypes.RELAY.get(), NeoForgePower::find);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, OCBlockEntityTypes.RACK.get(), NeoForgePower::find);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, OCBlockEntityTypes.POWER.get(), NeoForgePower::find);
    }

    private static EnergyHandler find(WiredEntity block, Direction side) {
        var input = PowerInput.find(block, side);
        return input == null ? null : new NeoForgePower(input);
    }

    @Override public long getAmountAsLong() { return input.amount(); }
    @Override public long getCapacityAsLong() { return input.capacity(); }
    @Override public int extract(int amount, TransactionContext tx) { return 0; }

    @Override public int insert(int amount, TransactionContext tx) {
        updateSnapshots(tx);
        return (int) input.insert(amount);
    }

    @Override protected Long createSnapshot() { return input.pending(); }
    @Override protected void revertToSnapshot(Long snapshot) { input.rollback(snapshot); }
    @Override protected void onRootCommit(Long snapshot) { input.commit(); }
}
