package li.cil.oc.world.level.block.entity;

import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.inventory.PrinterMenu;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

import static java.util.Map.entry;
import static li.cil.oc.core.network.Visibility.NETWORK;

public final class PrinterEntity extends WiredEntity implements WorldlyContainer, MenuProvider {
    private static final ComponentType<PrinterEntity> TYPE = new ComponentType<>("printer3d",Map.ofEntries(
            entry("reset",new Callback<>("Clear the next model",(d,c,a) -> {
                d.model = new PrintModel();
                d.edit();
                return new Object[0];
            })),
            entry("setLabel",change((m,a) -> m.label(a.isDefined(0) ? a.checkString(0) : ""))),
            entry("getLabel",new Callback<>("Print name",(d,c,a) -> new Object[]{d.model.label.isEmpty() ? null : d.model.label})),
            entry("setTooltip",change((m,a) -> m.tooltip(a.isDefined(0) ? a.checkString(0) : ""))),
            entry("getTooltip",new Callback<>("Print description",(d,c,a) -> new Object[]{d.model.tooltip.isEmpty() ? null : d.model.tooltip})),
            entry("setLightLevel",change((m,a) -> m.light = Math.clamp(a.checkInteger(0),0,8))),
            entry("getLightLevel",new Callback<>("Light emitted",(d,c,a) -> new Object[]{d.model.light})),
            entry("setRedstoneEmitter",change((m,a) -> m.redstone = a.checkAny(0) instanceof Boolean b ? b ? 15 : 0
                    : Math.clamp(a.checkInteger(0),0,15))),
            entry("isRedstoneEmitter",new Callback<>("Redstone output enabled and strength",(d,c,a) ->
                    new Object[]{d.model.redstone>0,d.model.redstone})),
            entry("setButtonMode",change((m,a) -> m.button = a.checkBoolean(0))),
            entry("isButtonMode",new Callback<>("Automatic reset",(d,c,a) -> new Object[]{d.model.button})),
            entry("setCollidable",change((m,a) -> {
                boolean off = a.checkBoolean(0);
                m.solidOn = a.checkBoolean(1);
                m.solid = off;
            })),
            entry("isCollidable",new Callback<>("Collision for off and on states",(d,c,a) -> new Object[]{d.model.solid,d.model.solidOn})),
            entry("addShape",new Callback<>("Add box and texture, optional state and tint",(d,c,a) -> {
                if (!d.model.add(a)) return new Object[]{null,"model too complex"};
                d.edit();
                return new Object[]{true};
            })),
            entry("getShapeCount",new Callback<>("Off and on shape counts",(d,c,a) -> new Object[]{d.model.off.size(),d.model.on.size()})),
            entry("getMaxShapeCount",new Callback<>("Maximum shapes per state",(d,c,a) -> new Object[]{PrintModel.LIMIT})),
            entry("commit",new Callback<>("Queue copies of this model",(d,c,a) -> {
                if (d.model.off.isEmpty()) return new Object[]{null,"model invalid"};
                d.copies = a.isDefined(0) ? Math.max(0,a.checkInteger(0)) : 1;
                d.setChanged();
                return new Object[]{true};
            })),
            entry("status",new Callback<>("Progress or readiness",(d,c,a) -> d.job.isEmpty()
                    ? new Object[]{"idle",!d.model.off.isEmpty()} : new Object[]{"busy",d.progress}))
    ));

    private static Callback<PrinterEntity> change(BiConsumer<PrintModel,Arguments> action) {
        return new Callback<>("Configure the next print",(d,c,a) -> {
            action.accept(d.model,a);
            d.edit();
            return new Object[0];
        });
    }

    private void edit() {
        copies = 0;
        setChanged();
    }

    private final SimpleContainer slots = new SimpleContainer(5) {
        @Override public void setChanged() {
            super.setChanged();
            PrinterEntity.this.setChanged();
        }
    };
    private UUID id = UUID.randomUUID();
    private PrintModel model = new PrintModel();
    private ItemStack job = ItemStack.EMPTY;
    private int material, ink, copies, progress;
    private double reserve;

    public PrinterEntity(BlockPos pos, BlockState state) {
        super(OCBlockEntityTypes.PRINTER.get(),pos,state);
    }

    @Override Node createPort() {
        if (grid.network.contains(id)) id = UUID.randomUUID();
        var node = grid.network.addNode(id,NETWORK);
        node.attach(new Component<>(TYPE,this),NETWORK);
        node.addBuffer().configure(100,reserve,OCConfig.UNLIMITED_POWER.get());
        return node;
    }

    private int output(ItemStack stack) {
        for (int i=3; i<5; i++) if (RobotCargo.room(this,i,stack)>0) return i;
        return -1;
    }

    private static int value(ItemStack stack) {
        if (stack.is(BuiltInRegistries.ITEM.getValue(OpenComputers.id("chamelium")))) return 2000;
        if (!stack.is(OCBlocks.PRINT.get().asItem())) return 0;
        var model = PrintModel.load(stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag());
        return model.off.isEmpty() ? 0 : model.cost().material()*3/4;
    }

    public void tick() {
        if (port == null) return;
        if (job.isEmpty()) {
            if (copies<=0 || model.off.isEmpty()) return;
            var cost = model.cost();
            if (material < cost.material()) {
                for (int i=0; i<2; i++) {
                    int n = value(getItem(i));
                    if (n <= 0) continue;
                    material += n;
                    removeItem(i,1);
                    break;
                }
            }
            if (ink < cost.ink() && canPlaceItem(2,getItem(2))) {
                ink += 50000;
                setItem(2,new ItemStack(BuiltInRegistries.ITEM.getValue(OpenComputers.id("empty_ink_cartridge"))));
            }
            if (material < cost.material() || ink < cost.ink()) return;
            var next = model.item();
            if (output(next)<0) return;
            material -= cost.material();
            ink -= cost.ink();
            copies--;
            job = next;
            setChanged();
        }
        if (progress < 100) {
            if (!battery().consume(1)) return;
            progress++;
            setChanged();
        }
        if (progress < 100) return;
        int slot = output(job);
        if (slot < 0) return;
        setItem(slot,job.copyWithCount(getItem(slot).getCount()+1));
        job = ItemStack.EMPTY;
        progress = 0;
        setChanged();
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return getBlockState().getBlock().getName(); }
    @Override public PrinterMenu createMenu(int id, Inventory inventory, Player player) { return new PrinterMenu(id,inventory,this); }
    @Override public boolean stillValid(Player player) { return Container.stillValidBlockEntity(this,player); }
    @Override public int getContainerSize() { return 5; }
    @Override public boolean isEmpty() { return slots.isEmpty(); }
    @Override public ItemStack getItem(int i) { return slots.getItem(i); }
    @Override public ItemStack removeItem(int i,int count) { return slots.removeItem(i,count); }
    @Override public ItemStack removeItemNoUpdate(int i) { return slots.removeItemNoUpdate(i); }
    @Override public void setItem(int i,ItemStack stack) { slots.setItem(i,stack); }
    @Override public void clearContent() { slots.clearContent(); }
    @Override public int[] getSlotsForFace(Direction side) { return new int[]{0,1,2,3,4}; }
    @Override public boolean canPlaceItem(int i,ItemStack stack) {
        return i<2 ? value(stack)>0 : i==2 && stack.is(BuiltInRegistries.ITEM.getValue(OpenComputers.id("ink_cartridge")));
    }
    @Override public boolean canPlaceItemThroughFace(int i,ItemStack stack,Direction side) { return canPlaceItem(i,stack); }
    @Override public boolean canTakeItemThroughFace(int i,ItemStack stack,Direction side) { return !canPlaceItem(i,stack); }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!level.isClientSide()) Containers.dropContents(level,pos,slots);
        super.preRemoveSideEffects(pos,state);
    }

    @Override protected void saveAdditional(ValueOutput out) {
        super.saveAdditional(out);
        ContainerHelper.saveAllItems(out,slots.getItems());
        out.store("address",UUIDUtil.CODEC,id);
        out.store("model",CompoundTag.CODEC,model.save());
        out.store("job",ItemStack.OPTIONAL_CODEC,job);
        out.putDouble("energy",port==null ? reserve : battery().stored());
        out.putInt("copies",copies);
        out.putInt("progress",progress);
        out.putInt("material",material);
        out.putInt("ink",ink);
    }

    @Override protected void loadAdditional(ValueInput in) {
        super.loadAdditional(in);
        ContainerHelper.loadAllItems(in,slots.getItems());
        id = in.read("address",UUIDUtil.CODEC).orElse(id);
        model = PrintModel.load(in.read("model",CompoundTag.CODEC).orElseGet(CompoundTag::new));
        job = in.read("job",ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
        reserve = in.getDoubleOr("energy",0);
        if (!Double.isFinite(reserve) || reserve<0 || reserve>100) reserve = 0;
        copies = Math.max(0,in.getIntOr("copies",0));
        progress = job.isEmpty() ? 0 : Math.clamp(in.getIntOr("progress",0),0,100);
        material = Math.clamp(in.getIntOr("material",0),0,400000);
        ink = Math.clamp(in.getIntOr("ink",0),0,100000);
    }
}
