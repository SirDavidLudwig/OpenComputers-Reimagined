package li.cil.oc.world.inventory;

import dev.architectury.networking.NetworkManager;
import li.cil.oc.core.device.TextScreen;
import li.cil.oc.network.protocol.common.custom.CaseFrame;
import li.cil.oc.network.protocol.common.custom.TerminalFrame;
import li.cil.oc.world.level.block.entity.ScreenEntity;
import li.cil.oc.world.level.block.entity.EmbeddedScreen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

public class TerminalMenu extends AbstractContainerMenu {
    public final ScreenEntity screen;
    public final boolean remote;
    private final Player viewer;
    private TextScreen received;
    private byte[] last;

    public TerminalMenu(int id, ScreenEntity screen) {
        super(OCMenuTypes.TERMINAL.get(), id);
        this.screen = screen;
        remote = false;
        viewer = null;
    }

    public TerminalMenu(int id, EmbeddedScreen terminal, Player viewer) {
        this(OCMenuTypes.TERMINAL.get(), id, terminal, viewer);
    }

    protected TerminalMenu(MenuType<?> type, int id, EmbeddedScreen terminal, Player viewer) {
        super(type, id);
        screen = terminal;
        remote = true;
        this.viewer = viewer;
    }

    public boolean hasKeyboard() { return remote || screen != null && screen.hasKeyboard(); }

    public TextScreen display() { return remote ? received : screen == null ? null : screen.currentDisplay(); }

    public void receive(byte[] bytes) { received = CaseFrame.decode(bytes); }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(player)) return;
        var frame = screen.frame();
        if (last != frame) {
            NetworkManager.sendToPlayer(player, new TerminalFrame(containerId, frame));
            last = frame;
        }
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override public boolean stillValid(Player player) {
        return screen != null && player.mayBuild() && !player.isSpectator()
                && (screen instanceof EmbeddedScreen terminal
                    ? player == viewer && terminal.accessible(player)
                    : Container.stillValidBlockEntity(screen, player));
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (!stillValid(player)) return false;
        int character = id >= 256 ? id - 256 : 0;
        if (!Character.isValidCodePoint(character) || character >= 0xd800 && character <= 0xdfff) return false;
        boolean control = id >= 65 && id <= 90;
        int code = switch (id) {
            case 199, 200, 201, 203, 205, 207, 208, 209, 210, 211 -> id;
            case 256 + 8 -> 14;
            case 256 + 9 -> 15;
            case 256 + 13 -> 28;
            case 256 + 32 -> 57;
            default -> {
                if (!control && Character.isISOControl(character)) yield -1;
                int key = control ? id : Character.toUpperCase(character);
                yield Math.max(0, "  1234567890-=  QWERTYUIOP[]  ASDFGHJKL;'`  ZXCVBNM,./".indexOf(key));
            }
        };
        if (code < 0) return false;
        return screen.key(character, code, control);
    }
}
