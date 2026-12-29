package li.cil.oc.resources;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import javax.imageio.ImageIO;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class MaterialResourcesTest {
    private static final String ASSETS = "/assets/opencomputers/";

    private static JsonObject asset(String name) throws IOException {
        try (var in = MaterialResourcesTest.class.getResourceAsStream(ASSETS + name + ".json")) {
            assertNotNull(in, name);
            return JsonParser.parseReader(new InputStreamReader(in, UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void materialBlocksHaveNamesAndMatchingPlacedAndInventoryModels() throws IOException {
        var names = asset("lang/en_us");
        assertTrue(names.has("itemGroup.opencomputers"));
        assertTrue(names.has("tag.item.opencomputers.chamelium_blocks"), "Chamelium block tag");
        var blocks = new ArrayList<String>();
        blocks.add("artificial_end_stone");
        for (var color : DyeColor.values()) blocks.add(color.getName() + "_chamelium");
        for (String id : blocks) {
            assertTrue(names.has("block.opencomputers." + id), id);
            var state = asset("blockstates/" + id).getAsJsonObject("variants").getAsJsonObject("");
            var model = asset("items/" + id).getAsJsonObject("model");
            assertEquals(state.get("model"), model.get("model"), id);
        }
    }

    @Test
    void surveyBlocksUseTheirOwnModelsInWorldAndInventory() throws IOException {
        for (String id : new String[]{"geolyzer", "motion_sensor", "hologram_1", "hologram_2"}) {
            var state = asset("blockstates/" + id).getAsJsonObject("variants").getAsJsonObject("");
            var item = asset("items/" + id).getAsJsonObject("model");
            assertEquals("opencomputers:block/" + id, state.get("model").getAsString());
            assertEquals(state.get("model"), item.get("model"), id);
            var model = asset("models/block/" + id);
            if (id.startsWith("hologram")) assertEquals("opencomputers:block/hologram", model.get("parent").getAsString());
        }
    }

    @Test
    void everyCraftingMaterialHasAnIconAndName() throws IOException {
        String[] materials = """
                angel_upgrade chunkloader_upgrade database_upgrade_1 database_upgrade_2 database_upgrade_3
                hover_upgrade_1 hover_upgrade_2 navigation_upgrade piston_upgrade sticky_piston_upgrade
                sign_upgrade tank_upgrade tank_controller_upgrade trading_upgrade
                cutting_wire acid raw_circuit_board circuit_board printed_circuit_board card_base transistor
                microchip_1 microchip_2 microchip_3 alu control_unit disk_platter interweb button_group
                arrow_keys numeric_keypad tablet_case_1 tablet_case_2 tablet_case_creative
                microcontroller_case_1 microcontroller_case_2 microcontroller_case_creative
                drone_case_1 drone_case_2 drone_case_creative empty_ink_cartridge ink_cartridge chamelium diamond_chip
                """.strip().split("\\s+");
        var names = asset("lang/en_us");
        for (String id : materials) {
            assertTrue(names.has("item.opencomputers." + id), id);
            if (id.contains("_upgrade")) {
                try (var recipe = getClass().getResourceAsStream("/data/opencomputers/recipe/" + id + ".json")) {
                    assertNotNull(recipe, id);
                    assertEquals("opencomputers:" + id, JsonParser.parseReader(new InputStreamReader(recipe, UTF_8))
                            .getAsJsonObject().getAsJsonObject("result").get("id").getAsString());
                }
            }
            var model = asset("items/" + id).getAsJsonObject("model");
            assertEquals("opencomputers:item/" + id, model.get("model").getAsString());
            var textures = asset("models/item/" + id).getAsJsonObject("textures");
            assertEquals("opencomputers:item/" + id, textures.get("layer0").getAsString());
            try (var in = getClass().getResourceAsStream(ASSETS + "textures/item/" + id + ".png")) {
                assertNotNull(in, id);
                assertNotNull(ImageIO.read(in), id);
            }
        }
    }
}
