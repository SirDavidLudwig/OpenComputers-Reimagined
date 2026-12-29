package li.cil.oc.world.level.block.entity;

import dev.architectury.attachment.AttachmentRegistry;
import dev.architectury.attachment.AttachmentType;
import dev.architectury.event.events.common.ChunkEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import li.cil.oc.OpenComputers;
import li.cil.oc.config.OCConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LevelComputers {
    private static final AttachmentType<ExecutorService> WORKERS = AttachmentRegistry.registerDefaulted(
            OpenComputers.id("workers"), () -> Executors.newFixedThreadPool(
                    OCConfig.COMPUTER_THREADS.getAsInt(),
                    Thread.ofPlatform().name("OpenComputers worker ", 1).daemon().factory()));

    private static final AttachmentType<WiredEntity.Grid> WIRING = AttachmentRegistry.registerDefaulted(
            OpenComputers.id("wiring"), WiredEntity.Grid::new);

    private LevelComputers() {}

    static WiredEntity.Grid grid(Level level) {
        return WIRING.getOrCreate((InjectedAttachmentHolderExtension) level);
    }

    static ExecutorService workers(MinecraftServer server) {
        return WORKERS.getOrCreate((InjectedAttachmentHolderExtension) server.overworld());
    }

    public static void register() {
        RobotChunkloader.register();
        Nanomachines.register();
        ChunkEvent.LOAD.register((chunk, level, fresh) -> {
            if (!level.isClientSide()) CableNetwork.get(level).load(chunk);
        });
        ChunkEvent.UNLOAD.register((chunk, level) -> {
            if (!level.isClientSide()) CableNetwork.get(level).unload(chunk.getPos());
        });
        TickEvent.SERVER_LEVEL_POST.register(level -> {
            var grid=grid(level);
            Nanomachines.tick(level,grid);
            grid.debuggers.entrySet().removeIf(entry->{
                var player=entry.getKey();
                if (level.players().contains(player) && player.isCreative() && player.isHolding(s->
                        li.cil.oc.world.item.UtilityItem.is(s,li.cil.oc.world.item.UtilityItem.Kind.DEBUGGER))) return false;
                entry.getValue().remove();
                return true;
            });
            grid.update(level::isLoaded);
        });
        LifecycleEvent.SERVER_LEVEL_UNLOAD.register(level -> {
            var grid = WIRING.remove((InjectedAttachmentHolderExtension) level);
            if (grid != null) {
                grid.tablets.values().forEach(TabletComputer::setRemoved);
                grid.closeInternet();
            }
            var workers = WORKERS.remove((InjectedAttachmentHolderExtension) level);
            if (workers != null) workers.close();
        });
    }
}
