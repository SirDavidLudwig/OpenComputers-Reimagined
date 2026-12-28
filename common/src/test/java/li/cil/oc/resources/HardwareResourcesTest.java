package li.cil.oc.resources;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;

class HardwareResourcesTest {
    @Test void allCableColorsHaveModelsDropsAndNames() throws Exception {
        String assets = "/assets/opencomputers/";
        var names = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream(
                assets + "lang/en_us.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(names.has("tag.item.opencomputers.cables"));
        for (var color : "white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split(" ")) {
            var id = color.equals("light_gray") ? "cable" : color + "_cable";
            assertTrue(names.has("block.opencomputers." + id), id);
            assertNotNull(getClass().getResource(assets + "blockstates/" + id + ".json"), id);
            assertNotNull(getClass().getResource(assets + "items/" + id + ".json"), id);
            var loot = getClass().getResourceAsStream("/data/opencomputers/loot_table/blocks/" + id + ".json");
            assertNotNull(loot, id);
            try (loot) {
                assertTrue(new String(loot.readAllBytes(), StandardCharsets.UTF_8).contains("opencomputers:" + id));
            }
        }
    }

    @Test void everyPartHasAnIconNameAndSurvivalRecipeExceptCreativeHardware() throws Exception {
        String assets = "/assets/opencomputers/";
        var names = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream(
                assets + "lang/en_us.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        for (String part : """
                rack server_1 server_2 server_3 server_creative component_bus_1 component_bus_2 component_bus_3
                cpu_1 cpu_2 cpu_3 cpu_creative ram_1 ram_2 ram_3 ram_4 ram_5 ram_6
                graphics_card_1 graphics_card_2 graphics_card_3 network_card wireless_network_card_1 wireless_network_card_2 linked_card redstone_card eeprom
                hard_drive_1 hard_drive_2 hard_drive_3 floppy_disk openos_disk wrench analyzer capacitor power_converter power_distributor
                computer_case_2 computer_case_3 computer_case_creative cable disk_drive raid relay redstone_io
                """.strip().split("\\s+")) {
            boolean block = part.equals("rack") || part.equals("capacitor") || part.startsWith("power_") || part.startsWith("computer_case") || part.equals("cable") || part.equals("disk_drive") || part.equals("relay") || part.equals("raid") || part.equals("redstone_io");
            assertTrue(names.has((block ? "block." : "item.") + "opencomputers." + part), part);
            assertNotNull(getClass().getResource(assets + "items/" + part + ".json"), part);
            if (block) {
                assertNotNull(getClass().getResource(assets + "blockstates/" + part + ".json"));
                assertNotNull(getClass().getResource("/data/opencomputers/loot_table/blocks/" + part + ".json"));
            } else {
                assertNotNull(getClass().getResource(assets + "models/item/" + part + ".json"));
                try (var in = getClass().getResourceAsStream(assets + "textures/item/" + part + ".png")) {
                    assertNotNull(in, part);
                    assertNotNull(ImageIO.read(in), part);
                }
            }
            assertEquals(!part.endsWith("creative"),
                    getClass().getResource("/data/opencomputers/recipe/" + part + ".json") != null, part);
        }
    }
}
