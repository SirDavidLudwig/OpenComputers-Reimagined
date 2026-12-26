package li.cil.oc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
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
    void originalInventorySheetsAndOverlaysHaveTheExpectedSize() throws IOException {
        for (var panel : new String[]{"background", "computer"}) sheet("gui/" + panel, 256);
        for (var button : new String[]{"button_power", "button_run"}) sheet("gui/" + button, 36);
        sheet("gui/slot", 18);
        sheet("gui/sprites/borders", 16);
        for (var icon : "cpu memory card hdd floppy eeprom tier0 tier1 tier2".split(" "))
            sheet("icons/" + icon, 16);
        assertEquals("Computer", json("assets/opencomputers/lang/en_us").get("container.opencomputers.case").getAsString());
    }

    private void sheet(String name, int size) throws IOException {
        try (var input = getClass().getResourceAsStream("/assets/opencomputers/textures/" + name + ".png")) {
            assertNotNull(input, name);
            var image = ImageIO.read(input);
            assertEquals(size, image.getWidth(), name);
            assertEquals(size, image.getHeight(), name);
        }
    }

    @Test
    void terminalUsesTheOpenComputersHexFont() throws IOException {
        var font = json("assets/opencomputers/font/terminal");
        var hex = font.getAsJsonArray("providers").get(0).getAsJsonObject();
        assertEquals("unihex", hex.get("type").getAsString());
        var path = hex.get("hex_file").getAsString().replace("opencomputers:", "/assets/opencomputers/");
        try (var zip = new java.util.zip.ZipInputStream(getClass().getResourceAsStream(path))) {
            assertEquals("font.hex", zip.getNextEntry().getName());
            var glyphs = new String(zip.readAllBytes(), StandardCharsets.US_ASCII);
            assertTrue(glyphs.contains("0041:0000183C6666667E6666666666000000"));
            assertTrue(glyphs.contains("2500:00000000000000FFFF00000000000000"));
        }
    }

    @Test
    void displayBlocksHaveModelsAndDrops() throws IOException {
        String assets = "assets/opencomputers/";
        for (String name : new String[]{"screen_1", "screen_2", "screen_3", "keyboard"}) {
            var variants = json(assets + "blockstates/" + name).getAsJsonObject("variants");
            assertEquals(name.equals("keyboard") ? 12 : 4, variants.size());
            assertTrue(json(assets + "models/block/" + name).has("textures"));
            assertEquals("opencomputers:block/" + name,
                    json(assets + "items/" + name).getAsJsonObject("model").get("model").getAsString());
            assertTrue(json(assets + "lang/en_us").has("block.opencomputers." + name));
            var pool = json("data/opencomputers/loot_table/blocks/" + name).getAsJsonArray("pools").get(0);
            assertEquals("opencomputers:" + name, pool.getAsJsonObject().getAsJsonArray("entries")
                    .get(0).getAsJsonObject().get("name").getAsString());
        }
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
