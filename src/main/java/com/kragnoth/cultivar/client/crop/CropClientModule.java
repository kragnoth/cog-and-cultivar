package com.kragnoth.cultivar.client.crop;

import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.kragnoth.cultivar.content.field.FieldCropModule;
import com.kragnoth.cultivar.content.field.FieldCropBlock;
import com.kragnoth.cultivar.api.crop.CropView;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.color.block.BlockTintSource;
import java.util.List;
import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.client.ClientModule;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CropModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.GrassColor;

/** Wraps every trellis and field-crop blockstate model with {@link CropBakedModel}. */
public final class CropClientModule implements ClientModule {
    @Override
    public String id() {
        return "crop";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        modBus.addListener(CropClientModule::wrapModels);
        modBus.addListener(CropClientModule::registerCropModels);
        modBus.addListener(CropClientModule::registerColors);
        modBus.addListener((RegisterColorHandlersEvent.ItemTintSources event) ->
                event.register(Cultivar.id("seed"), SeedColors.Tint.MAP_CODEC));
        modBus.addListener((net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent event) -> SeedColors.clear());
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingIn event) -> SeedColors.clear());
    }

    /** Every model under {@code models/crop/} in any namespace, so datapack plants can name them. */
    private static void registerCropModels(ModelEvent.RegisterStandalone event) {
        Minecraft.getInstance().getResourceManager().listResources("models/crop", rl -> rl.getPath().endsWith(".json"))
                .keySet().forEach(file -> {
                    String path = file.getPath();
                    Identifier id = file.withPath(path.substring("models/".length(), path.length() - ".json".length()));
                    event.register(CropBakedModel.modelKey(id), SimpleUnbakedStandaloneModel.quadCollection(id));
                });
    }

    /** Tint 0: vanilla stem colour by growth; tint 1: biome grass colour (sugar cane). */
    private static void registerColors(RegisterColorHandlersEvent.BlockTintSources event) {
        event.register(List.of(new StemTint(), new GrassTint()), CropModule.TIMBER_TRELLIS.get(), CropModule.IRON_TRELLIS.get(),
                FieldCropModule.FIELD_CROP.get());
    }

    private record StemTint() implements BlockTintSource {
        private static int byAge(int age) {
            return 0xFF000000 | (age * 32) << 16 | (255 - age * 8) << 8 | age * 4;
        }

        @Override
        public int color(BlockState state) {
            return byAge(7);
        }

        @Override
        public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
            CropView crop = state.getBlock() instanceof FieldCropBlock ? FieldCropBlock.baseEntity(level, pos).orElse(null)
                    : CropBlockEntity.resolve(level, pos).orElse(null);
            if (crop == null || crop.genome() == null) {
                return byAge(7);
            }
            int stages = crop.genome().species().value().stages();
            return byAge(stages <= 1 ? 7 : crop.stage() * 7 / (stages - 1));
        }
    }

    private record GrassTint() implements BlockTintSource {
        @Override
        public int color(BlockState state) {
            return GrassColor.getDefaultColor();
        }

        @Override
        public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
            return BiomeColors.getAverageGrassColor(level, pos);
        }
    }

    private static void wrapModels(ModelEvent.ModifyBakingResult event) {
        CropBakedModel.Cache cache = new CropBakedModel.Cache();
        event.getBakingResult().blockStateModels().replaceAll((state, model) ->
                state.getBlock() instanceof TrellisBlock || state.getBlock() instanceof FieldCropBlock
                        ? new CropBakedModel(model, cache) : model);
    }
}
