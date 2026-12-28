package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.DisplayTier;
import li.cil.oc.core.device.Keyboard;
import li.cil.oc.core.network.ComponentNetwork.Node;
import li.cil.oc.world.inventory.TerminalMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static li.cil.oc.core.network.Visibility.NETWORK;

/** Private display and keyboard streamed only to a player with an open menu. */
public abstract class EmbeddedScreen extends ScreenEntity {
    private Node keyboard;

    EmbeddedScreen(BlockEntity chassis) {
        super(chassis);
    }

    public abstract boolean accessible(Player player);

    @Override public DisplayTier tier() { return DisplayTier.THREE; }
    @Override public boolean hasKeyboard() { return true; }
    @Override List<Keyboard> localKeyboards() { return port.neighbors(Keyboard.class); }

    @Override Node createPort() {
        var screen = super.createPort();
        screen.setVisibility(NETWORK);
        var id = UUID.nameUUIDFromBytes((address + "/keyboard").getBytes(StandardCharsets.UTF_8));
        keyboard = grid.network.addNode(grid.network.contains(id) ? UUID.randomUUID() : id, NETWORK);
        keyboard.attach(new Component<>(Keyboard.TYPE, new Keyboard(keyboard)), NETWORK);
        screen.connect(keyboard);
        return screen;
    }

    @Override void removePort() {
        if (keyboard != null) keyboard.remove();
        keyboard = null;
        super.removePort();
    }

    @Override void leave() {
        removePort();
        grid = null;
    }

    @Override public Optional<BlockPos> getExtraData(ServerPlayer player) { return Optional.empty(); }
    @Override public TerminalMenu createMenu(int id, Inventory inventory, Player player) {
        return new TerminalMenu(id, this, player);
    }
}
