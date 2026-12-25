package li.cil.oc.standalone;

import java.nio.file.Path;

public final class Main {
    public static void main(String[] args) throws Exception {
        boolean openOS = args.length > 0 && args[0].equals("--openos");
        int index = openOS ? 1 : 0;
        if (args.length > index + 1) throw new IllegalArgumentException("Usage: [--openos] [directory]");
        String defaultFolder = openOS ? "run/openos" : "run";
        var folder = Path.of(args.length == index ? defaultFolder : args[index]).toAbsolutePath().normalize();
        var server = ConsoleServer.start(folder, openOS);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
        System.out.println("OpenComputers • Standalone");
        System.out.println("Open " + server.url());
        System.out.println("Saving in " + folder);
        System.out.println("Keep the link private. Press Ctrl+C to stop.");
    }
}
