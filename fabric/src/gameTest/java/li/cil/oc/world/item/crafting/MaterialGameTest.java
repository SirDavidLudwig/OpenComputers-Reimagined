package li.cil.oc.world.item.crafting;

import li.cil.oc.OpenComputers;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;

import java.util.Arrays;
import java.util.List;

import static net.minecraft.world.item.Items.*;

public class MaterialGameTest {
    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath("opencomputers", name);
    }

    private static Item item(String name) {
        var item = BuiltInRegistries.ITEM.getValue(id(name));
        if (item == AIR) throw new AssertionError("Missing " + name);
        return item;
    }

    @GameTest
    public void materialInventory(GameTestHelper test) {
        var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(id("main"));
        test.assertTrue(tab != null, "Missing OpenComputers tab");
        var level = test.getLevel();
        tab.buildContents(new CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(), false, level.registryAccess()));
        var entries = tab.getDisplayItems();
        for (var key : BuiltInRegistries.ITEM.keySet()) {
            if (!key.getNamespace().equals("opencomputers")) continue;
            test.assertTrue(entries.stream().anyMatch(s -> s.getItem() == item(key.getPath())), "Missing " + key);
        }
        for (String name : List.of("microcontroller","print","drone","tablet")) {
            var sample = entries.stream().filter(s -> s.getItem()==item(name)).findFirst().orElseThrow();
            test.assertTrue(sample.has(name.equals("print") ? net.minecraft.core.component.DataComponents.CUSTOM_DATA
                    : net.minecraft.core.component.DataComponents.CONTAINER), "Unconfigured " + name);
        }
        test.assertTrue(entries.size() >= 48, "Incomplete materials tab");
        test.assertTrue(item("microchip_2").getDefaultInstance().getRarity() == Rarity.UNCOMMON, "Tier 2 rarity");
        test.assertTrue(item("microchip_3").getDefaultInstance().getRarity() == Rarity.RARE, "Tier 3 rarity");
        for (var device : new String[]{"microcontroller", "tablet", "drone"}) {
            test.assertTrue(item(device + "_case_creative").getDefaultInstance().getRarity() == Rarity.EPIC, device);
        }
        var full = item("ink_cartridge");
        var empty = item("empty_ink_cartridge");
        test.assertTrue(full.getDefaultMaxStackSize() == 1 && empty.getDefaultMaxStackSize() == 1, "Cartridge stacks");
        test.assertTrue(full.getCraftingRemainder().create().getItem() == empty, "Missing empty cartridge return");
        for (var dye : DyeColor.values()) {
            String name = dye.getName() + "_chamelium";
            test.assertTrue(BuiltInRegistries.BLOCK.getValue(id(name)).asItem() == item(name), name);
        }
        test.assertTrue(BuiltInRegistries.BLOCK.getValue(id("artificial_end_stone")).asItem() ==
                item("artificial_end_stone"), "Artificial End Stone");
        test.succeed();
    }

    private static void craft(GameTestHelper test, String name, int count, int width, Item... grid) {
        var level = test.getLevel();
        var input = CraftingInput.of(width, grid.length / width, Arrays.stream(grid)
                .map(i -> i == AIR ? ItemStack.EMPTY : i.getDefaultInstance()).toList());
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level)
                .orElseThrow(() -> new AssertionError("No recipe for " + name)).value();
        var output = recipe.assemble(input);
        test.assertTrue(output.getItem() == item(name) && output.getCount() == count, name + " produced " + output);
        if (name.equals("linked_card")) {
            var data = net.minecraft.core.component.DataComponents.CUSTOM_DATA;
            test.assertTrue(output.get(data) != null && !output.get(data).equals(recipe.assemble(input).get(data)),
                    "Each crafted pair needs a fresh channel");
        }
        int water = Arrays.asList(grid).indexOf(WATER_BUCKET);
        if (water >= 0) {
            test.assertTrue(recipe.getRemainingItems(input).get(water).getItem() == BUCKET, "Lost bucket in " + name);
        }
    }

    @GameTest
    public void displays(GameTestHelper test) {
        for (String name : List.of("screen_1", "screen_2", "screen_3", "keyboard")) {
            test.assertTrue(BuiltInRegistries.BLOCK.getValue(id(name)).asItem() == item(name), name);
        }
        craft(test, "geolyzer", 1, 3, GOLD_INGOT, COMPASS, GOLD_INGOT, ENDER_EYE, item("microchip_2"),
                ENDER_EYE, GOLD_INGOT, item("printed_circuit_board"), GOLD_INGOT);
        for (int tier = 1; tier <= 2; tier++) {
            var chip = item("microchip_" + (tier + 1));
            craft(test, "hologram_" + tier, 1, 3, chip, tier == 1 ? GLASS_PANE : GLASS, chip,
                    item("printed_circuit_board"), tier == 1 ? item("diamond_chip") : DIAMOND,
                    item("printed_circuit_board"), OBSIDIAN, tier == 1 ? GLOWSTONE_DUST : BLAZE_POWDER, OBSIDIAN);
        }
        craft(test, "assembler", 1, 3, IRON_INGOT, CRAFTING_TABLE, IRON_INGOT, PISTON, item("microchip_2"),
                PISTON, IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "disassembler", 1, 3, item("control_unit"), GLASS_PANE, item("analyzer"), PISTON, AIR,
                OBSIDIAN, IRON_INGOT, LAVA_BUCKET, IRON_INGOT);
        craft(test, "disk_drive", 1, 3, IRON_INGOT, item("microchip_1"), IRON_INGOT,
                PISTON, STICK, AIR, IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "screen_1", 1, 3, IRON_INGOT, REDSTONE, IRON_INGOT, REDSTONE, item("microchip_1"),
                GLASS, IRON_INGOT, REDSTONE, IRON_INGOT);
        craft(test, "screen_2", 1, 3, GOLD_INGOT, DYE.red(), GOLD_INGOT, DYE.green(), item("microchip_2"),
                GLASS, GOLD_INGOT, DYE.blue(), GOLD_INGOT);
        craft(test, "screen_3", 1, 3, OBSIDIAN, GLOWSTONE_DUST, OBSIDIAN, GLOWSTONE_DUST, item("microchip_3"),
                GLASS, OBSIDIAN, GLOWSTONE_DUST, OBSIDIAN);
        craft(test, "analyzer", 1, 2, REDSTONE_TORCH, AIR, item("transistor"), GOLD_NUGGET,
                item("printed_circuit_board"), GOLD_NUGGET);
        craft(test, "capacitor", 1, 3, IRON_INGOT, item("transistor"), IRON_INGOT, GOLD_NUGGET, PAPER,
                GOLD_NUGGET, IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "power_converter", 1, 3, IRON_INGOT, item("cable"), IRON_INGOT, GOLD_INGOT, item("microchip_1"),
                GOLD_INGOT, IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "power_distributor", 1, 3, IRON_INGOT, GOLD_INGOT, IRON_INGOT, item("cable"), item("microchip_1"),
                item("cable"), IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "wrench", 1, 3, IRON_INGOT, AIR, IRON_INGOT,
                AIR, item("microchip_2"), AIR, AIR, IRON_INGOT, AIR);
        var buttons = item("button_group");
        craft(test, "keyboard", 1, 3, buttons, buttons, buttons, buttons, item("arrow_keys"), item("numeric_keypad"));
        test.succeed();
    }

    @GameTest
    public void electronics(GameTestHelper test) {
        var level = test.getLevel();
        var iron = IRON_NUGGET;
        var gold = GOLD_NUGGET;
        var raw = item("raw_circuit_board");
        var pcb = item("printed_circuit_board");
        craft(test, "raw_circuit_board", 8, 3, CLAY, DYE.green(), GOLD_INGOT);
        var input = new SingleRecipeInput(raw.getDefaultInstance());
        var smelting = level.recipeAccess().getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow().value();
        test.assertTrue(smelting.assemble(input).getItem() == pcb && smelting.cookingTime() == 200 &&
                smelting.experience() == 0.1f, "PCB furnace recipe");
        craft(test, "card_base", 1, 2, iron, AIR, iron, pcb, iron, gold);
        craft(test, "cutting_wire", 1, 3, STICK, iron, STICK);
        craft(test, "diamond_chip", 6, 2, DIAMOND, item("cutting_wire"));
        craft(test, "transistor", 8, 3, IRON_INGOT, IRON_INGOT, IRON_INGOT, gold, PAPER, gold, AIR, REDSTONE, AIR);
        var transistor = item("transistor");
        var metals = new Item[]{iron, gold, item("diamond_chip")};
        for (int i = 0; i < metals.length; i++) {
            var m = metals[i];
            craft(test, "microchip_" + (i + 1), 8 >> i, 3, m, m, m, REDSTONE, transistor, REDSTONE, m, m, m);
        }
        var chip = item("microchip_1");
        craft(test, "alu", 1, 3, iron, REDSTONE, iron, transistor, chip, transistor, iron, transistor, iron);
        craft(test, "control_unit", 1, 3, gold, REDSTONE, gold, transistor, CLOCK, transistor, gold, transistor, gold);
        craft(test, "disk_platter", 1, 3, AIR, iron, AIR, iron, AIR, iron, AIR, iron, AIR);
        craft(test, "microcontroller_case_1", 1, 3, iron, chip, iron, REDSTONE, CHEST, REDSTONE, iron, pcb, iron);
        craft(test, "microcontroller_case_2", 1, 3, gold, item("microchip_3"), gold, REDSTONE_BLOCK, CHEST,
                REDSTONE_BLOCK, gold, pcb, gold);
        craft(test, "computer_case", 1, 3, IRON_INGOT, chip, IRON_INGOT, IRON_BARS, CHEST, IRON_BARS,
                IRON_INGOT, pcb, IRON_INGOT);
        var wrongBoard = CraftingInput.of(3, 3, List.of(IRON_INGOT, chip, IRON_INGOT, IRON_BARS, CHEST,
                IRON_BARS, IRON_INGOT, raw, IRON_INGOT).stream().map(Item::getDefaultInstance).toList());
        test.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, wrongBoard, level).isEmpty(),
                "Unsmelted boards must not make a case");
        test.succeed();
    }

    @GameTest
    public void accessoriesAndChamelium(GameTestHelper test) {
        var b = STONE_BUTTON;
        craft(test, "button_group", 1, 3, b, b, b, b, b, b);
        craft(test, "arrow_keys", 1, 3, AIR, b, AIR, b, b, b);
        craft(test, "numeric_keypad", 1, 3, b, b, b, b, b, b, b, b, b);
        craft(test, "interweb", 1, 3, STRING, STRING, STRING, STRING, ENDER_PEARL, STRING, STRING, STRING, STRING);
        craft(test, "acid", 1, 3, SUGAR, WATER_BUCKET, SLIME_BALL, FERMENTED_SPIDER_EYE, BONE, AIR);
        craft(test, "empty_ink_cartridge", 1, 3, IRON_NUGGET, DISPENSER, IRON_NUGGET, item("transistor"), BUCKET,
                item("transistor"), IRON_NUGGET, item("printed_circuit_board"), IRON_NUGGET);
        craft(test, "ink_cartridge", 1, 3, DYE.cyan(), DYE.yellow(), DYE.magenta(), DYE.black(),
                item("empty_ink_cartridge"), AIR);
        craft(test, "chamelium", 16, 3, GRAVEL, REDSTONE, GRAVEL, REDSTONE, COAL, REDSTONE, GRAVEL, WATER_BUCKET, GRAVEL);
        var c = item("chamelium");
        craft(test, "black_chamelium", 1, 3, c, c, c, c, c, c, c, c, c);
        var block = item("black_chamelium");
        for (var color : DyeColor.values()) {
            String name = color.getName() + "_chamelium";
            craft(test, name, 1, 2, block, DYE.pick(color));
            block = item(name);
            craft(test, "chamelium", 9, 1, block);
        }
        craft(test, "artificial_end_stone", 1, 3, ENDER_PEARL, block, ENDER_PEARL, item("blue_chamelium"),
                ENDER_PEARL, block, ENDER_PEARL, block, ENDER_PEARL);
        test.succeed();
    }

    @GameTest
    public void caseHardware(GameTestHelper test) {
        craft(test, "cable", 4, 3, AIR, IRON_NUGGET, AIR, IRON_NUGGET, REDSTONE, IRON_NUGGET, AIR, IRON_NUGGET, AIR);
        craft(test, "apu_1", 1, 3, GOLD_NUGGET, item("microchip_1"), GOLD_NUGGET,
                item("cpu_2"), item("component_bus_1"), item("graphics_card_1"), GOLD_NUGGET, item("microchip_1"), GOLD_NUGGET);
        craft(test, "apu_2", 1, 3, item("diamond_chip"), item("microchip_2"), item("diamond_chip"),
                item("cpu_3"), item("component_bus_2"), item("graphics_card_2"), item("diamond_chip"), item("microchip_2"), item("diamond_chip"));
        craft(test, "data_card_1", 1, 3, IRON_NUGGET, item("alu"), item("microchip_1"), AIR, item("card_base"), AIR);
        craft(test, "data_card_2", 1, 3, GOLD_NUGGET, item("cpu_1"), item("microchip_3"), AIR, item("card_base"), AIR);
        craft(test, "data_card_3", 1, 3, item("diamond_chip"), item("cpu_2"), item("ram_5"), AIR, item("card_base"), AIR);
        craft(test, "internet_card", 1, 3, item("interweb"), item("microchip_2"), REDSTONE_TORCH, AIR, item("card_base"), OBSIDIAN);
        craft(test, "redstone_card_2", 1, 3, REDSTONE_BLOCK, item("microchip_2"), ENDER_PEARL, AIR, item("card_base"), AIR);
        craft(test, "redstone_card", 1, 2, REDSTONE_TORCH, item("microchip_1"), AIR, item("card_base"));
        craft(test, "redstone_io", 1, 3, IRON_INGOT, item("microchip_3"), IRON_INGOT, REDSTONE_BLOCK,
                item("redstone_card"), REDSTONE_BLOCK, IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "relay", 1, 3, IRON_INGOT, item("cable"), IRON_INGOT, item("cable"),
                item("network_card"), item("cable"), IRON_INGOT, item("printed_circuit_board"), IRON_INGOT);
        craft(test, "linked_card", 2, 3, ENDER_EYE, AIR, ENDER_EYE, item("network_card"), item("interweb"),
                item("network_card"), item("microchip_3"), AIR, item("microchip_3"));
        craft(test, "network_card", 1, 2, item("cable"), item("microchip_1"), AIR, item("card_base"));
        craft(test, "wireless_network_card_1", 1, 3, REDSTONE_TORCH, item("microchip_1"), REDSTONE_TORCH,
                AIR, item("card_base"), AIR);
        craft(test, "wireless_network_card_2", 1, 2, ENDER_PEARL, item("microchip_2"), AIR, item("card_base"));
        craft(test, "network_card", 1, 2, item("blue_cable"), item("microchip_1"), AIR, item("card_base"));
        var chip = item("microchip_1");
        var pcb = item("printed_circuit_board");
        craft(test, "cpu_1", 1, 3, IRON_NUGGET, REDSTONE, IRON_NUGGET, chip, item("control_unit"), chip,
                IRON_NUGGET, item("alu"), IRON_NUGGET);
        craft(test, "ram_1", 1, 3, chip, IRON_NUGGET, chip, AIR, pcb, AIR);
        craft(test, "graphics_card_1", 1, 3, chip, item("alu"), item("ram_1"), AIR, item("card_base"), AIR);
        craft(test, "computer_case_3", 1, 3, DIAMOND, item("microchip_3"), DIAMOND, IRON_BARS, CHEST,
                IRON_BARS, DIAMOND, pcb, DIAMOND);
        for (String name : List.of("hard_drive_1", "hard_drive_2", "hard_drive_3", "network_card",
                "openos_disk", "floppy_disk", "eeprom", "cpu_creative")) {
            test.assertTrue(item(name).getDefaultMaxStackSize() == 1, name + " must be a single part");
        }
        test.succeed();
    }

    @GameTest
    public void navigationMap(GameTestHelper test) {
        var level = test.getLevel();
        var map = net.minecraft.world.item.MapItem.create(level, 128, -128, (byte)2, true, false);
        var chip = item("microchip_2").getDefaultInstance();
        var gold = GOLD_INGOT.getDefaultInstance();
        var input = CraftingInput.of(3, 3, List.of(gold, COMPASS.getDefaultInstance(), gold, chip, map, chip,
                gold, POTION.getDefaultInstance(), gold));
        var result = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING,input,level).orElseThrow().value().assemble(input);
        var id = net.minecraft.core.component.DataComponents.MAP_ID;
        test.assertTrue(result.is(item("navigation_upgrade")) && map.get(id).equals(result.get(id)), "Lost map");
        test.succeed();
    }

    @GameTest
    public void recipeBook(GameTestHelper test) {
        var level = test.getLevel();
        var recipes = level.recipeAccess().getRecipes().stream().map(holder -> holder.id())
                .filter(key -> key.identifier().getNamespace().equals("opencomputers")).toList();
        test.assertTrue(recipes.size() >= 42, "Incomplete recipe set");
        for (var recipe : recipes) {
            var unlock = level.getServer().getAdvancements().get(id("recipes/" + recipe.identifier().getPath()));
            test.assertTrue(unlock != null && unlock.value().rewards().recipes().equals(List.of(recipe)),
                    "Wrong recipe book unlock for " + recipe);
        }
        test.succeed();
    }

    @GameTest
    public void portableHardware(GameTestHelper test) {
        for(int tier=1;tier<=2;tier++)
            craft(test,"drone_case_"+tier,1,3,END_STONE,COMPASS,END_STONE,item("microchip_"+tier),
                    item("microcontroller_case_"+tier),item("microchip_"+tier),END_STONE,item("component_bus_"+(tier+1)),END_STONE);
        craft(test,"tablet_case_1",1,3,GOLD_INGOT,STONE_BUTTON,GOLD_INGOT,item("component_bus_1"),item("screen_2"),
                item("microchip_3"),GOLD_INGOT,item("printed_circuit_board"),GOLD_INGOT);
        craft(test,"tablet_case_2",1,3,item("microchip_2"),STONE_BUTTON,GOLD_INGOT,item("component_bus_3"),item("screen_2"),
                item("microchip_3"),item("microchip_2"),item("printed_circuit_board"),GOLD_INGOT);
        craft(test,"leash_upgrade",1,3,IRON_INGOT,LEAD,IRON_INGOT,LEAD,item("control_unit"),LEAD,IRON_INGOT,LEAD,IRON_INGOT);
        test.succeed();
    }
}
