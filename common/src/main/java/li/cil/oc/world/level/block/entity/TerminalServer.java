package li.cil.oc.world.level.block.entity;

import com.google.common.hash.Hashing;
import dev.architectury.registry.menu.MenuRegistry;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.inventory.TerminalMenu;
import li.cil.oc.world.item.HardwareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;
import static net.minecraft.network.chat.Component.translatable;
import static net.minecraft.core.component.DataComponents.CUSTOM_DATA;

/** A private screen and keyboard. Only paired viewers receive its frame. */
public final class TerminalServer extends ScreenEntity {
    private static final int LIMIT = 4;
    private final RackEntity rack;
    private final int bay;
    final ItemStack item;
    private final List<String> grants = new ArrayList<>();
    private Node keyboard;

    TerminalServer(RackEntity rack, int bay, ItemStack item) {
        super(rack);
        this.rack = rack;
        this.bay = bay;
        this.item = item;
        address = RackEntity.address(item);
        var tag = data(item);
        for (int i = 0; i < LIMIT; i++) tag.getString("grant" + i).ifPresent(grants::add);
    }

    @Override public DisplayTier tier() { return DisplayTier.THREE; }
    @Override public boolean hasKeyboard() { return true; }
    @Override List<Keyboard> localKeyboards() { return port.neighbors(Keyboard.class); }

    @Override Node createPort() {
        var previous = address;
        var screen = super.createPort();
        if (!address.equals(previous)) {
            grants.clear();
            saveGrants();
        }
        screen.setVisibility(NETWORK);
        var id = UUID.nameUUIDFromBytes((address + "/keyboard").getBytes(StandardCharsets.UTF_8));
        keyboard = grid.network.addNode(grid.network.contains(id) ? UUID.randomUUID() : id, NETWORK);
        keyboard.attach(new Component<>(Keyboard.TYPE, new Keyboard(keyboard)), NETWORK);
        screen.connect(keyboard);
        return screen;
    }

    @Override void link() { rack.connect(bay); }

    @Override void removePort() {
        if (keyboard != null) keyboard.remove();
        keyboard = null;
        super.removePort();
    }

    @Override void leave() {
        removePort();
        grid = null;
    }

    @Override void sync() {
        var old = frame();
        super.sync();
        if (frame() != old) rack.setChanged();
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static boolean remote(ItemStack stack) {
        return stack.getItem() instanceof HardwareItem part && part.type == HardwareItem.Type.REMOTE;
    }

    // Inventory synchronization must not reveal the keys held by other players.
    private static String grant(String key) {
        return Hashing.sha256().hashString(key, StandardCharsets.UTF_8).toString();
    }

    int paired() { return grants.size(); }

    private void saveGrants() {
        CustomData.update(CUSTOM_DATA, item, tag -> {
            tag.putString("oc_id", address.toString());
            for (int i = 0; i < LIMIT; i++) {
                if (i < grants.size()) tag.putString("grant" + i, grants.get(i));
                else tag.remove("grant" + i);
            }
        });
        rack.sync();
    }

    boolean pair(ServerPlayer player) {
        var stack = player.getMainHandItem();
        if (!remote(stack) || isRemoved() || !active) return false;
        grants.remove(grant(data(stack).getStringOr("key","")));
        if (grants.size() == LIMIT) grants.removeFirst();
        String key = UUID.randomUUID().toString();
        grants.add(grant(key));
        saveGrants();
        CustomData.update(CUSTOM_DATA, stack, tag -> {
            tag.putString("oc_id", address.toString());
            tag.putString("key", key);
        });
        player.getInventory().setChanged();
        player.sendOverlayMessage(translatable("terminal.opencomputers.paired"));
        return true;
    }

    private boolean inRange(Player player) {
        return active && !isRemoved() && !rack.isRemoved() && player.isAlive() && player.level() == level
                && worldPosition.closerToCenterThan(player.position(), 400) && level.isLoaded(worldPosition);
    }

    public boolean accessible(Player player) {
        var stack = player.getMainHandItem();
        if (!remote(stack) || !inRange(player)) return false;
        var tag = data(stack);
        return tag.getStringOr("oc_id","").equals(address.toString())
                && tag.getString("key").map(TerminalServer::grant).filter(grants::contains).isPresent();
    }

    public static void open(ServerPlayer player) {
        var tag = data(player.getMainHandItem());
        UUID id;
        try { id = UUID.fromString(tag.getStringOr("oc_id","")); }
        catch (IllegalArgumentException unbound) {
            player.sendOverlayMessage(translatable("terminal.opencomputers.unbound"));
            return;
        }
        if (!(LevelComputers.grid(player.level()).screens.get(id) instanceof TerminalServer terminal)
                || !terminal.inRange(player)) player.sendOverlayMessage(translatable("terminal.opencomputers.range"));
        else if (!terminal.accessible(player)) player.sendOverlayMessage(translatable("terminal.opencomputers.invalid"));
        else MenuRegistry.openExtendedMenu(player, terminal);
    }

    @Override public net.minecraft.network.chat.Component getDisplayName() { return item.getHoverName(); }
    @Override public Optional<BlockPos> getExtraData(ServerPlayer player) { return Optional.empty(); }
    @Override public TerminalMenu createMenu(int id, Inventory inventory, Player player) {
        return new TerminalMenu(id, this, player);
    }
}
