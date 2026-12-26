package li.cil.oc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class ComputerCaseResourcesTest {
    private static JsonObject json(String path) throws IOException {
        try (var in = ComputerCaseResourcesTest.class.getResourceAsStream("/" + path + ".json")) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void menuNamesEverySocketAndControl() throws IOException {
        var names = json("assets/opencomputers/lang/en_us");
        for (var label : "cpu ram card hdd eeprom floppy start stop terminal back".split(" "))
            assertTrue(names.has("gui.opencomputers." + label), label);
    }

    @Test
    void caseAssetsCoverEveryFacingAndPowerState() throws IOException {
        String assets = "assets/opencomputers/";
        var variants = json(assets + "blockstates/computer_case").getAsJsonObject("variants");
        for (String facing : new String[]{"north", "east", "south", "west"}) {
            for (boolean on : new boolean[]{false, true}) {
                var variant = variants.getAsJsonObject("facing=" + facing + ",lit=" + on);
                String model = "block/computer_case" + (on ? "_on" : "");
                assertEquals("opencomputers:" + model, variant.get("model").getAsString());
                assertTrue(json(assets + "models/" + model).has("textures"));
            }
        }
        assertEquals("opencomputers:block/computer_case",
                json(assets + "items/computer_case").getAsJsonObject("model").get("model").getAsString());
        assertTrue(json(assets + "lang/en_us").has("block.opencomputers.computer_case"));
    }

    @Test
    void caseDropsItselfAndIsMinedWithAPickaxe() throws IOException {
        var pool = json("data/opencomputers/loot_table/blocks/computer_case").getAsJsonArray("pools").get(0);
        var entry = pool.getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("opencomputers:computer_case", entry.get("name").getAsString());
        var blocks = json("data/minecraft/tags/block/mineable/pickaxe").getAsJsonArray("values");
        assertTrue(blocks.asList().stream().anyMatch(id -> "opencomputers:computer_case".equals(id.getAsString())));
    }
}
