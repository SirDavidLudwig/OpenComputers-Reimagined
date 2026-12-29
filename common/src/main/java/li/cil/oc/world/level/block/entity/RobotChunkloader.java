package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.registries.DeferredRegister;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.component.Callback;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.Map;

final class RobotChunkloader implements Component.NodeListener {
    private static final TicketType TICKET = new TicketType(TicketType.NO_TIMEOUT,
            TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);

    static void register() {
        var tickets = DeferredRegister.create(OpenComputers.MOD_ID, Registries.TICKET_TYPE);
        tickets.register("robot", () -> TICKET);
        tickets.register();
    }

    static final ComponentType<RobotChunkloader> TYPE = new ComponentType<>("chunkloader", Map.of(
            "isActive", new Callback<>("Check whether the area is loaded", (d,c,a) -> new Object[]{d.center != null}),
            "setActive", new Callback<>("Enable or disable chunk loading", (d,c,a) -> {
                boolean active = a.checkBoolean(0);
                if (active == (d.center != null)) return new Object[]{false};
                if (active) d.load(); else d.removed();
                return new Object[]{true};
            })));

    private final ComputerCaseEntity owner;
    private ChunkPos center;

    RobotChunkloader(ComputerCaseEntity owner) { this.owner = owner; }

    @Override public void attached() { load(); }

    private void load() {
        center = ChunkPos.containing(owner.getBlockPos());
        // Minecraft coalesces equal tickets. Only the last device leaving a chunk may release it.
        if (owner.grid.loaders.merge(center,1,Integer::sum) == 1)
            ((ServerLevel)owner.getLevel()).getChunkSource().addTicketWithRadius(TICKET,center,3);
    }

    @Override public void removed() {
        if (center == null) return;
        if (owner.grid.loaders.merge(center,-1,Integer::sum) == 0) {
            owner.grid.loaders.remove(center);
            ((ServerLevel)owner.getLevel()).getChunkSource().removeTicketWithRadius(TICKET,center,3);
        }
        center = null;
    }

    void tick() {
        if (center == null) return;
        if (!owner.power().consume(0.06)) removed();
        else if (!center.contains(owner.getBlockPos())) {
            removed();
            load();
        }
    }
}
