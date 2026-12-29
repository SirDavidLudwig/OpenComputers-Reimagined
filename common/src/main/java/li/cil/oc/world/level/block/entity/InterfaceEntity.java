package li.cil.oc.world.level.block.entity;

import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.item.RobotUpgrade;
import li.cil.oc.world.item.UtilityItem;
import static li.cil.oc.world.item.UtilityItem.Kind.MFU;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

public final class InterfaceEntity extends WiredEntity {
    private final boolean adapter;
    private UUID id = UUID.randomUUID();
    private double reserve;
    private final MachineAccess access = new MachineAccess(this);
    private record Driver(Block block, Node node) {}
    private final EnumMap<Direction,Driver> drivers = new EnumMap<>(Direction.class);
    private Node socket;
    private Block remoteBlock;
    private net.minecraft.world.level.block.entity.BlockEntity remoteEntity;
    private long paidUntil;
    private ItemStack upgrade = ItemStack.EMPTY;
    private RobotDatabase database;

    public InterfaceEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.INTERFACE.get(),pos,state);
        adapter = state.is(OCBlocks.ADAPTER.get());
    }

    @Override Node createPort() {
        if (grid.network.contains(id)) id = UUID.randomUUID();
        port = grid.network.addNode(id,NETWORK);
        port.addBuffer().configure(100,reserve,OCConfig.UNLIMITED_POWER.get());
        if (adapter) {
            refresh();
            attachUpgrade();
        } else port.attach(new Component<>(Transposer.TYPE,new Transposer(access,null)), NETWORK);
        return port;
    }

    private Node attach(String name, Component<?> component) {
        var key = UUID.nameUUIDFromBytes((id + "/" + name).getBytes(StandardCharsets.UTF_8));
        var node = grid.network.addNode(grid.network.contains(key) ? UUID.randomUUID() : key, NETWORK);
        node.attach(component,NETWORK);
        port.connect(node);
        return node;
    }

    public void refresh() {
        if (!adapter || port == null) return;
        if (UtilityItem.is(upgrade,MFU)) refreshRemote();
        for (var side : Direction.values()) {
            var pos = worldPosition.relative(side);
            var block = access.allowed(pos) ? level.getBlockState(pos).getBlock() : null;
            var previous = drivers.get(side);
            if (previous != null) {
                if (previous.block == block) continue;
                drivers.remove(side).node.remove();
            }
            if (block == null) continue;
            var component = new Transposer(access,side).driver(block);
            if (component != null) drivers.put(side,new Driver(block,attach(side.getName()+"/"+component.type().name(),component)));
        }
    }

    private void refreshRemote() {
        var data = upgrade.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        var pos = data.read("target",BlockPos.CODEC).orElse(null);
        int face = data.getIntOr("face",-1);
        boolean valid = pos != null && !pos.equals(worldPosition) && pos.distSqr(worldPosition)<=9
                && level.dimension().identifier().toString().equals(data.getStringOr("dimension",""))
                && face>=0 && face<6 && access.allowed(pos);
        var block = valid ? level.getBlockState(pos).getBlock() : null;
        var entity=valid ? level.getBlockEntity(pos) : null;
        if (block!=remoteBlock || entity!=remoteEntity) detach();
        else if (socket!=null && level.getGameTime()<paidUntil) return;
        if (block==null) return;
        if (socket==null) {
            var driver = new Transposer(access,Direction.values()[face].getOpposite(),pos).driver(block);
            if (driver==null) return;
            socket=attach("mfu/"+pos.asLong()+"/"+face,driver);
            remoteBlock=block;
            remoteEntity=entity;
        }
        if (!battery().consume(20)) detach();
        else paidUntil=level.getGameTime()+20;
    }

    public static boolean accepts(ItemStack stack) {
        if (UtilityItem.is(stack,MFU)) return true;
        return switch (RobotUpgrade.typeOf(stack)) {
            case INVENTORY_CONTROLLER, TANK_CONTROLLER, DATABASE_1, DATABASE_2, DATABASE_3 -> true;
            case null, default -> false;
        };
    }

    private void attachUpgrade() {
        if (!accepts(upgrade)) return;
        if (UtilityItem.is(upgrade,MFU)) { refreshRemote(); return; }
        var type = RobotUpgrade.typeOf(upgrade);
        socket = attach(type.name(),switch (type) {
            case INVENTORY_CONTROLLER -> new Component<>(Transposer.INVENTORY,new Transposer(access,null));
            case TANK_CONTROLLER -> new Component<>(Transposer.TANK,new Transposer(access,null));
            default -> new Component<>(RobotDatabase.TYPE,database = new RobotDatabase(this,upgrade,type.tier));
        });
    }

    public void install(Player player, ItemStack stack) {
        if (!upgrade.isEmpty() || !accepts(stack)) return;
        upgrade = stack.copyWithCount(1);
        stack.consume(1,player);
        attachUpgrade();
        setChanged();
    }

    private void detach() {
        if (database != null) database.save();
        database = null;
        if (socket != null) socket.remove();
        socket = null;
        remoteBlock = null;
        remoteEntity = null;
    }

    public void eject() {
        if (upgrade.isEmpty()) return;
        detach();
        Block.popResource(level,worldPosition,upgrade);
        upgrade = ItemStack.EMPTY;
        setChanged();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) eject();
        super.preRemoveSideEffects(pos,state);
    }

    @Override void removePort() {
        detach();
        for (var driver : drivers.values()) driver.node.remove();
        drivers.clear();
        if (port != null) reserve = battery().stored();
        super.removePort();
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("address",UUIDUtil.CODEC,id);
        output.putDouble("energy",port == null ? reserve : battery().stored());
        if (database != null) database.save();
        if (!upgrade.isEmpty()) output.store("upgrade",ItemStack.CODEC,upgrade);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        id = input.read("address",UUIDUtil.CODEC).orElse(id);
        reserve = input.getDoubleOr("energy",0);
        if (!Double.isFinite(reserve) || reserve < 0 || reserve > 100) reserve = 0;
        upgrade = input.read("upgrade",ItemStack.CODEC).orElse(ItemStack.EMPTY);
    }
}
