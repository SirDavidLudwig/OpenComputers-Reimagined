package li.cil.oc.world.inventory;

import dev.architectury.registry.menu.MenuRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import li.cil.oc.world.level.block.entity.ScreenEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.inventory.MenuType;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCMenuTypes {
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(MOD_ID, Registries.MENU);

    public static final RegistrySupplier<MenuType<CaseMenu>> COMPUTER_CASE = MENUS.register("computer_case",
            () -> MenuRegistry.ofExtended((id, inventory, tier) -> new CaseMenu(id, inventory, tier, null),
                    ByteBufCodecs.VAR_INT));
    public static final RegistrySupplier<MenuType<TerminalMenu>> TERMINAL = MENUS.register("terminal",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> pos.isEmpty()
                    ? new TerminalMenu(id, null, null)
                    : new TerminalMenu(id, inventory.player.level().getBlockEntity(pos.get()) instanceof ScreenEntity screen
                            ? screen : null), ByteBufCodecs.optional(BlockPos.STREAM_CODEC)));
    public static final RegistrySupplier<MenuType<WorkshopMenu>> WORKSHOP = MENUS.register("workshop",
            () -> MenuRegistry.ofExtended((id, inventory, reverse) -> new WorkshopMenu(id, inventory, reverse, null),
                    ByteBufCodecs.BOOL));
    public static final RegistrySupplier<MenuType<RobotMenu>> ROBOT = MENUS.register("robot",
            () -> MenuRegistry.ofExtended((id, inventory, size) -> new RobotMenu(id, inventory, null, size),
                    ByteBufCodecs.VAR_INT));
    public static final RegistrySupplier<MenuType<RelayMenu>> RELAY = MENUS.register("relay",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new RelayMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));
    public static final RegistrySupplier<MenuType<DiskDriveMenu>> DISK_DRIVE = MENUS.register("disk_drive",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new DiskDriveMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));
    public static final RegistrySupplier<MenuType<RackMenu>> RACK = MENUS.register("rack",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new RackMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));
    public static final RegistrySupplier<MenuType<RaidMenu>> RAID = MENUS.register("raid",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new RaidMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));

    private OCMenuTypes() {}

    public static void register() {
        MENUS.register();
    }
}
