package com.kragnoth.cultivar.content.bed;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.core.module.CultivarModule;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.capabilities.Capabilities.Fluid;

/** Planter Bed: pipe-fed, self-contained growing station; touching beds share one plot. */
public final class PlanterBedModule implements CultivarModule {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Cultivar.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Cultivar.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Cultivar.MOD_ID);

    public static final DeferredBlock<PlanterBedBlock> BED = BLOCKS.registerBlock("planter_bed", PlanterBedBlock::new,
            () -> BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(1.5f).sound(SoundType.METAL));
    public static final DeferredItem<BlockItem> BED_ITEM = ITEMS.registerSimpleBlockItem(BED);

    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PlanterBedBlockEntity>> BED_BE =
            BLOCK_ENTITIES.register("planter_bed", () -> new BlockEntityType<>(PlanterBedBlockEntity::new, BED.get()));

    @Override
    public String id() {
        return "bed";
    }

    @Override
    public void onConstruct(IEventBus modBus, ModContainer container) {
        modBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent e) -> e.enqueueWork(() ->
                com.kragnoth.slagworks.api.stress.BlockStressValues.IMPACTS.register(BED.get(), () ->
                        com.kragnoth.cultivar.core.config.CultivarServerConfig.SPEC.isLoaded()
                                ? com.kragnoth.cultivar.core.config.CultivarServerConfig.BED_STRESS.get() : 3.0)));
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        modBus.addListener((RegisterCapabilitiesEvent e) -> {
            e.registerBlockEntity(Capabilities.Item.BLOCK, BED_BE.get(), (be, side) -> BedNetwork.items(be));
            e.registerBlockEntity(Capabilities.Fluid.BLOCK, BED_BE.get(), (be, side) -> BedNetwork.fluids(be));
        });
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CoreModule.TAB.getKey()) {
                e.accept(BED_ITEM.get());
            }
        });
    }
}
