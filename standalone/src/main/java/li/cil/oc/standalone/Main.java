package li.cil.oc.standalone;

import java.nio.file.Path;

public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length > 1) throw new IllegalArgumentException("Expected one optional data directory");
        var folder = Path.of(args.length == 0 ? "run" : args[0]).toAbsolutePath().normalize();
        var server = ConsoleServer.start(folder);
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
