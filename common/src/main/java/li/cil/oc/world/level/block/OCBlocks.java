package li.cil.oc.world.level.block;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import li.cil.oc.OpenComputers;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ColorCollection;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import static li.cil.oc.OpenComputers.MOD_ID;

public final class OCBlocks {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(MOD_ID, Registries.BLOCK);

    public static final List<RegistrySupplier<ComputerCaseBlock>> CASES = List.of(
            computerCase("computer_case", 1), computerCase("computer_case_2", 2),
            computerCase("computer_case_3", 3), computerCase("computer_case_creative", 4));
    public static final List<RegistrySupplier<ScreenBlock>> SCREENS = List.of(screen(1), screen(2), screen(3));

    public static final RegistrySupplier<PowerBlock> CARPETED_CAPACITOR = metal("carpeted_capacitor", PowerBlock::new);
    public static final RegistrySupplier<SurveyBlock> WAYPOINT = metal("waypoint", WaypointBlock::new);
    public static final RegistrySupplier<SurveyBlock> NET_SPLITTER = metal("net_splitter", NetSplitterBlock::new);
    public static final RegistrySupplier<InterfaceBlock> ADAPTER = metal("adapter", InterfaceBlock::new);
    public static final RegistrySupplier<InterfaceBlock> TRANSPOSER = metal("transposer", InterfaceBlock::new);
    public static final RegistrySupplier<ComputerCaseBlock> MICROCONTROLLER = metal("microcontroller", p -> new ComputerCaseBlock(p.lightLevel(s -> s.getValue(BlockStateProperties.LIT) ? 5 : 0), 1));
    public static final RegistrySupplier<PrinterBlock> PRINTER = metal("printer", PrinterBlock::new);
    public static final RegistrySupplier<PrintBlock> PRINT = metal("print", PrintBlock::new);
    public static final RegistrySupplier<PowerBlock> CHARGER = metal("charger", PowerBlock::new);
    public static final RegistrySupplier<PowerBlock> CAPACITOR = metal("capacitor", PowerBlock::new);
    public static final RegistrySupplier<PowerBlock> CONVERTER = metal("power_converter", PowerBlock::new);
    public static final RegistrySupplier<PowerBlock> DISTRIBUTOR = metal("power_distributor", PowerBlock::new);
    public static final RegistrySupplier<RedstoneBlock> REDSTONE_IO = metal("redstone_io", RedstoneBlock::new);
    public static final RegistrySupplier<RelayBlock> RELAY = metal("relay", RelayBlock::new);
    public static final RegistrySupplier<DiskDriveBlock> DISK_DRIVE = metal("disk_drive", DiskDriveBlock::new);
    public static final RegistrySupplier<SurveyBlock> MOTION_SENSOR = metal("motion_sensor", SurveyBlock::new);
    public static final RegistrySupplier<SurveyBlock> GEOLYZER = metal("geolyzer", SurveyBlock::new);
    public static final RegistrySupplier<SurveyBlock> HOLOGRAM_1 = metal("hologram_1", SurveyBlock.Projector::new);
    public static final RegistrySupplier<SurveyBlock> HOLOGRAM_2 = metal("hologram_2", SurveyBlock.Projector::new);
    public static final RegistrySupplier<WorkshopBlock> ASSEMBLER = metal("assembler", WorkshopBlock::new);
    public static final RegistrySupplier<WorkshopBlock> DISASSEMBLER = metal("disassembler", WorkshopBlock::new);
    public static final RegistrySupplier<RobotBlock> ROBOT = metal("robot", p -> new RobotBlock(p.noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE)));
    public static final RegistrySupplier<RackBlock> RACK = metal("rack", RackBlock::new);
    public static final RegistrySupplier<RaidBlock> RAID = metal("raid", RaidBlock::new);

    public static final ColorCollection<RegistrySupplier<CableBlock>> CABLES = ColorCollection.VALUES.map(color -> {
        String name = color == DyeColor.LIGHT_GRAY ? "cable" : color.getName() + "_cable";
        return BLOCKS.register(name, () -> new CableBlock(wire(name), color));
    });
    public static final RegistrySupplier<KeyboardBlock> KEYBOARD =
            BLOCKS.register("keyboard", () -> new KeyboardBlock(wire("keyboard")));

    public static final List<RegistrySupplier<Block>> CHAMELIUM = Arrays.stream(DyeColor.values())
            .map(color -> material(color.getName() + "_chamelium", Blocks.CONCRETE.pick(color))).toList();
    public static final RegistrySupplier<Block> ARTIFICIAL_END_STONE = material("artificial_end_stone", Blocks.END_STONE);

    private OCBlocks() {}

    public static void register() {
        BLOCKS.register();
    }

    public static DyeColor tierColor(int tier) {
        return switch (tier) {
            case 1 -> DyeColor.LIGHT_GRAY;
            case 2 -> DyeColor.YELLOW;
            case 3 -> DyeColor.CYAN;
            case 4 -> DyeColor.MAGENTA;
            default -> throw new IllegalArgumentException("Invalid tier " + tier);
        };
    }

    private static RegistrySupplier<ComputerCaseBlock> computerCase(String name, int tier) {
        return metal(name, properties -> new ComputerCaseBlock(properties
                .lightLevel(state -> state.getValue(BlockStateProperties.LIT) ? 5 : 0), tier));
    }

    private static RegistrySupplier<ScreenBlock> screen(int tier) {
        String name = "screen_" + tier;
        return BLOCKS.register(name, () -> new ScreenBlock(properties(name).strength(2).sound(BlockSoundSets.METAL), tier));
    }

    private static RegistrySupplier<Block> material(String name, Block base) {
        return BLOCKS.register(name, () -> new Block(BlockBehaviour.Properties.ofFullCopy(base)
                .setId(ResourceKey.create(Registries.BLOCK, OpenComputers.id(name)))));
    }

    private static BlockBehaviour.Properties properties(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, OpenComputers.id(name)));
    }

    private static <T extends Block> RegistrySupplier<T> metal(String name, Function<BlockBehaviour.Properties, T> factory) {
        return BLOCKS.register(name, () -> factory.apply(properties(name)
                .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()));
    }

    private static BlockBehaviour.Properties wire(String name) {
        return properties(name).strength(0.5f).noOcclusion().sound(BlockSoundSets.METAL);
    }
}
