package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.RackMenu;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.level.block.entity.RackEntity;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import java.util.Locale;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class RackScreen extends AbstractContainerScreen<RackMenu> {
    private static final Identifier BACKGROUND = OpenComputers.id("textures/gui/background.png");
    private static final Identifier SLOT = OpenComputers.id("textures/gui/slot.png");
    private static final Identifier ICON = OpenComputers.id("textures/icons/rack_mountable.png");
    private static final RackEntity.Bus[] BUSES = RackEntity.Bus.values();
    private Button relay, view;
    private boolean packets;
    private final Button[] power = new Button[RackEntity.BAYS];
    private final Button[] routes = new Button[RackEntity.BAYS];
    private final Button[] boards = new Button[RackEntity.BAYS];

    public static void register(MenuType<RackMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, RackScreen::new);
    }

    private RackScreen(RackMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 186);
    }

    private Button button(int bay, int group, int x, int width) {
        return addRenderableWidget(Button.builder(Component.empty(), ignored ->
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, packets
                        ? RackMenu.PATCH + 3 * bay + group : bay + group * RackEntity.BAYS))
                .bounds(leftPos + x, topPos + menu.getSlot(bay).y, width, 16).build());
    }

    @Override protected void init() {
        super.init();
        for (int i = 0; i < RackEntity.BAYS; i++) {
            power[i] = button(i, 0, 28, 51);
            routes[i] = button(i, 1, 81, 50);
            boards[i] = button(i, 2, 133, 35);
        }
        relay = addRenderableWidget(Button.builder(Component.empty(), ignored ->
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, RackMenu.RELAY))
                .bounds(leftPos + 8, topPos + 81, 79, 16).build());
        view = addRenderableWidget(Button.builder(Component.empty(), ignored -> {
            packets = !packets;
            containerTick();
        }).bounds(leftPos + 89, topPos + 81, 79, 16).build());
        containerTick();
    }

    @Override protected void containerTick() {
        relay.setMessage(Component.translatable(menu.relaying() ? "gui.opencomputers.rack.on" : "gui.opencomputers.rack.off"));
        view.setMessage(Component.translatable(packets ? "gui.opencomputers.rack.bays" : "gui.opencomputers.rack.cards"));
        for (int i = 0; i < RackEntity.BAYS; i++) {
            if (packets) {
                patch(power[i], menu.patch(i,0));
                patch(routes[i], menu.patch(i,1));
                patch(boards[i], menu.patch(i,2));
                continue;
            }
            boards[i].setMessage(Component.translatable("gui.opencomputers.rack.edit"));
            routes[i].active = true;
            var type = menu.getSlot(i).getItem().getItem() instanceof HardwareItem item ? item.type : null;
            power[i].active = type == HardwareItem.Type.SERVER;
            boards[i].active = power[i].active || type == HardwareItem.Type.RACK_DRIVE;
            power[i].setMessage(Component.translatable(menu.running(i) ? "gui.opencomputers.stop" : "gui.opencomputers.start"));
            if (type == HardwareItem.Type.TERMINAL_SERVER || type == HardwareItem.Type.RACK_DRIVE) {
                power[i].setMessage(Component.translatable(type == HardwareItem.Type.RACK_DRIVE
                        ? "gui.opencomputers.rack.drive" : "gui.opencomputers.rack.terminal"));
                if (!boards[i].active) boards[i].setMessage(Component.empty());
            }
            routes[i].setMessage(label(menu.route(i)));
        }
    }

    private static Component label(int route) {
        return Component.translatable("gui.opencomputers.rack." + BUSES[route].name().toLowerCase(Locale.ROOT));
    }

    private static void patch(Button button, int route) {
        button.active = route >= 0;
        button.setMessage(route < 0 ? Component.empty() : route == RackEntity.Bus.NONE.ordinal()
                ? Component.translatable("gui.opencomputers.rack.unplugged") : label(route));
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {}

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, 80, 256, 256);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos + 80, 0, 60, imageWidth, 106, 256, 256);
        for (int i = 0; i < RackEntity.BAYS; i++) {
            var slot = menu.getSlot(i);
            int x = leftPos + slot.x, y = topPos + slot.y;
            g.blit(TEXTURED, SLOT, x - 1, y - 1, 0, 0, 18, 18, 18, 18);
            if (!slot.hasItem()) g.blit(TEXTURED, ICON, x, y, 0, 0, 16, 16, 16, 16);
        }
    }
}
