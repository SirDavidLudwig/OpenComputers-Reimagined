package li.cil.oc;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import static com.mojang.blaze3d.platform.InputConstants.*;

final class CaseScreen extends AbstractContainerScreen<CaseMenu> {
    private static final String[] LABELS = {"cpu", "ram", "ram", "card", "card", "card", "hdd", "hdd", "eeprom", "floppy"};
    private boolean terminal;
    private Button power;

    static void register(MenuType<CaseMenu> type) {
        MenuScreenRegistry.registerScreenFactory(type, CaseScreen::new);
    }

    CaseScreen(CaseMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 208, 204);
    }

    private static Component label(String name) { return Component.translatable("gui.opencomputers." + name); }
    private void send(int id) { minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id); }

    @Override protected void init() {
        super.init();
        power = addRenderableWidget(Button.builder(label(menu.powered() ? "stop" : "start"), button -> send(0))
                .bounds(leftPos + 23, topPos + 82, 79, 18).build());
        addRenderableWidget(Button.builder(label("terminal"), button -> {
            terminal = true;
            send(1);
        }).bounds(leftPos + 106, topPos + 82, 79, 18).build());
    }

    @Override protected void containerTick() {
        power.setMessage(label(menu.powered() ? "stop" : "start"));
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        super.extractBackground(g);
        if (terminal) {
            g.fill(0, 0, width, height, 0xff07090a);
            return;
        }
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        g.fill(0, 0, imageWidth, imageHeight, 0xff101518);
        g.fill(1, 1, imageWidth - 1, imageHeight - 1, 0xff485158);
        g.fill(2, 2, imageWidth - 2, imageHeight - 2, 0xff242a30);
        for (var slot : menu.slots) {
            if (!slot.isActive()) continue;
            int x = slot.x, y = slot.y;
            g.fill(x - 1, y - 1, x + 17, y + 17, 0xff596269);
            g.fill(x, y, x + 16, y + 16, 0xff101418);
        }
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {
        g.text(font, title, 10, 6, 0xfff5f5f5, false);
        g.fill(190, 7, 197, 13, menu.powered() ? 0xff64e59a : 0xff768186);
        for (var socket : CaseSocket.values()) {
            int i = socket.ordinal();
            var slot = menu.getSlot(i);
            if (!slot.isActive()) continue;
            var name = label(LABELS[i]).getString();
            if (i < 8) name += " " + socket.limit(menu.tier);
            g.text(font, name, slot.x + 8 - font.width(name) / 2, slot.y - 10, 0xffced8dd, false);
        }
        if (menu.error.isEmpty()) g.text(font, playerInventoryTitle, 24, 107, 0xffced8dd, false);
        else g.text(font, font.plainSubstrByWidth(menu.error, 190), 9, 107, 0xffff9882, false);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        if (!terminal) {
            super.extractRenderState(g);
            return;
        }
        g.text(font, label("back"), 5, height - 11, 0xffa0acb0, false);
        if (!menu.error.isEmpty()) g.text(font, menu.error, 5, 5, 0xffff9882, false);
        var screen = menu.display;
        if (screen == null) return;
        int w = screen.viewportWidth() * 6, h = screen.viewportHeight() * 10;
        float scale = Math.min((width - 8f) / w, (height - 20f) / h);
        g.pose().pushMatrix();
        g.pose().translate((width - w * scale) / 2, (height - 12 - h * scale) / 2);
        g.pose().scale(scale);
        for (int y = 0; y < h; y += 10) {
            for (int x = 0; x < w; x += 6) {
                var cell = screen.cell(x / 6 + 1, y / 10 + 1);
                g.fill(x, y, x + 6, y + 10, 0xff000000 | cell.background());
                if (cell.codePoint() != ' ') g.text(font, Character.toString(cell.codePoint()), x, y + 1,
                        0xff000000 | cell.foreground(), false);
            }
        }
        g.pose().popMatrix();
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (!terminal) return super.charTyped(event);
        if (event.isAllowedChatCharacter()) send(256 + event.codepoint());
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (!terminal) return super.keyPressed(event);
        if (event.isEscape()) {
            terminal = false;
            send(2);
        } else if (event.hasControlDown() && event.key() >= KEY_A && event.key() <= KEY_Z) {
            send(65 + event.key() - KEY_A);
        } else {
            int id = switch (event.key()) {
                case KEY_RETURN, KEY_NUMPADENTER -> 256 + 13;
                case KEY_BACKSPACE -> 256 + 8;
                case KEY_TAB -> 256 + 9;
                case KEY_HOME -> 199;
                case KEY_UP -> 200;
                case KEY_PAGEUP -> 201;
                case KEY_LEFT -> 203;
                case KEY_RIGHT -> 205;
                case KEY_END -> 207;
                case KEY_DOWN -> 208;
                case KEY_PAGEDOWN -> 209;
                case KEY_INSERT -> 210;
                case KEY_DELETE -> 211;
                default -> -1;
            };
            if (id >= 0) send(id);
        }
        return true;
    }

    @Override public boolean keyReleased(KeyEvent event) { return terminal || super.keyReleased(event); }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        return terminal || super.mouseClicked(event, twice);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return terminal || super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return terminal || super.mouseReleased(event); }
}
