package li.cil.oc.client.gui.screens.inventory;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.inventory.WorkshopMenu;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

import static li.cil.oc.world.level.block.entity.WorkshopEntity.*;
import static net.minecraft.client.gui.GuiPipeline.TEXTURED;

public final class WorkshopScreen extends AbstractContainerScreen<WorkshopMenu> {
    private static final Identifier BACKGROUND = OpenComputers.id("textures/gui/background.png");
    private static final Identifier DISASSEMBLER = OpenComputers.id("textures/gui/disassembler.png");
    private static final Identifier BAR = OpenComputers.id("textures/gui/bar.png");
    private static final Identifier UPGRADE = OpenComputers.id("textures/icons/upgrade.png");
    private static final Identifier SLOT = OpenComputers.id("textures/gui/slot.png");

    public static void register(MenuType<WorkshopMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, WorkshopScreen::new);
    }

    private WorkshopScreen(WorkshopMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, menu.reverse ? 166 : 186);
        inventoryLabelY = 92;
    }

    private Button action;
    private Tooltip requirements;
    private final ItemStack[] hints = {
            new ItemStack(OCBlocks.CASES.getFirst().get()), new ItemStack(OCBlocks.SCREENS.getFirst().get()),
            new ItemStack(OCBlocks.KEYBOARD.get()), new ItemStack(OCBlocks.ROBOT.get())
    };

    @Override protected void init() {
        super.init();
        if (menu.reverse) return;
        requirements = Tooltip.create(Component.translatable("gui.opencomputers.workshop.required"));
        action = addRenderableWidget(Button.builder(Component.empty(), button ->
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, menu.progress() == 0 ? 0 : 1))
                .bounds(leftPos + 109, topPos + 51, 59, 18).build());
        containerTick();
    }

    @Override public Optional<GuiEventListener> getChildAt(double x, double y) {
        // The slot group spans the gap between the output and the upgrades.
        if (action != null && action.isMouseOver(x, y)) return Optional.of(action);
        return super.getChildAt(x, y);
    }

    @Override protected void containerTick() {
        if (menu.reverse) return;
        action.active = menu.progress() != 0 || menu.duration() > 0;
        action.setTooltip(action.active ? null : requirements);
        action.setMessage(Component.translatable("gui.opencomputers.workshop." +
                (menu.progress() == 0 ? "start" : "cancel")));
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        if (menu.reverse) {
            g.blit(TEXTURED, DISASSEMBLER, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
            int width = Math.abs(menu.progress()) * 140 / 100;
            if (width > 0) g.blit(TEXTURED, BAR, leftPos + 18, topPos + 65, 0, 0, width, 12, 140, 12);
            return;
        }
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos, 0, 0, imageWidth, 70, 256, 256);
        g.blit(TEXTURED, BACKGROUND, leftPos, topPos + 70, 0, 50, imageWidth, 116, 256, 256);
        for (int i = 0; i < SLOTS; i++) {
            var slot = menu.getSlot(i);
            int x = leftPos + slot.x, y = topPos + slot.y;
            g.blit(TEXTURED, SLOT, x - 1, y - 1, 0, 0, 18, 18, 18, 18);
            if (slot.hasItem()) continue;
            if (disabled(i)) {
                g.fill(x, y, x+16, y+16, 0x99000000);
                continue;
            }
            if (i < CASE) g.blit(TEXTURED, CaseSocket.values()[i].icon, x, y, 0, 0, 16, 16, 16, 16);
            else if (i > DEVICE) g.blit(TEXTURED, i>=BAYS ? OpenComputers.id("textures/icons/container.png") : UPGRADE, x, y, 0, 0, 16, 16, 16, 16);
            else {
                g.fakeItem(hint(i), x, y);
                g.fill(x, y, x + 16, y + 16, 0x99888888);
            }
        }
    }

    private boolean disabled(int i) {
        var base = menu.getSlot(CASE).getItem();
        int tier = portableTier(base);
        if (tier > 0) return i != CASE && i != DEVICE && portableLimit(i,tier,droneCase(base)) == 0;
        return micro() && (i >= BAYS || i == SCREEN || i == KEYBOARD || i == 6 || i == 7 || i == 9);
    }

    private boolean micro() {
        return microTier(menu.getSlot(CASE).getItem()) > 0;
    }

    private ItemStack hint(int index) {
        var base = menu.getSlot(CASE).getItem();
        if (index == DEVICE && portableTier(base) > 0)
            return new ItemStack(droneCase(base) ? li.cil.oc.world.item.OCItems.DRONE.get() : li.cil.oc.world.item.OCItems.TABLET.get());
        return index == DEVICE && micro() ? new ItemStack(OCBlocks.MICROCONTROLLER.get()) : hints[index - CASE];
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        int progress = menu.progress();
        if (menu.reverse) {
            g.text(font, title, 8, 6, 0xff404040, false);
            if (progress != 0) {
                var text = progress < 0 ? Component.translatable("gui.opencomputers.workshop.power")
                        : Component.literal(progress + "%");
                g.text(font, text, 88 - font.width(text) / 2, 67, 0xffffffff, true);
            }
            return;
        }
        super.extractLabels(g);
        g.text(font, "→", 112, 23, 0xff404040, false);
        if (progress == 0 && menu.duration() > 0) {
            var time = minecraft.player.isCreative()
                    ? Component.translatable("gui.opencomputers.workshop.instant")
                    : Component.translatable("gui.opencomputers.workshop.seconds", menu.duration() / 20);
            g.text(font, time, 138 - font.width(time) / 2, 40, 0xff404040, false);
        } else if (progress != 0) {
            var text = progress < 0 ? Component.translatable("gui.opencomputers.workshop.power")
                    : Component.literal(progress + "%");
            g.text(font, text, 138 - font.width(text) / 2, 40, progress < 0 ? 0xff981910 : 0xff404040, false);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        var hovered = getHoveredSlot();
        if (hovered == null || hovered.slot().hasItem()) return;
        int i = hovered.slot().index;
        if (menu.reverse) {
            if (i == 0) g.setTooltipForNextFrame(Component.translatable("gui.opencomputers.workshop.recycle"),
                    g.mouseX(), g.mouseY());
            return;
        }
        if (i >= SLOTS || disabled(i)) return;
        var text = i < CASE ? Component.translatable("gui.opencomputers." + CaseSocket.values()[i].label)
                : i >= BAYS ? Component.translatable("gui.opencomputers.container")
                : i > DEVICE ? Component.translatable("gui.opencomputers.upgrade") : hint(i).getHoverName();
        g.setTooltipForNextFrame(text, g.mouseX(), g.mouseY());
    }
}
