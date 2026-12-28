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
                rack rack_disk_drive terminal_server remote_terminal server_1 server_2 server_3 server_creative component_bus_1 component_bus_2 component_bus_3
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

    @Test void rackPanelsAndPairedRemoteHaveTextures() throws Exception {
        for (String texture : java.util.List.of("block/rack_disk_drive", "block/rack_disk_drive_activity",
                "block/rack_terminal_server", "block/rack_terminal_server_on", "block/rack_terminal_server_presence",
                "item/remote_terminal_on")) {
            try (var in = getClass().getResourceAsStream("/assets/opencomputers/textures/" + texture + ".png")) {
                assertNotNull(in, texture);
                assertNotNull(ImageIO.read(in), texture);
            }
        }
    }

    @Test void rackFrameLeavesFourOpenBaysAndHasABackWall() throws Exception {
        try (var in = getClass().getResourceAsStream("/assets/opencomputers/models/block/rack.json")) {
            var model = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(model.has("elements"), "Solid cube covers the bays");
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int depth = 16;
                for (var element : model.getAsJsonArray("elements")) {
                    var part = element.getAsJsonObject();
                    if (!part.getAsJsonObject("faces").has("north")) continue;
                    var from = part.getAsJsonArray("from");
                    var to = part.getAsJsonArray("to");
                    if (x >= from.get(0).getAsInt() && x < to.get(0).getAsInt()
                            && y >= from.get(1).getAsInt() && y < to.get(1).getAsInt())
                        depth = Math.min(depth, from.get(2).getAsInt());
                }
                boolean rim = x == 0 || x == 15 || y < 2 || y >= 14;
                assertEquals(rim ? 0 : 15, depth, "Rack depth at " + x + "," + y);
            }
        }
    }
}
