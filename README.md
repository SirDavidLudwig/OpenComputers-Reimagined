# OpenComputers Reimagined

An Architectury project for Minecraft Java Edition 26.4.1. This skeleton initializes on Fabric and NeoForge. It has no gameplay content yet.

## Development

Use a JDK 25 or newer and open this directory as a Gradle project. The wrapper compiles for Java 25. On Windows, use `gradlew.bat` in place of `./gradlew`.

```sh
./gradlew build
./gradlew -p core test
./gradlew :common:test
./gradlew :fabric:runClient
./gradlew :neoforge:runClient
```

For a dedicated development server, use `:fabric:runServer` or `:neoforge:runServer`. Each loader has its own `run/` directory. On startup, look for `Initializing OpenComputers Reimagined` in the log.

Before starting a development server, set `server-ip=127.0.0.1` in the loader’s `run/server.properties` (create the file if needed). NeoForge development servers can run in offline mode. Fabric requires you to review the Minecraft EULA before the first full server start.

## Project layout

- `core/` is a pure Java library for reusable computer behavior. Run `./gradlew -p core build` to compile and test it without loading Minecraft tooling. The full project build also runs its tests.
- `common/` contains the Minecraft integration shared by both loaders. Start in [OpenComputers.init()](common/src/main/java/li/cil/oc/OpenComputers.java). Put shared Minecraft assets and data under `common/src/main/resources/`.
- `fabric/` and `neoforge/` contain loader entry points and mod metadata. Each loader jar includes the core library and transformed common code.
- [gradle.properties](gradle.properties) pins the Minecraft, loader, API and mod versions.

## Installation

Use the jar for your loader from `fabric/build/libs/` or `neoforge/build/libs/`. Install the matching [Architectury API](https://modrinth.com/mod/architectury-api) for either loader. Fabric also needs [Fabric API](https://modrinth.com/mod/fabric-api) and [Forge Config API Port](https://modrinth.com/mod/forge-config-api-port) 26.4.4 or later on both client and server. NeoForge has built-in configuration support. The pinned NeoForge version is a beta.

This rewrite shares the `opencomputers` mod ID with [OpenComputers](https://github.com/MightyPirates/OpenComputers). Use a fresh development world. The skeleton cannot load legacy computers or their data.

## Configuration

Both loaders generate `config/opencomputers-local.toml` on first launch. Each installation has its own settings. For multiplayer, edit the server's file. For single-player, edit the client's file. Restart the game or server after editing.

```toml
[computer]
threads = 4
```

`threads` accepts integers from 1 to 64. It reserves a setting for the future computer scheduler. The skeleton does not start any worker threads.

[ComputerConfig](core/src/main/java/li/cil/oc/core/ComputerConfig.java) defines the immutable settings, defaults, and bounds shared by all hosts. A Java host can use `ComputerConfig.DEFAULT` or supply its own instance. In Minecraft, [OCConfig](common/src/main/java/li/cil/oc/config/OCConfig.java) maps local TOML settings to this value. Call `OCConfig.computerConfig()` after configuration loading, for example at server start. NeoForge loads local settings after mod construction, so avoid reading them in static initializers or `OpenComputers.init()`. Local settings are never synchronized to clients.
