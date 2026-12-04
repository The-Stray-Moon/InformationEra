package cc.sighs.informationera.block;

import cc.sighs.informationera.InformationEraNeoForge121;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 方块实体注册。 */
public final class ModBlockEntities {

    private ModBlockEntities() {
    }

    public static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, InformationEraNeoForge121.MOD_ID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StorageGeneratorBlockEntity>> STORAGE_GENERATOR =
            TYPES.register("storage_generator", () -> BlockEntityType.Builder
                    .of(StorageGeneratorBlockEntity::new, ModBlocks.STORAGE_GENERATOR.get())
                    .build(null));

    public static void register(IEventBus modEventBus) {
        TYPES.register(modEventBus);
    }
}
