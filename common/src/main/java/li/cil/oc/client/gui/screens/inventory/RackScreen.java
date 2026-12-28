package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.RackMenu;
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
    private final Button[] power = new Button[RackEntity.BAYS];
    private final Button[] routes = new Button[RackEntity.BAYS];
    private final Button[] boards = new Button[RackEntity.BAYS];

    public static void register(MenuType<RackMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, RackScreen::new);
    }

    private RackScreen(RackMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    private Button button(int bay, int group, int x, int width) {
        return addRenderableWidget(Button.builder(Component.empty(), ignored ->
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, bay + group * RackEntity.BAYS))
                .bounds(leftPos + x, topPos + menu.getSlot(bay).y, width, 16).build());
    }

    @Override protected void init() {
        super.init();
        for (int i = 0; i < RackEntity.BAYS; i++) {
            power[i] = button(i, 0, 28, 51);
            routes[i] = button(i, 1, 81, 50);
            boards[i] = button(i, 2, 133, 35);
            boards[i].setMessage(Component.translatable("gui.opencomputers.rack.edit"));
        }
        containerTick();
    }

    @Override protected void containerTick() {
        for (int i = 0; i < RackEntity.BAYS; i++) {
            power[i].active = boards[i].active = menu.getSlot(i).hasItem();
            power[i].setMessage(Component.translatable(menu.running(i) ? "gui.opencomputers.stop" : "gui.opencomputers.start"));
            var bus = BUSES[menu.route(i)];
            routes[i].setMessage(Component.translatable("gui.opencomputers.rack." + bus.name().toLowerCase(Locale.ROOT)));
        }
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {}

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
        for (int i = 0; i < RackEntity.BAYS; i++) {
            var slot = menu.getSlot(i);
            int x = leftPos + slot.x, y = topPos + slot.y;
            g.blit(TEXTURED, SLOT, x - 1, y - 1, 0, 0, 18, 18, 18, 18);
            if (!slot.hasItem()) g.blit(TEXTURED, ICON, x, y, 0, 0, 16, 16, 16, 16);
        }
    }
}
