package li.cil.oc.standalone;

import java.nio.file.Path;

public final class Main {
    public static void main(String[] args) throws Exception {
        boolean openOS = args.length > 0 && args[0].equals("--openos");
        int index = openOS ? 1 : 0;
        Integer distance = null;
        boolean relay = false;
        if (args.length > index && args[index].startsWith("--peer=")) {
            String value = args[index++].substring("--peer=".length());
            relay = value.equals("relay");
            distance = relay || value.equals("wire") ? 0 : Integer.parseInt(value);
            if (distance < 1 && !relay && !value.equals("wire")) throw new IllegalArgumentException("Expected a positive distance, wire or relay");
        }
        if (args.length > index + 1) throw new IllegalArgumentException("Usage: [--openos] [--peer=wire|relay|distance] [directory]");
        String defaultFolder = openOS ? "run/openos" : "run";
        var folder = Path.of(args.length == index ? defaultFolder : args[index]).toAbsolutePath().normalize();
        var server = ConsoleServer.start(folder, openOS, distance, relay);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
        System.out.println("OpenComputers • Standalone");
        System.out.println("Open " + server.url());
        if (server.peerUrl() != null) System.out.println("Second computer " + server.peerUrl());
        System.out.println("Saving in " + folder);
        System.out.println("Keep the link private. Press Ctrl+C to stop.");
    }
}
