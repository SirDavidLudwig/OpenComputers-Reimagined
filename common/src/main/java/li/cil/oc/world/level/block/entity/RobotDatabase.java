package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

import static li.cil.oc.world.level.block.entity.RobotUpgrades.slot;

final class RobotDatabase {
    static final ComponentType<RobotDatabase> TYPE = new ComponentType<>("database",Map.of(
            "size",new Callback<>("Number of entries",(d,c,a) -> new Object[]{d.entries.length}),
            "get",new Callback<>("Read a stack descriptor",(d,c,a) -> new Object[]{
                    RobotUpgrades.describe(d.get(slot(a,0,d.entries.length)))}),
            "clear",new Callback<>("Clear an entry",(d,c,a) -> new Object[]{d.put(slot(a,0,d.entries.length),null)}),
            "computeHash",new Callback<>("SHA-256 of an entry",(d,c,a) -> new Object[]{d.hash(slot(a,0,d.entries.length))}),
            "indexOf",new Callback<>("Find the first matching hash",(d,c,a) -> {
                String hash = a.checkString(0);
                for (int i = 0; i < d.entries.length; i++)
                    if (hash.equals(d.hash(i))) return new Object[]{i + 1};
                return new Object[]{-1};
            }),
            "copy",new Callback<>("Copy an entry, optionally to a second database",(d,c,a) -> {
                var to = a.isDefined(2) ? d.database(c, a.checkString(2)) : d;
                return new Object[]{to.put(slot(a,1,to.entries.length),d.entries[slot(a,0,d.entries.length)])};
            }),
            "clone",new Callback<>("Copy entries to another database",(d,c,a) -> {
                var to = d.database(c, a.checkString(0));
                int n = Math.min(d.entries.length,to.entries.length);
                System.arraycopy(d.entries,0,to.entries,0,n);
                to.owner.setChanged();
                c.pause(5);
                return new Object[]{n};
            })));

    private final WiredEntity owner;
    private final ItemStack upgrade;
    // Descriptors are data only. A container component would allow extraction of real items.
    private final CompoundTag[] entries;

    RobotDatabase(WiredEntity owner, ItemStack upgrade, int tier) {
        this.owner = owner;
        this.upgrade = upgrade;
        entries = new CompoundTag[switch (tier) { case 1 -> 9; case 2 -> 25; default -> 81; }];
        var tag = upgrade.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        for (int i = 0; i < entries.length; i++) entries[i] = tag.getCompound("oc_entry_" + i).orElse(null);
    }

    private RobotDatabase database(li.cil.oc.core.component.CallContext caller, String id) {
        if (owner instanceof RobotComputer robot) return robot.upgrades.database(id);
        if (caller.device(java.util.UUID.fromString(id)) instanceof RobotDatabase db) return db;
        throw new IllegalArgumentException("no such database");
    }

    void save() {
        CustomData.update(DataComponents.CUSTOM_DATA,upgrade,tag -> {
            for (int i = 0; i < entries.length; i++) {
                if (entries[i] == null) tag.remove("oc_entry_" + i);
                else tag.put("oc_entry_" + i,entries[i]);
            }
        });
    }

    private String hash(int index) {
        if (entries[index] == null) return null;
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(entries[index].toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private ItemStack get(int index) {
        if (entries[index] == null) return ItemStack.EMPTY;
        return entries[index].read("stack",ItemStack.CODEC,owner.getLevel().registryAccess()
                .createSerializationContext(NbtOps.INSTANCE)).orElse(ItemStack.EMPTY);
    }

    private boolean put(int index, CompoundTag value) {
        boolean replaced = entries[index] != null;
        entries[index] = value;
        owner.setChanged();
        return replaced;
    }

    boolean inspect(ItemStack stack, Arguments args, int at, boolean store) {
        int index = slot(args,at,entries.length);
        if (!store) return args.isDefined(at+1) && args.checkBoolean(at+1)
                ? ItemStack.isSameItemSameComponents(stack,get(index)) : ItemStack.isSameItem(stack,get(index));
        if (stack.isEmpty()) return put(index,null);
        var tag = new CompoundTag();
        tag.store("stack",ItemStack.CODEC,owner.getLevel().registryAccess()
                .createSerializationContext(NbtOps.INSTANCE),stack.copyWithCount(1));
        if (tag.sizeInBytes() > 4096) throw new IllegalArgumentException("descriptor too large");
        return put(index,tag);
    }
}
