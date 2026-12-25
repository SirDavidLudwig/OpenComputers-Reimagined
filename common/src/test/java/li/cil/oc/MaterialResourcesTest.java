package li.cil.oc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStreamReader;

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
        for (String key : names.keySet()) {
            if (!key.startsWith("block.opencomputers.")) continue;
            String id = key.substring("block.opencomputers.".length());
            if (id.equals("computer_case")) continue;
            var state = asset("blockstates/" + id).getAsJsonObject("variants").getAsJsonObject("");
            var model = asset("items/" + id).getAsJsonObject("model");
            assertEquals(state.get("model"), model.get("model"), id);
        }
    }

    @Test
    void everyCraftingMaterialHasAnIconAndName() throws IOException {
        String[] materials = """
                cutting_wire acid raw_circuit_board circuit_board printed_circuit_board card_base transistor
                microchip_1 microchip_2 microchip_3 alu control_unit disk_platter interweb button_group
                arrow_keys numeric_keypad tablet_case_1 tablet_case_2 tablet_case_creative
                microcontroller_case_1 microcontroller_case_2 microcontroller_case_creative
                drone_case_1 drone_case_2 drone_case_creative empty_ink_cartridge ink_cartridge chamelium diamond_chip
                """.strip().split("\\s+");
        var names = asset("lang/en_us");
        for (String id : materials) {
            assertTrue(names.has("item.opencomputers." + id), id);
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
