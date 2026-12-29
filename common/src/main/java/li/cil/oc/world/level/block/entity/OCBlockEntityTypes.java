package li.cil.oc.world.level.block.entity;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import li.cil.oc.world.level.block.OCBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCBlockEntityTypes {
    private static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(MOD_ID, Registries.BLOCK_ENTITY_TYPE);

    public static final RegistrySupplier<BlockEntityType<ComputerCaseEntity>> COMPUTER_CASE =
            register("computer_case", ComputerCaseEntity::create, java.util.stream.Stream.concat(OCBlocks.CASES.stream(), java.util.stream.Stream.of(OCBlocks.MICROCONTROLLER)).toList());
    public static final RegistrySupplier<BlockEntityType<ScreenEntity>> SCREEN =
            register("screen", ScreenEntity::new, OCBlocks.SCREENS);
    public static final RegistrySupplier<BlockEntityType<RedstoneEntity>> REDSTONE_IO =
            register("redstone_io", RedstoneEntity::new, List.of(OCBlocks.REDSTONE_IO));
    public static final RegistrySupplier<BlockEntityType<RelayEntity>> RELAY =
            register("relay", RelayEntity::new, List.of(OCBlocks.RELAY));
    public static final RegistrySupplier<BlockEntityType<DiskDriveEntity>> DISK_DRIVE =
            register("disk_drive", DiskDriveEntity::new, List.of(OCBlocks.DISK_DRIVE));
    public static final RegistrySupplier<BlockEntityType<InterfaceEntity>> INTERFACE =
            register("interface", InterfaceEntity::new, List.of(OCBlocks.ADAPTER, OCBlocks.TRANSPOSER));
    public static final RegistrySupplier<BlockEntityType<SurveyEntity>> SURVEY =
            register("survey", SurveyEntity::new, List.of(OCBlocks.NET_SPLITTER, OCBlocks.WAYPOINT, OCBlocks.MOTION_SENSOR, OCBlocks.GEOLYZER, OCBlocks.HOLOGRAM_1, OCBlocks.HOLOGRAM_2));
    public static final RegistrySupplier<BlockEntityType<PrinterEntity>> PRINTER =
            register("printer", PrinterEntity::new, List.of(OCBlocks.PRINTER));
    public static final RegistrySupplier<BlockEntityType<PrintEntity>> PRINT =
            register("print", PrintEntity::new, List.of(OCBlocks.PRINT));
    public static final RegistrySupplier<BlockEntityType<WorkshopEntity>> WORKSHOP =
            register("workshop", WorkshopEntity::new, List.of(OCBlocks.ASSEMBLER, OCBlocks.DISASSEMBLER));
    public static final RegistrySupplier<BlockEntityType<RobotEntity>> ROBOT =
            register("robot", RobotEntity::new, List.of(OCBlocks.ROBOT));
    public static final RegistrySupplier<BlockEntityType<RackEntity>> RACK =
            register("rack", RackEntity::new, List.of(OCBlocks.RACK));
    public static final RegistrySupplier<BlockEntityType<RaidEntity>> RAID =
            register("raid", RaidEntity::new, List.of(OCBlocks.RAID));
    public static final RegistrySupplier<BlockEntityType<PowerEntity>> POWER =
            register("power", PowerEntity::new, List.of(OCBlocks.CHARGER, OCBlocks.CAPACITOR, OCBlocks.CARPETED_CAPACITOR, OCBlocks.CONVERTER, OCBlocks.DISTRIBUTOR));
    public static final RegistrySupplier<BlockEntityType<WiredEntity>> WIRE =
            register("wire", WiredEntity::new, List.of(OCBlocks.KEYBOARD));

    private OCBlockEntityTypes() {}

    public static void register() {
        TYPES.register();
    }

    private static <T extends BlockEntity> RegistrySupplier<BlockEntityType<T>> register(
            String name, BlockEntityType.BlockEntitySupplier<T> factory,
            List<? extends RegistrySupplier<? extends Block>> variants) {
        return TYPES.register(name, () -> {
            Set<Block> blocks = variants.stream().map(RegistrySupplier::get).collect(Collectors.toUnmodifiableSet());
            return new BlockEntityType<>(factory, blocks);
        });
    }
}
