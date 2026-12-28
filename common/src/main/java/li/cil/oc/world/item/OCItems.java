package li.cil.oc.world.item;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import li.cil.oc.OpenComputers;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;

import java.util.List;
import java.util.function.UnaryOperator;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCItems {
    static final DeferredRegister<Item> ITEMS = DeferredRegister.create(MOD_ID, Registries.ITEM);

    public static final RegistrySupplier<Item> ANALYZER = material("analyzer", p -> p.stacksTo(1));

    private OCItems() {}

    public static void register() {
        OCBlocks.CASES.forEach(OCItems::blockItem);
        OCBlocks.SCREENS.forEach(OCItems::blockItem);
        registerMaterials();
        registerHardware();
        ITEMS.register();
    }

    private static void registerMaterials() {
        for (var name : List.of("cutting_wire", "acid", "raw_circuit_board", "circuit_board",
                "printed_circuit_board", "card_base", "transistor", "diamond_chip", "microchip_1")) {
            material(name, UnaryOperator.identity());
        }
        material("microchip_2", p -> p.rarity(Rarity.UNCOMMON));
        material("microchip_3", p -> p.rarity(Rarity.RARE));
        for (var name : List.of("alu", "control_unit", "disk_platter", "interweb", "button_group",
                "arrow_keys", "numeric_keypad", "chamelium")) {
            material(name, UnaryOperator.identity());
        }
        var empty = material("empty_ink_cartridge", p -> p.stacksTo(1));
        material("ink_cartridge", p -> p.stacksTo(1).craftRemainder(empty.get()));
        for (var device : List.of("tablet", "microcontroller", "drone")) {
            material(device + "_case_1", UnaryOperator.identity());
            material(device + "_case_2", p -> p.rarity(Rarity.UNCOMMON));
            material(device + "_case_creative", p -> p.rarity(Rarity.EPIC));
        }
        OCBlocks.CHAMELIUM.forEach(OCItems::blockItem);
        blockItem(OCBlocks.ARTIFICIAL_END_STONE);
    }

    private static void registerHardware() {
        blockItem(OCBlocks.CAPACITOR);
        blockItem(OCBlocks.CONVERTER);
        blockItem(OCBlocks.DISTRIBUTOR);
        var wrench = OpenComputers.id("wrench");
        ITEMS.register(wrench, () -> new WrenchItem(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, wrench))));
        blockItem(OCBlocks.DISK_DRIVE);
        blockItem(OCBlocks.RAID);
        blockItem(OCBlocks.RACK);
        blockItem(OCBlocks.ROBOT);
        part("rack_disk_drive", HardwareItem.Type.RACK_DRIVE, 1);
        part("terminal_server", HardwareItem.Type.TERMINAL_SERVER, 1);
        part("remote_terminal", HardwareItem.Type.REMOTE, 1);
        part("server_creative", HardwareItem.Type.SERVER, 4);
        blockItem(OCBlocks.RELAY);
        blockItem(OCBlocks.REDSTONE_IO);
        part("redstone_card", HardwareItem.Type.REDSTONE, 1);
        part("linked_card", HardwareItem.Type.LINKED, 3);
        OCBlocks.CABLES.forEach(OCItems::blockItem);
        blockItem(OCBlocks.KEYBOARD);
        for (int i = 1; i <= 3; i++) {
            part("server_" + i, HardwareItem.Type.SERVER, i);
            part("component_bus_" + i, HardwareItem.Type.BUS, i);
            part("cpu_" + i, HardwareItem.Type.CPU, i);
            part("graphics_card_" + i, HardwareItem.Type.GPU, i);
            part("hard_drive_" + i, HardwareItem.Type.HDD, i);
        }
        for (int i = 1; i <= 6; i++) part("ram_" + i, HardwareItem.Type.RAM, i);
        part("cpu_creative", HardwareItem.Type.CPU, 4);
        part("eeprom", HardwareItem.Type.EEPROM, 1);
        part("network_card", HardwareItem.Type.MODEM, 1);
        part("wireless_network_card_1", HardwareItem.Type.WIRELESS, 1);
        part("wireless_network_card_2", HardwareItem.Type.WIRELESS, 2);
        part("floppy_disk", HardwareItem.Type.FLOPPY, 1);
        part("openos_disk", HardwareItem.Type.INSTALLER, 1);
    }

    private static void part(String name, HardwareItem.Type type, int model) {
        var id = OpenComputers.id(name);
        ITEMS.register(id, () -> new HardwareItem(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)), type, model));
    }

    private static void blockItem(RegistrySupplier<? extends Block> block) {
        var id = block.getId();
        ITEMS.register(id, () -> new BlockItem(block.get(), new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
    }

    private static RegistrySupplier<Item> material(String name, UnaryOperator<Item.Properties> configure) {
        var id = OpenComputers.id(name);
        return ITEMS.register(id, () -> new Item(configure.apply(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)))));
    }
}
