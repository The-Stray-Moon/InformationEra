package cc.sighs.informationera.block;

import cc.sighs.informationera.InformationEraNeoForge121;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 方块注册。 */
public final class ModBlocks {

    private ModBlocks() {
    }

    public static final DeferredRegister.Blocks BLOCKS =
            DeferredRegister.createBlocks(InformationEraNeoForge121.MOD_ID);

    /** 放在精妙存储控制器上的储存发生器。 */
    public static final DeferredBlock<StorageGeneratorBlock> STORAGE_GENERATOR = BLOCKS.registerBlock(
            "storage_generator", StorageGeneratorBlock::new,
            BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F, 6.0F)
                    .sound(SoundType.METAL));

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
    }
}
