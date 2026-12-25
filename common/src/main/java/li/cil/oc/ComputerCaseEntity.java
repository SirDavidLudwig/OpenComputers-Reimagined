package li.cil.oc;

import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.Eeprom;
import li.cil.oc.core.lua.LuaArchitecture;
import li.cil.oc.core.network.Visibility;
import li.cil.oc.core.runtime.ComputerRuntime;
import li.cil.oc.core.runtime.Machine;
import li.cil.oc.core.runtime.RuntimeHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;

final class ComputerCaseEntity extends BlockEntity implements RuntimeHost {
    private UUID address = UUID.randomUUID();
    private Machine machine;
    private long uptime;

    ComputerCaseEntity(BlockPos pos, BlockState state) {
        super(OpenComputers.CASE_ENTITY.get(), pos, state);
    }

    UUID address() { return address; }
    long uptime() { return uptime; }
    Machine.State state() { return machine == null ? Machine.State.STOPPED : machine.state(); }

    private void boot() throws Exception {
        var runtime = ComputerRuntime.builder(this).config(OCConfig.computerConfig())
                .architecture("lua", LuaArchitecture::new).build();
        machine = runtime.createMachine("lua", address);
        var eeprom = new Component<>(Eeprom.TYPE, new Eeprom());
        // Only bundled firmware runs on the server until guest memory can be bounded.
        eeprom.invoke("set", machine, "while true do computer.pullSignal() end");
        var chip = runtime.network().addNode(Visibility.NETWORK);
        chip.attach(eeprom, Visibility.NEIGHBORS);
        machine.node().connect(chip);
        machine.start();
    }

    void tick() {
        try {
            if (machine == null) boot();
            machine.tick();
            uptime++;
            if (machine.lastError() != null) throw machine.lastError();
            if (machine.state() != Machine.State.STOPPED) return;
        } catch (Exception failure) {
            OpenComputers.LOGGER.error("Computer {} at {} failed", address, worldPosition, failure);
        }
        shutdown();
        level.setBlockAndUpdate(worldPosition, getBlockState().setValue(LIT, false));
    }

    private void shutdown() {
        if (machine != null) machine.close();
        machine = null;
        uptime = 0;
    }

    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (!state.getValue(LIT)) shutdown();
    }

    @Override
    public void setRemoved() {
        shutdown();
        super.setRemoved();
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        shutdown();
        address = input.read("address", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("address", UUIDUtil.CODEC, address);
    }

    @Override public long worldTime() { return level.getGameTime(); }
    @Override public Optional<byte[]> load(UUID computer, String architecture) { return Optional.empty(); }
    @Override public void save(UUID computer, String architecture, byte[] data) throws IOException {
        throw new IOException("Live Lua snapshots are unavailable");
    }
}
