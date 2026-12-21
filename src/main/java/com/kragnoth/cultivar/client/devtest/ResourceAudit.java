package com.kragnoth.cultivar.client.devtest;

import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import com.kragnoth.cultivar.client.crop.CropBakedModel;
import com.kragnoth.cultivar.client.BlockSprites;
import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.plant.PlantRender;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.content.core.CoreModule;
import net.createmod.ponder.api.client.PonderIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Client-side resource audit ({@code /test cultivaraudit}): finds what would only show up as a pink-black cube, a
 * raw translation key or a broken screen, without walking around. Errors are things that are visibly broken;
 * warnings are gaps worth a look (an item without a Create tooltip, a plant without its own name).
 */
final class ResourceAudit {
    final List<String> errors = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    final List<String> info = new ArrayList<>();
    private final Minecraft mc = Minecraft.getInstance();
    private final BlockStateModelSet blockModels = mc.getModelManager().getBlockStateModelSet();
    private final RandomSource rand = RandomSource.create(42L);

    private ResourceAudit() {}

    static ResourceAudit run() {
        ResourceAudit a = new ResourceAudit();
        a.blocks();
        a.items();
        a.plants();
        a.weeds();
        a.overlays();
        a.names();
        a.ponder();
        a.creativeTab();
        if (ModList.get().isLoaded("jei")) {
            JeiAudit.check(a);
        } else {
            a.info.add("JEI not installed: JEI pages not checked");
        }
        return a;
    }

    private static boolean ours(Identifier id) {
        return id.getNamespace().equals(Cultivar.MOD_ID);
    }

    // ---------------------------------------------------------------- models and textures

    private void blocks() {
        int states = 0;
        for (var e : BuiltInRegistries.BLOCK.entrySet()) {
            if (!ours(e.getKey().identifier())) {
                continue;
            }
            Block block = e.getValue();
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                states++;
                BlockStateModel model = blockModels.get(state);
                if (model == blockModels.missingModel()) {
                    errors.add("Block state has no model: " + state);
                    continue;
                }
                List<BlockStateModelPart> parts = new ArrayList<>();
                model.collectParts(rand, parts);
                List<BakedQuad> quads = new ArrayList<>();
                for (BlockStateModelPart part : parts) {
                    quads.addAll(part.getQuads(null));
                    for (Direction d : Direction.values()) {
                        quads.addAll(part.getQuads(d));
                    }
                }
                checkSprites("block " + state, quads, model.particleMaterial().sprite());
            }
        }
        info.add(states + " block states checked");
    }

    private void items() {
        int n = 0;
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            if (!ours(e.getKey().identifier())) {
                continue;
            }
            n++;
            ItemStack stack = new ItemStack(e.getValue());
            var item = new ItemStackRenderState();
            mc.getItemModelResolver().updateForTopItem(item, stack, ItemDisplayContext.GUI, mc.level, null, 0);
            var icon = item.pickParticleMaterial(rand);
            if (item.isEmpty() || icon == null || isMissing(icon.sprite())) { // a missing model shows the missing texture
                errors.add("Item has no model or texture: " + e.getKey().identifier());
            }
        }
        info.add(n + " items checked");
    }

    private void checkSprites(String what, List<BakedQuad> quads, TextureAtlasSprite particle) {
        Set<Identifier> missing = new LinkedHashSet<>();
        for (BakedQuad q : quads) {
            if (isMissing(q.materialInfo().sprite())) {
                missing.add(q.materialInfo().sprite().contents().name());
            }
        }
        if (isMissing(particle)) {
            missing.add(Identifier.withDefaultNamespace("particle"));
        }
        if (!missing.isEmpty()) {
            errors.add("Missing texture in " + what + (missing.contains(MissingTextureAtlasSprite.getLocation()) ? "" : " " + missing));
        }
    }

    private static boolean isMissing(TextureAtlasSprite sprite) {
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
    }

    private boolean spriteMissing(Identifier texture) {
        return isMissing(BlockSprites.get(texture));
    }

    private void plants() {
        if (mc.level == null) {
            return;
        }
        var registry = mc.level.registryAccess().lookupOrThrow(CultivarRegistries.PLANT);
        int n = 0;
        for (var e : registry.entrySet()) {
            n++;
            Identifier id = e.getKey().identifier();
            Plant plant = e.getValue();
            if (plant.render().isEmpty()) {
                errors.add("Plant " + id + " has no render: invisible on trellises and in fields");
                continue;
            }
            PlantRender r = plant.render().get();
            for (Identifier t : r.textures()) {
                if (spriteMissing(t)) {
                    errors.add("Plant " + id + ": missing texture " + t);
                }
            }
            for (Identifier t : r.top()) {
                if (spriteMissing(t)) {
                    errors.add("Plant " + id + ": missing top texture " + t);
                }
            }
            for (Identifier m : com.google.common.collect.Iterables.concat(r.models(), r.trellisModels())) {
                QuadCollection model = CropBakedModel.model(m);
                if (model == null || model.getAll().isEmpty()) {
                    errors.add("Plant " + id + ": missing model " + m);
                } else {
                    checkSprites("plant model " + m, model.getAll(), model.getAll().getFirst().materialInfo().sprite());
                }
            }
        }
        info.add(n + " plants checked");
    }

    private void weeds() {
        if (mc.level == null) {
            return;
        }
        for (var e : mc.level.registryAccess().lookupOrThrow(CultivarRegistries.WEED).entrySet()) {
            Weed w = e.getValue();
            if (w.textures().isEmpty()) {
                errors.add("Blight " + e.getKey().identifier() + " has no textures: invisible");
            }
            for (Identifier t : w.textures()) {
                if (spriteMissing(t)) {
                    errors.add("Blight " + e.getKey().identifier() + ": missing texture " + t);
                }
            }
        }
    }

    private void overlays() {
        for (String kind : List.of("alkaline", "acidic", "rich", "lean", "wet", "dry")) {
            for (int d = 1; d <= 2; d++) {
                Identifier t = Cultivar.id("block/amendment/" + kind + "_" + d);
                if (spriteMissing(t)) {
                    errors.add("Missing conditioner overlay " + t);
                }
            }
        }
    }

    // ---------------------------------------------------------------- text

    private void names() {
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            if (!ours(e.getKey().identifier())) {
                continue;
            }
            String key = e.getValue().getDescriptionId();
            if (!I18n.exists(key)) {
                errors.add("No name for item " + e.getKey().identifier() + " (" + key + ")");
            }
            if (!I18n.exists(key + ".tooltip.summary")) {
                warnings.add("No Create tooltip summary for " + e.getKey().identifier());
            }
        }
        for (var e : BuiltInRegistries.BLOCK.entrySet()) {
            if (ours(e.getKey().identifier()) && !I18n.exists(e.getValue().getDescriptionId())) {
                warnings.add("No name for block " + e.getKey().identifier() + " (shown by Jade)");
            }
        }
        CoreModule.STATS.getEntries().forEach(stat -> {
            if (!I18n.exists("stat." + Cultivar.MOD_ID + "." + stat.getId().getPath())) {
                errors.add("No name for stat " + stat.getId());
            }
        });
        if (mc.level == null) {
            return;
        }
        for (var e : mc.level.registryAccess().lookupOrThrow(CultivarRegistries.PLANT).entrySet()) {
            Identifier id = e.getKey().identifier();
            if (!I18n.exists("plant." + id.getNamespace() + "." + id.getPath())) {
                warnings.add("Plant " + id + " has no lang name (falls back to \"" + id.getPath().replace('_', ' ') + "\")");
            }
        }
        for (var e : mc.level.registryAccess().lookupOrThrow(CultivarRegistries.WEED).entrySet()) {
            Identifier id = e.getKey().identifier();
            if (!I18n.exists("weed." + id.getNamespace() + "." + id.getPath())) {
                warnings.add("Blight " + id + " has no lang name");
            }
        }
        for (var e : mc.level.registryAccess().lookupOrThrow(CultivarRegistries.CROP_INFLUENCE).entrySet()) {
            Identifier id = e.getKey().identifier();
            if (!I18n.exists("influence." + id.getNamespace() + "." + id.getPath())) {
                warnings.add("Crop influence " + id + " has no lang name");
            }
        }
    }

    // ---------------------------------------------------------------- Ponder, creative tab

    /** Compiles every Cultivar Ponder scene (builds its world from the schematic) and reports any that throw. */
    private void ponder() {
        var access = PonderIndex.getSceneAccess();
        int withScenes = 0, scenes = 0;
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            Identifier id = e.getKey().identifier();
            if (!ours(id) || !access.doScenesExistForId(id)) {
                continue;
            }
            withScenes++;
            try {
                scenes += access.compile(id).size();
            } catch (Throwable t) {
                errors.add("Ponder scenes for " + id + " fail to build: " + t);
            }
        }
        info.add(withScenes + " items have Ponder (" + scenes + " scene builds)");
    }

    private void creativeTab() {
        if (mc.level == null || mc.player == null) {
            return;
        }
        CreativeModeTabs.tryRebuildTabContents(mc.level.enabledFeatures(), mc.player.canUseGameMasterBlocks(), mc.level.registryAccess());
        Set<Item> inTab = new LinkedHashSet<>();
        CoreModule.TAB.get().getDisplayItems().forEach(s -> inTab.add(s.getItem()));
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            if (ours(e.getKey().identifier()) && !inTab.contains(e.getValue())) {
                warnings.add("Not in the Cultivar creative tab: " + e.getKey().identifier());
            }
        }
    }
}
