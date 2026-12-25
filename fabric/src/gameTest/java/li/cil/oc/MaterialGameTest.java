package li.cil.oc;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;

public class MaterialGameTest {
    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath("opencomputers", name);
    }

    private static Item item(String name) {
        var item = BuiltInRegistries.ITEM.getValue(id(name));
        if (item == Items.AIR) throw new AssertionError("Missing " + name);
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
}
