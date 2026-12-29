package li.cil.oc.world.level.storage;

import li.cil.oc.core.component.Component;
import li.cil.oc.core.device.MemoryFileSystem;
import li.cil.oc.core.lua.OpenOS;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class CaseMedia {
    private CaseMedia() {}

    public static Component<MemoryFileSystem> installer(net.minecraft.world.item.ItemStack stack) throws Exception {
        String name = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (name.equals("openos_disk")) return installer();
        String label = name.substring(0,name.length()-"_disk".length());
        var files = new LinkedHashMap<String, byte[]>();
        try (var in = CaseMedia.class.getResourceAsStream("/li/cil/oc/loot/" + label + ".zip")) {
            if (in == null) throw new IOException("Missing software disk " + name);
            try (var zip = new java.util.zip.ZipInputStream(in)) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
                    if (!entry.isDirectory()) files.put(entry.getName(),zip.readAllBytes());
            }
        }
        return OpenOS.software(label,files);
    }

    public static Component<MemoryFileSystem> installer() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        for (String path : List.of("bin/redstone.lua", "usr/man/redstone", "boot/96_redstone.lua")) {
            try (var in = CaseMedia.class.getResourceAsStream("/li/cil/oc/openos/" + path)) {
                if (in == null) throw new IOException("Missing OpenOS file " + path);
                files.put(path, in.readAllBytes());
            }
        }
        return OpenOS.installer(files);
    }

    public static Path folder(Level level) throws IOException {
        var folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("opencomputers");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)) throw new IOException("Invalid computer folder");
        return folder;
    }
}
