package li.cil.oc.world.level.block.entity;

import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.device.Hologram;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.level.block.NetSplitterBlock;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.util.StringUtil;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Map;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

public final class SurveyEntity extends WiredEntity {
    private static final ComponentType<SurveyEntity> WAYPOINT =
            new ComponentType<>("waypoint", Map.of(
                    "getLabel", new Callback<>("Read the label", (d,c,a) -> new Object[]{d.label}),
                    "setLabel", new Callback<>("Set the label", (d,c,a) -> {
                        d.label(a.checkString(0));
                        c.pause(10);
                        return new Object[0];
                    })));
    String label = "";

    public void label(String value) {
        label = StringUtil.truncateStringIfNecessary(value, 32, false);
        setChanged();
    }

    private UUID id = UUID.randomUUID();
    private double reserve;
    private final int tier;
    private final MotionSensor sensor;
    private Hologram display;
    private boolean visible;
    private int version, cooldown;

    public SurveyEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.SURVEY.get(),pos,state);
        sensor = state.is(OCBlocks.MOTION_SENSOR.get()) ? new MotionSensor(this) : null;
        tier = state.is(OCBlocks.HOLOGRAM_1.get()) ? 1 : state.is(OCBlocks.HOLOGRAM_2.get()) ? 2 : 0;
        if (tier > 0) display = new Hologram(tier);
    }

    @Override Node createPort() {
        if (grid.network.contains(id)) id = UUID.randomUUID();
        var node = grid.network.addNode(id,NETWORK);
        node.addBuffer().configure(100,reserve,OCConfig.UNLIMITED_POWER.get());
        if (getBlockState().is(OCBlocks.WAYPOINT.get())) node.attach(new Component<>(WAYPOINT,this), NETWORK);
        else if (getBlockState().is(OCBlocks.NET_SPLITTER.get()))
            node.attach(new Component<>(NetSplitterBlock.TYPE,this), NETWORK);
        else if (sensor != null) sensor.connect(node,NETWORK);
        else if (tier == 0) node.attach(Geolyzer.component(this),NETWORK);
        else node.attach(new Component<>(Hologram.TYPE,display),NETWORK);
        return node;
    }

    public Hologram projection() { return visible ? display : null; }

    public void tick() {
        if (port == null) return;
        if (sensor != null) sensor.tick();
        if (display == null) return;
        double cost = display.cost();
        boolean powered = cost > 0 && battery().consume(cost);
        int next = display.version();
        if (cooldown > 0) cooldown--;
        if (visible == powered && (version == next || cooldown > 0)) return;
        visible = powered;
        version = next;
        cooldown = 4;
        setChanged();
        level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putBoolean("visible",visible);
        if (visible) tag.putIntArray("image",display.snapshot());
        return tag;
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (!label.isEmpty()) output.putString("label",label);
        output.store("address",UUIDUtil.CODEC,id);
        output.putDouble("energy",port == null ? reserve : battery().stored());
        if (sensor != null) output.putDouble("sensitivity",sensor.sensitivity);
        if (display != null) output.putIntArray("image",display.snapshot());
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        if (sensor != null) sensor.setSensitivity(input.getDoubleOr("sensitivity",0.4));
        if (tier > 0) {
            visible = input.getBooleanOr("visible",false);
            input.getIntArray("image").ifPresent(image -> display = Hologram.restore(tier,image));
        }
        if (level != null && level.isClientSide()) return;
        label = input.getStringOr("label","");
        id = input.read("address",UUIDUtil.CODEC).orElse(id);
        reserve = input.getDoubleOr("energy",0);
        if (!Double.isFinite(reserve) || reserve < 0 || reserve > 100) reserve = 0;
    }
}
