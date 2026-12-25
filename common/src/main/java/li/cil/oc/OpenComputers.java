package li.cil.oc;

import dev.architectury.platform.Platform;
import dev.architectury.registry.CreativeTabRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

public final class OpenComputers {
    public static final String MOD_ID = "opencomputers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final Identifier CASE_ID = Identifier.fromNamespaceAndPath(MOD_ID, "computer_case");
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(MOD_ID, Registries.BLOCK);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(MOD_ID, Registries.ITEM);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(MOD_ID, Registries.BLOCK_ENTITY_TYPE);

    private static final RegistrySupplier<ComputerCaseBlock> CASE = BLOCKS.register(CASE_ID,
            () -> new ComputerCaseBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, CASE_ID))
                    .strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops()
                    .lightLevel(state -> state.getValue(BlockStateProperties.LIT) ? 5 : 0)));
    private static final RegistrySupplier<BlockItem> CASE_ITEM = ITEMS.register(CASE_ID,
            () -> new BlockItem(CASE.get(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, CASE_ID)).useBlockDescriptionPrefix()));
    static final RegistrySupplier<BlockEntityType<ComputerCaseEntity>> CASE_ENTITY = ENTITIES.register(CASE_ID,
            () -> new BlockEntityType<>(ComputerCaseEntity::new, Set.of(CASE.get())));

    private OpenComputers() {}

    public static void init() {
        BLOCKS.register();
        ITEMS.register();
        ENTITIES.register();
        CreativeTabRegistry.appendStack(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                Identifier.withDefaultNamespace("redstone_blocks")), () -> CASE_ITEM.get().getDefaultInstance());
        LOGGER.info("Initializing OpenComputers Reimagined for Minecraft {}", Platform.getMinecraftVersion());
    }
}
