package li.cil.oc.resources;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;

class ComputerCaseResourcesTest {
    private static JsonObject json(String path) throws IOException {
        try (var in = ComputerCaseResourcesTest.class.getResourceAsStream("/" + path + ".json")) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void caseSoundsHaveSubtitlesAndPlayableSamples() throws IOException {
        var sounds = json("assets/opencomputers/sounds");
        var names = json("assets/opencomputers/lang/en_us");
        for (var id : "computer_running floppy_insert floppy_eject floppy_access hdd_access tone_40 tone_160 tone_640 tone_1000".split(" ")) {
            var event = sounds.getAsJsonObject(id);
            assertTrue(names.has(event.get("subtitle").getAsString()));
            var variants = event.getAsJsonArray("sounds");
            assertEquals(id.equals("hdd_access") ? 7 : id.equals("floppy_access") ? 6 : 1, variants.size());
            for (var sample : variants) {
                var name = sample.getAsJsonObject().get("name").getAsString();
                try (var in = getClass().getResourceAsStream(name.replace("opencomputers:", "/assets/opencomputers/sounds/") + ".ogg")) {
                    assertNotNull(in, name);
                    assertEquals("OggS", new String(in.readNBytes(4), StandardCharsets.US_ASCII));
                    assertTrue(in.readAllBytes().length > 3700, name);
                }
            }
        }
    }

    @Test
    void menuNamesEverySocketAndControl() throws IOException {
        var names = json("assets/opencomputers/lang/en_us");
        for (var label : "cpu ram card hdd eeprom floppy start stop".split(" "))
            assertTrue(names.has("gui.opencomputers." + label), label);
    }

    @Test
    void originalInventorySheetsAndOverlaysHaveTheExpectedSize() throws IOException {
        for (var panel : new String[]{"background", "computer"}) sheet("gui/" + panel, 256);
        sheet("gui/button_power", 36);
        sheet("gui/keyboard_missing", 16);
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
    void joinedScreensHaveEndMiddleAndCornerTextures() throws IOException {
        for (String side : new String[]{"f", "b"}) {
            for (String part : "ht hm hb ht2 hm2 hb2 vt vm vb vb2 tl tm tr ml mm mr bl bm br bl2 bm2 br2".split(" ")) {
                var name = "/assets/opencomputers/textures/block/screen/" + side + part + ".png";
                try (var in = getClass().getResourceAsStream(name)) {
                    assertNotNull(in, name);
                    var image = ImageIO.read(in);
                    assertEquals(16, image.getWidth());
                    assertEquals(16, image.getHeight());
                }
            }
        }
    }

    @Test
    void displayBlocksHaveModelsAndDrops() throws IOException {
        String assets = "assets/opencomputers/";
        for (String name : new String[]{"screen_1", "screen_2", "screen_3", "keyboard"}) {
            var variants = json(assets + "blockstates/" + name).getAsJsonObject("variants");
            assertEquals(12, variants.size());
            if (name.startsWith("screen")) {
                int yaw = 0;
                for (String facing : new String[]{"north", "east", "south", "west"}) {
                    for (String pitch : new String[]{"north", "up", "down"}) {
                        var variant = variants.getAsJsonObject("facing=" + facing + ",pitch=" + pitch);
                        assertNotNull(variant, name + " " + facing + " " + pitch);
                        assertEquals("opencomputers:block/" + name, variant.get("model").getAsString());
                        assertEquals(yaw, variant.has("y") ? variant.get("y").getAsInt() : 0);
                        int tilt = pitch.equals("up") ? 270 : pitch.equals("down") ? 90 : 0;
                        assertEquals(tilt, variant.has("x") ? variant.get("x").getAsInt() : 0);
                    }
                    yaw += 90;
                }
            }
            var model = json(assets + "models/block/" + name);
            if (name.equals("screen_2") || name.equals("screen_3")) {
                assertEquals("opencomputers:block/screen_1", model.get("parent").getAsString());
                model = json(assets + "models/block/screen_1");
            }
            assertTrue(model.has("textures"));
            assertEquals("opencomputers:block/" + name,
                    json(assets + "items/" + name).getAsJsonObject("model").get("model").getAsString());
            assertTrue(json(assets + "lang/en_us").has("block.opencomputers." + name));
            var pool = json("data/opencomputers/loot_table/blocks/" + name).getAsJsonArray("pools").get(0);
            assertEquals("opencomputers:" + name, pool.getAsJsonObject().getAsJsonArray("entries")
                    .get(0).getAsJsonObject().get("name").getAsString());
        }
    }

    @Test
    void caseAndScreenFacesUseTierTintExceptLamps() throws IOException {
        for (var name : new String[]{"computer_case", "computer_case_on"}) {
            var model = json("assets/opencomputers/models/block/" + name);
            for (var element : model.getAsJsonArray("elements")) {
                var faces = element.getAsJsonObject().getAsJsonObject("faces");
                for (var face : faces.asMap().values()) {
                    var quad = face.getAsJsonObject();
                    if (quad.get("texture").getAsString().equals("#light")) assertFalse(quad.has("tintindex"));
                    else assertTrue(quad.has("tintindex") && quad.get("tintindex").getAsInt() == 0, quad.toString());
                }
            }
        }
    }

    @Test
    void caseAndScreenItemsMatchTierColors() throws IOException {
        int[] colors = {0xababab, 0xffff66, 0x66ffff, 0xc354cd};
        for (String prefix : new String[]{"computer_case", "screen"}) {
            boolean screen = prefix.equals("screen");
            for (int tier = 1; tier <= (screen ? 3 : 4); tier++) {
                String name = prefix + (tier == 4 ? "_creative" : tier == 1 && !screen ? "" : "_" + tier);
                var model = json("assets/opencomputers/items/" + name).getAsJsonObject("model");
                assertTrue(model.has("tints"), name);
                var tint = model.getAsJsonArray("tints").get(0).getAsJsonObject();
                assertEquals("minecraft:constant", tint.get("type").getAsString());
                assertEquals(colors[tier - 1], tint.get("value").getAsInt(), name);
            }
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

    @Test
    void robotItemUsesChassisFacesInsteadOfDisplayingTheEntireTextureSheet() throws IOException {
        sheet("item/robot", 32);
        var model = json("assets/opencomputers/models/item/robot");
        assertTrue(model.has("elements"), "Raw robot atlas as item icon");
        for (var element : model.getAsJsonArray("elements")) {
            for (var face : element.getAsJsonObject().getAsJsonObject("faces").entrySet()) {
                var uv = face.getValue().getAsJsonObject().getAsJsonArray("uv");
                assertTrue(uv.get(1).getAsDouble() <= 8 && uv.get(3).getAsDouble() <= 8);
            }
        }
    }
}
