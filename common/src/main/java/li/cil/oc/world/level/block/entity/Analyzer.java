package li.cil.oc.world.level.block.entity;

import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.InteractionEvent;
import li.cil.oc.core.runtime.EnergyBuffer;
import li.cil.oc.core.runtime.MachineHardware.Cpu;
import li.cil.oc.network.protocol.common.custom.AnalyzerAddress;
import li.cil.oc.world.inventory.CaseSocket;
import li.cil.oc.world.item.HardwareItem;
import li.cil.oc.world.item.OCItems;
import li.cil.oc.world.level.block.CableBlock;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.Locale;
import java.util.UUID;

public record Analyzer(UUID address, Component message) {
    public static void register() {
        var clipboard = new AnalyzerAddress.Clipboard();
        clipboard.register();
        InteractionEvent.RIGHT_CLICK_BLOCK.register((player, hand, pos, face) -> {
            if (li.cil.oc.world.item.UtilityItem.inspect(player,hand,pos,face)) return EventResult.interruptTrue();
            if (!player.getItemInHand(hand).is(OCItems.ANALYZER.get()) || player.isSpectator()) return EventResult.pass();
            var level = player.level();
            if (!level.isLoaded(pos) || !(level.getBlockState(pos).getBlock() instanceof CableBlock
                    || level.getBlockEntity(pos) instanceof WiredEntity)) return EventResult.pass();
            if (level.isClientSide()) clipboard.request(pos);
            else if (player instanceof ServerPlayer server && level.mayInteract(player, pos)) {
                var report = inspect(level, pos, face);
                if (report != null) {
                    server.sendSystemMessage(report.message);
                    if (report.address != null) new AnalyzerAddress(pos, report.address).send(server);
                }
            }
            return EventResult.interruptTrue();
        });
    }

    public static void debug(ServerPlayer player,BlockPos pos,Direction face) {
        var grid=LevelComputers.grid(player.level());
        var old=grid.debuggers.remove(player);
        if (old!=null) old.remove();
        var block=grid.blocks.get(pos);
        var port=block==null ? grid.cables.port(pos) : block.active && block.port!=null ? block.port(face) : null;
        if (port==null) {
            player.sendSystemMessage(Component.literal("Debugger disconnected"));
            return;
        }
        var report=inspect(player.level(),pos,face);
        if (report!=null) player.sendSystemMessage(report.message);
        if (!player.isCreative()) return;
        var probe=grid.network.addComputer(UUID.randomUUID(),(event,args)->{
            li.cil.oc.OpenComputers.LOGGER.info("[Network debugger {}] {}",pos,event);
            return true;
        });
        grid.debuggers.put(player,probe);
        probe.connect(port);
        player.sendSystemMessage(Component.literal("Debugger → "+port.address()+" • "+probe.components().size()+" components"));
        probe.components().forEach((id,name)->li.cil.oc.OpenComputers.LOGGER.info("[Network debugger {}] {} {}",pos,name,id));
    }

    static Analyzer inspect(Level level, BlockPos pos, Direction face) {
        var grid = LevelComputers.grid(level);
        var block = grid.blocks.get(pos);
        var node = block == null ? grid.cables.port(pos) : block.active && block.port != null ? block.port(face) : null;
        if (node == null) return null;
        var message = Component.empty().append(level.getBlockState(pos).getBlock().getName().copy().withStyle(ChatFormatting.GOLD));
        UUID id = block == null || block instanceof PowerEntity ? null : node.address();
        if (block instanceof ComputerCaseEntity pc) {
            id = pc.address();
            var cpu = pc.parts.getItem(CaseSocket.CPU.ordinal());
            int limit = cpu.getItem() instanceof HardwareItem chip && chip.processor()
                    ? Cpu.values()[chip.tier()].maxComponents : 0;
            var session = pc.session();
            line(message, pc.powered() ? "running" : "stopped");
            line(message, "components", session == null ? 0 : session.machine.componentCount(), limit);
            if (!pc.error().isBlank()) line(message, "error", pc.error());
            if (session != null) session.driveHealth((slot, value) -> health(message, slot, value));
        } else if (block instanceof ScreenEntity screen) {
            var origin = grid.blocks.get(screen.originPos());
            if (origin instanceof ScreenEntity source) id = source.address();
            line(message, "dimensions", screen.tile.width(), screen.tile.height());
        } else if (block instanceof RaidEntity raid) {
            var controller = raid.controller();
            line(message, "raid", controller.level(), controller.status());
            for (var disk : controller.disks()) health(message, disk.get("slot"), (Double) disk.get("health"));
        } else if (block instanceof RelayEntity relay) {
            line(message, "queue", relay.relay.queued(), relay.relay.capacity());
        } else if (block instanceof DiskDriveEntity drive) {
            var disk = drive.inventory().getItem(0);
            line(message, disk.isEmpty() ? "empty" : "media", disk.getHoverName());
        }
        if (id != null) {
            var copy = new ClickEvent.CopyToClipboard(id.toString());
            line(message, "address", Component.literal(id.toString()).withStyle(style ->
                    style.withColor(ChatFormatting.AQUA).withClickEvent(copy)));
        }
        var local = block instanceof RelayEntity ? block.battery() : node.buffer();
        if (local != null) line(message, "local", charge(local, false));
        line(message, "network", charge(node.networkPower(), true));
        return new Analyzer(id, message);
    }

    private static void health(MutableComponent message, Object slot, double value) {
        line(message, "health", slot, String.format(Locale.ROOT, "%.1f%%", value));
    }

    private static Component charge(EnergyBuffer power, boolean network) {
        if (power == null) return Component.literal("0/0");
        if (power.unlimited() && (!network || power.totalCapacity() == 0))
            return Component.translatable("analyzer.opencomputers.unlimited");
        return Component.literal(String.format(Locale.ROOT, "%.2f/%.2f",
                network ? power.totalStored() : power.stored(), network ? power.totalCapacity() : power.capacity()));
    }

    private static void line(MutableComponent message, String key, Object... args) {
        message.append("\n").append(Component.translatable("analyzer.opencomputers." + key, args));
    }
}
