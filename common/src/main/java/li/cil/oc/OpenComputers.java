package li.cil.oc;

import dev.architectury.attachment.AttachmentRegistry;
import dev.architectury.attachment.AttachmentType;
import dev.architectury.event.events.common.ChunkEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import dev.architectury.platform.Platform;
import li.cil.oc.config.OCConfig;
import dev.architectury.registry.CreativeTabRegistry;
import dev.architectury.registry.menu.MenuRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ColorCollection;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;

public final class OpenComputers {
    public static final String MOD_ID = "opencomputers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    static final AttachmentType<ExecutorService> WORKERS = AttachmentRegistry.registerDefaulted(
            Identifier.fromNamespaceAndPath(MOD_ID, "workers"), () -> Executors.newFixedThreadPool(
                    OCConfig.COMPUTER_THREADS.getAsInt(),
                    Thread.ofPlatform().name("OpenComputers worker ", 1).daemon().factory()));

    static final AttachmentType<WiredEntity.Grid> WIRING = AttachmentRegistry.registerDefaulted(
            Identifier.fromNamespaceAndPath(MOD_ID, "wiring"), WiredEntity.Grid::new);

    private static final Identifier CASE_ID = Identifier.fromNamespaceAndPath(MOD_ID, "computer_case");
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(MOD_ID, Registries.BLOCK);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(MOD_ID, Registries.ITEM);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(MOD_ID, Registries.BLOCK_ENTITY_TYPE);

    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(MOD_ID, Registries.MENU);
    static final RegistrySupplier<MenuType<CaseMenu>> CASE_MENU = MENUS.register(CASE_ID,
            () -> MenuRegistry.ofExtended((id, inventory, tier) -> new CaseMenu(id, inventory, tier, null),
                    ByteBufCodecs.VAR_INT));

    private static final List<RegistrySupplier<ComputerCaseBlock>> CASES = List.of(
            computerCase("computer_case", 1), computerCase("computer_case_2", 2),
            computerCase("computer_case_3", 3), computerCase("computer_case_creative", 4));
    static final RegistrySupplier<BlockEntityType<ComputerCaseEntity>> CASE_ENTITY = ENTITIES.register(CASE_ID,
            () -> new BlockEntityType<>(ComputerCaseEntity::new, Set.of(
                    CASES.get(0).get(), CASES.get(1).get(), CASES.get(2).get(), CASES.get(3).get())));

    private static RegistrySupplier<ComputerCaseBlock> computerCase(String name, int tier) {
        var id = Identifier.fromNamespaceAndPath(MOD_ID, name);
        var block = BLOCKS.register(id, () -> new ComputerCaseBlock(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()
                .lightLevel(state -> state.getValue(BlockStateProperties.LIT) ? 5 : 0), tier));
        blockItem(block);
        return block;
    }

    private static void part(String name, HardwareItem.Type type, int model) {
        var id = Identifier.fromNamespaceAndPath(MOD_ID, name);
        ITEMS.register(id, () -> new HardwareItem(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)), type, model));
    }

    private static RegistrySupplier<ScreenBlock> screen(int tier) {
        var id = Identifier.fromNamespaceAndPath(MOD_ID, "screen_" + tier);
        var block = BLOCKS.register(id, () -> new ScreenBlock(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id)).strength(2).sound(BlockSoundSets.METAL), tier));
        blockItem(block);
        return block;
    }

    private static final List<RegistrySupplier<ScreenBlock>> SCREENS = List.of(screen(1), screen(2), screen(3));

    static final RegistrySupplier<BlockEntityType<ScreenEntity>> SCREEN_ENTITY = ENTITIES.register("screen",
            () -> new BlockEntityType<>(ScreenEntity::new, Set.of(
                    SCREENS.get(0).get(), SCREENS.get(1).get(), SCREENS.get(2).get())));
    static final RegistrySupplier<MenuType<TerminalMenu>> TERMINAL_MENU = MENUS.register("terminal",
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new TerminalMenu(id,
                    inventory.player.level().getBlockEntity(pos) instanceof ScreenEntity screen ? screen : null),
                    BlockPos.STREAM_CODEC));

    private static final DeferredRegister<RecipeSerializer<?>> RECIPES =
            DeferredRegister.create(MOD_ID, Registries.RECIPE_SERIALIZER);
    static final RegistrySupplier<RecipeSerializer<ShapedRecipe>>
            LINKED_PAIR = RECIPES.register("linked_pair", LinkedPairRecipe::serializer);

    private static final Identifier REDSTONE_ID = Identifier.fromNamespaceAndPath(MOD_ID, "redstone_io");
    private static final RegistrySupplier<RedstoneBlock> REDSTONE = BLOCKS.register(REDSTONE_ID,
            () -> new RedstoneBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, REDSTONE_ID))
                    .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()));
    static final RegistrySupplier<BlockEntityType<RedstoneEntity>> REDSTONE_ENTITY = ENTITIES.register(REDSTONE_ID,
            () -> new BlockEntityType<>(RedstoneEntity::new, Set.of(REDSTONE.get())));

    private static final Identifier RELAY_ID = Identifier.fromNamespaceAndPath(MOD_ID, "relay");
    private static final RegistrySupplier<RelayBlock> RELAY = BLOCKS.register(RELAY_ID,
            () -> new RelayBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, RELAY_ID))
                    .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()));
    static final RegistrySupplier<BlockEntityType<RelayEntity>> RELAY_ENTITY = ENTITIES.register(RELAY_ID,
            () -> new BlockEntityType<>(RelayEntity::new, Set.of(RELAY.get())));
    static final RegistrySupplier<MenuType<RelayMenu>> RELAY_MENU = MENUS.register(RELAY_ID,
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new RelayMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));

    private static final Identifier DRIVE_ID = Identifier.fromNamespaceAndPath(MOD_ID, "disk_drive");
    private static final RegistrySupplier<DiskDriveBlock> DRIVE = BLOCKS.register(DRIVE_ID,
            () -> new DiskDriveBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, DRIVE_ID))
                    .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()));
    static final RegistrySupplier<BlockEntityType<DiskDriveEntity>> DRIVE_ENTITY = ENTITIES.register(DRIVE_ID,
            () -> new BlockEntityType<>(DiskDriveEntity::new, Set.of(DRIVE.get())));
    static final RegistrySupplier<MenuType<DiskDriveMenu>> DRIVE_MENU = MENUS.register(DRIVE_ID,
            () -> MenuRegistry.ofExtended((id, inventory, pos) -> new DiskDriveMenu(id, inventory, null),
                    BlockPos.STREAM_CODEC));

    public static final ColorCollection<RegistrySupplier<CableBlock>> CABLES = ColorCollection.VALUES.map(color -> {
        String name = color == DyeColor.LIGHT_GRAY ? "cable" : color.getName() + "_cable";
        return BLOCKS.register(name, () -> new CableBlock(wire(name), color));
    });
    private static final RegistrySupplier<KeyboardBlock> KEYBOARD = BLOCKS.register("keyboard", () -> new KeyboardBlock(wire("keyboard")));
    static final RegistrySupplier<BlockEntityType<WiredEntity>> WIRE_ENTITY = ENTITIES.register("wire",
            () -> new BlockEntityType<>(WiredEntity::new, Set.of(KEYBOARD.get())));

    private static BlockBehaviour.Properties wire(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,
                Identifier.fromNamespaceAndPath(MOD_ID, name))).strength(0.5f).noOcclusion().sound(BlockSoundSets.METAL);
    }

    private static void registerHardware() {
        blockItem(DRIVE);
        blockItem(RELAY);
        blockItem(REDSTONE);
        part("redstone_card", HardwareItem.Type.REDSTONE, 1);
        part("linked_card", HardwareItem.Type.LINKED, 3);
        CABLES.forEach(OpenComputers::blockItem);
        blockItem(KEYBOARD);
        for (int i = 1; i <= 3; i++) {
            part("cpu_" + i, HardwareItem.Type.CPU, i);
            part("graphics_card_" + i, HardwareItem.Type.GPU, i);
            part("hard_drive_" + i, HardwareItem.Type.HDD, i);
        }
        for (int i = 1; i <= 6; i++) part("ram_" + i, HardwareItem.Type.RAM, i);
        part("cpu_creative", HardwareItem.Type.CPU, 4);
        part("eeprom", HardwareItem.Type.EEPROM, 1);
        part("network_card", HardwareItem.Type.MODEM, 1);
        part("wireless_network_card_1", HardwareItem.Type.WIRELESS, 1);
        part("wireless_network_card_2", HardwareItem.Type.WIRELESS, 2);
        part("floppy_disk", HardwareItem.Type.FLOPPY, 1);
        part("openos_disk", HardwareItem.Type.INSTALLER, 1);
    }

    private OpenComputers() {}

    private static RegistrySupplier<BlockItem> blockItem(RegistrySupplier<? extends Block> block) {
        var id = block.getId();
        return ITEMS.register(id, () -> new BlockItem(block.get(), new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
    }

    private static RegistrySupplier<Item> material(String name, UnaryOperator<Item.Properties> configure) {
        var id = Identifier.fromNamespaceAndPath(MOD_ID, name);
        return ITEMS.register(id, () -> new Item(configure.apply(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id)))));
    }

    private static void materialBlock(String name, Block base) {
        var id = Identifier.fromNamespaceAndPath(MOD_ID, name);
        blockItem(BLOCKS.register(id, () -> new Block(BlockBehaviour.Properties.ofFullCopy(base)
                .setId(ResourceKey.create(Registries.BLOCK, id)))));
    }

    private static void registerMaterials() {
        for (var name : List.of("cutting_wire", "acid", "raw_circuit_board", "circuit_board",
                "printed_circuit_board", "card_base", "transistor", "diamond_chip", "microchip_1")) {
            material(name, UnaryOperator.identity());
        }
        material("microchip_2", p -> p.rarity(Rarity.UNCOMMON));
        material("microchip_3", p -> p.rarity(Rarity.RARE));
        for (var name : List.of("alu", "control_unit", "disk_platter", "interweb", "button_group",
                "arrow_keys", "numeric_keypad", "chamelium")) {
            material(name, UnaryOperator.identity());
        }
        var empty = material("empty_ink_cartridge", p -> p.stacksTo(1));
        material("ink_cartridge", p -> p.stacksTo(1).craftRemainder(empty.get()));
        for (var device : List.of("tablet", "microcontroller", "drone")) {
            material(device + "_case_1", UnaryOperator.identity());
            material(device + "_case_2", p -> p.rarity(Rarity.UNCOMMON));
            material(device + "_case_creative", p -> p.rarity(Rarity.EPIC));
        }
        for (var color : DyeColor.values()) {
            materialBlock(color.getName() + "_chamelium", Blocks.CONCRETE.pick(color));
        }
        materialBlock("artificial_end_stone", Blocks.END_STONE);
    }

    public static void init() {
        ChunkEvent.LOAD.register((chunk, level, fresh) -> {
            if (!level.isClientSide()) CableNetwork.get(level).load(chunk);
        });
        ChunkEvent.UNLOAD.register((chunk, level) -> {
            if (!level.isClientSide()) CableNetwork.get(level).unload(chunk.getPos());
        });
        TickEvent.SERVER_LEVEL_POST.register(level ->
                WIRING.getOrCreate((InjectedAttachmentHolderExtension) level).update(level::isLoaded));
        LifecycleEvent.SERVER_LEVEL_UNLOAD.register(level -> {
            WIRING.remove((InjectedAttachmentHolderExtension) level);
            var workers = WORKERS.remove((InjectedAttachmentHolderExtension) level);
            if (workers != null) workers.close();
        });
        registerMaterials();
        registerHardware();
        BLOCKS.register();
        ITEMS.register();
        ENTITIES.register();
        MENUS.register();
        RECIPES.register();
        CaseFrame.register();
        CaseSignal.register();
        if (Platform.getEnvironment() == dev.architectury.utils.Env.CLIENT) {
            DRIVE_ENTITY.listen(DiskDriveRenderer::register);
            RELAY_ENTITY.listen(RelayRenderer::register);
            RELAY_MENU.listen(RelayScreen::register);
            DRIVE_MENU.listen(DiskDriveScreen::register);
            CASE_MENU.listen(CaseScreen::register);
            TERMINAL_MENU.listen(TerminalScreen::register);
            CASE_ENTITY.listen(CaseRenderer::register);
            SCREEN_ENTITY.listen(ScreenRenderer::register);
        }
        var tabs = DeferredRegister.create(MOD_ID, Registries.CREATIVE_MODE_TAB);
        tabs.register("main", () -> CreativeTabRegistry.create(builder -> builder
                .title(Component.translatable("itemGroup.opencomputers"))
                .icon(() -> CASES.get(0).get().asItem().getDefaultInstance())
                .displayItems((parameters, output) -> ITEMS.forEach(item -> output.accept(item.get())))));
        tabs.register();
        CreativeTabRegistry.appendStack(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                Identifier.withDefaultNamespace("redstone_blocks")), () -> CASES.get(0).get().asItem().getDefaultInstance());
        LOGGER.info("Initializing OpenComputers Reimagined for Minecraft {}", Platform.getMinecraftVersion());
    }
}
