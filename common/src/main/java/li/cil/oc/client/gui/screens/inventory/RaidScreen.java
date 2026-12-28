package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.inventory.RaidMenu;
import li.cil.oc.core.device.RaidArray;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class RaidScreen extends AbstractContainerScreen<RaidMenu> {
    private static final Identifier BACKGROUND = OpenComputers.id("textures/gui/background.png");
    private static final Identifier SLOT = OpenComputers.id("textures/gui/slot.png");

    public static void register(MenuType<RaidMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, RaidScreen::new);
    }

    private RaidScreen(RaidMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        inventoryLabelY = 72;
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
        for (int i = 0; i < RaidArray.BAYS; i++) {
            var slot = menu.getSlot(i);
            g.blit(TEXTURED, SLOT, leftPos + slot.x - 1, topPos + slot.y - 1, 0, 0, 18, 18, 18, 18);
            if (!slot.hasItem()) g.blit(TEXTURED, CaseSocket.HDD1.icon, leftPos + slot.x, topPos + slot.y, 0, 0, 16, 16, 16, 16);
        }
    }

    private Button choice, action;
    private int layout = RaidMenu.LEVELS.indexOf("5"), bay;
    private int command;

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.opencomputers.raid." + key, args);
    }

    @Override protected void init() {
        super.init();
        choice = addRenderableWidget(Button.builder(Component.empty(), button -> {
            if (menu.level() < 0) layout = (layout + 1) % RaidMenu.LEVELS.size();
            else bay = (bay + 1) % RaidArray.BAYS;
            containerTick();
        }).bounds(leftPos + 14, topPos + 46, 70, 18).build());
        action = addRenderableWidget(Button.builder(Component.empty(), button ->
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, command))
                .bounds(leftPos + 92, topPos + 46, 70, 18).build());
        containerTick();
    }

    @Override protected void containerTick() {
        boolean create = menu.level() < 0;
        boolean rebuild = menu.status().equals("degraded");
        int index = create ? layout : menu.level();
        String level = RaidMenu.LEVELS.get(index);
        choice.setMessage(rebuild ? label("bay", bay + 1) : Component.literal(level.equals("jbod") ? "JBOD" : "RAID " + level));
        choice.active = rebuild || create;
        action.setMessage(label(create ? "create" : rebuild ? "rebuild" : "scrub"));
        action.active = switch (menu.status()) {
            case "unconfigured", "degraded" -> true;
            case "online", "inconsistent" -> !level.equals("jbod") && !level.equals("0");
            default -> false;
        };
        command = create ? index : rebuild ? RaidMenu.REBUILD + bay : RaidMenu.SCRUB;
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        super.extractLabels(g);
        var status = label(menu.status()).copy();
        if (menu.progress() > 0) status.append(" " + menu.progress() + "%");
        g.text(font, status, imageWidth - 8 - font.width(status), 6, 0xff404040, false);
    }
}
