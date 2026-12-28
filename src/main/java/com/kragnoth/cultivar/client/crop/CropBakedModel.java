package com.kragnoth.cultivar.client.crop;

import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;
import net.neoforged.neoforge.client.model.quad.QuadTransforms;
import net.neoforged.neoforge.client.model.quad.MutableQuad;
import net.neoforged.neoforge.client.model.quad.BakedNormals;
import net.neoforged.neoforge.client.model.DelegateBlockStateModel;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import com.kragnoth.cultivar.client.ExtraQuads;
import com.kragnoth.cultivar.client.BlockSprites;
import com.mojang.math.Transformation;
import org.joml.Matrix4f;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.plant.PlantRender;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.field.FieldCropBlock;
import com.kragnoth.cultivar.content.field.FieldCropBlockEntity;
import com.kragnoth.cultivar.content.soil.Amendment;
import com.kragnoth.cultivar.content.soil.SoilAmendments;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wraps the trellis block model and adds the plant (and weed) as extra quads baked into the chunk mesh.
 * No block-entity renderer, so a field of crops costs nothing per frame; meshes rebuild only when a crop
 * changes stage. Quads are cached per (sprite, shape) and the cache dies with the model on resource reload.
 */
public class CropBakedModel extends DelegateBlockStateModel {
    /** What to draw inside the frame; plant and weed may be null, soil overlays may be empty. */
    private record Visual(@Nullable Identifier plant, PlantRender.Shape shape, boolean model, @Nullable Identifier weed,
                          List<Identifier> soilOverlays, int quarterTurns) {}

    /** A crop model turned by {@code quarterTurns} × 90° about the block's vertical axis. */
    private record ModelKey(Identifier model, int quarterTurns) {}

    /** {@code outside}: a weed's planes stand just outside a crop's, so it shows among wheat. */
    private record Key(Identifier texture, PlantRender.Shape shape, boolean outside) {}

    /** Baked quads, shared by every wrapped block state of one resource reload. */
    static final class Cache {
        private final Map<Key, List<BakedQuad>> planes = new ConcurrentHashMap<>();
        private final Map<ModelKey, List<BakedQuad>> models = new ConcurrentHashMap<>();
        private final Map<Identifier, BakedQuad> floors = new ConcurrentHashMap<>();
        private final Map<Identifier, Boolean> greyscale = new ConcurrentHashMap<>();
    }

    private final Cache cache;

    CropBakedModel(BlockStateModel original, Cache cache) {
        super(original);
        this.cache = cache;
    }

    /** Reads the crop, so it gives no geometry key (the default) and is asked again for every block. */
    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockStateModelPart> parts) {
        super.collectParts(level, pos, state, random, parts);
        Visual visual = visual(level, pos, state);
        if (visual != null) {
            parts.add(new ExtraQuads(quads(visual), particleMaterial(level, pos, state)));
        }
    }

    @Nullable
    private static Visual visual(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        // A field crop: the plant alone, standing on the soil; tall ones stack field-crop segments like cane.
        if (state.getBlock() instanceof FieldCropBlock) {
            BlockPos base = FieldCropBlock.basePos(level, pos);
            if (!(level.getBlockEntity(base) instanceof FieldCropBlockEntity field) || field.genome() == null) {
                return null;
            }
            return plantVisual(field.genome(), field.stage(), pos.getY() - base.getY(), pos.equals(base) ? weedTexture(field.plant()) : null,
                    pos.equals(base) ? soilOverlays(base.below()) : List.of(), base, false);
        }
        // Segments of a stacked trellis draw their share of the plant rooted at the base.
        CropBlockEntity crop = CropBlockEntity.resolve(level, pos).orElse(null);
        if (crop == null) {
            return null;
        }
        int segment = pos.getY() - crop.getBlockPos().getY();
        Identifier weedTex = segment == 0 ? weedTexture(crop.plant()) : null;
        List<Identifier> overlays = segment == 0 ? soilOverlays(crop.getBlockPos().below()) : List.of();
        return plantVisual(crop.genome(), crop.stage(), segment, weedTex, overlays, crop.getBlockPos(), true);
    }

    @Nullable
    private static Identifier weedTexture(com.kragnoth.cultivar.content.crop.plant.PlantCore plant) {
        if (plant.weed() == null || plant.weed().value().textures().isEmpty()) {
            return null;
        }
        Weed weed = plant.weed().value();
        int i = Math.min(weed.textures().size() - 1, plant.weedStage() * weed.textures().size() / Math.max(1, weed.stages()));
        return weed.textures().get(i);
    }

    /**
     * What one block of a plant shows: single-block plants draw at segment 0 only; tall plants fill each segment by
     * growth (the top segment with its own top textures). Shared by trellis stacks and field-crop stacks.
     */
    @Nullable
    private static Visual plantVisual(@Nullable Genome genome, int stage, int segment, @Nullable Identifier weedTex,
                                      List<Identifier> overlays, BlockPos root, boolean onTrellis) {
        int turns = 0;
        Identifier plantTex = null;
        PlantRender.Shape shape = PlantRender.Shape.HASH;
        boolean model = false;
        if (genome != null) {
            Plant plant = genome.species().value();
            if (plant.render().isPresent()) {
                PlantRender render = plant.render().get();
                model = render.usesModels();
                shape = render.shape();
                if (render.randomRotation()) {
                    turns = (int) Math.floorMod(net.minecraft.util.Mth.getSeed(root), 4L);
                }
                if (plant.height() <= 1) {
                    if (segment == 0) {
                        plantTex = model ? render.modelFor(stage, plant.stages(), onTrellis) : render.textureFor(stage, plant.stages());
                    }
                } else {
                    double fill = plant.heightAt(stage) - segment;
                    if (fill > 0) {
                        boolean top = segment == plant.height() - 1;
                        plantTex = top ? render.forTopFill(Math.min(1.0, fill)) : render.forFill(Math.min(1.0, fill));
                    }
                }
            }
        }
        if (plantTex == null && weedTex == null && overlays.isEmpty()) {
            return null;
        }
        return new Visual(plantTex, shape, model, weedTex, overlays, turns);
    }

    private List<BakedQuad> quads(Visual visual) {
        List<BakedQuad> out = new ArrayList<>();
        if (visual.plant() != null && visual.model()) {
            out.addAll(cache.models.computeIfAbsent(new ModelKey(visual.plant(), visual.quarterTurns()), this::bakeModel));
        } else if (visual.plant() != null) {
            out.addAll(cache.planes.computeIfAbsent(new Key(visual.plant(), visual.shape(), false), CropBakedModel::bake));
        }
        if (visual.weed() != null) {
            out.addAll(cache.planes.computeIfAbsent(new Key(visual.weed(), PlantRender.Shape.HASH, true), CropBakedModel::bake));
        }
        for (int i = 0; i < visual.soilOverlays().size(); i++) {
            Identifier tex = visual.soilOverlays().get(i);
            int layer = i;
            out.add(cache.floors.computeIfAbsent(tex.withSuffix("_l" + layer), k -> floor(tex, 0.012f + 0.004f * layer)));
        }
        return out;
    }

    // ---------------------------------------------------------------- crop models

    /** Models registered by {@link CropClientModule}: everything under {@code models/crop/}. */
    private static final Map<Identifier, StandaloneModelKey<QuadCollection>> MODEL_KEYS = new ConcurrentHashMap<>();

    static StandaloneModelKey<QuadCollection> modelKey(Identifier id) {
        return MODEL_KEYS.computeIfAbsent(id, k -> new StandaloneModelKey<>(k::toString));
    }

    /** A crop model's quads; null if no such model was loaded. */
    @Nullable
    public static QuadCollection model(Identifier id) {
        return Minecraft.getInstance().getModelManager().getStandaloneModel(modelKey(id));
    }

    private List<BakedQuad> bakeModel(ModelKey key) {
        QuadCollection model = model(key.model());
        if (model == null) {
            return List.of();
        }
        Matrix4f m = new Matrix4f().translate(0.5f, 0, 0.5f)
                .rotateY((float) (-Math.PI / 2 * key.quarterTurns())).translate(-0.5f, 0, -0.5f);
        Transformation turn = new Transformation(m);
        List<BakedQuad> out = new ArrayList<>();
        for (BakedQuad q : model.getAll()) {
            MutableQuad quad = new MutableQuad().setFrom(key.quarterTurns() == 0 ? q : QuadTransforms.applyTransformation(q, turn));
            if (key.quarterTurns() != 0) {
                quad.setDirection(Direction.rotate(m, q.direction()));
            }
            // Drop the tint where the pack already coloured the texture, so it isn't tinted twice.
            if (q.materialInfo().isTinted() && !isGreyscale(q.materialInfo().sprite())) {
                quad.setTintIndex(-1);
            }
            out.add(quad.toBakedQuad());
        }
        return List.copyOf(out);
    }

    private boolean isGreyscale(TextureAtlasSprite sprite) {
        return cache.greyscale.computeIfAbsent(sprite.contents().name(), name -> {
            Identifier file = name.withPath(p -> "textures/" + p + ".png");
            var resource = Minecraft.getInstance().getResourceManager().getResource(file);
            if (resource.isEmpty()) {
                return true;
            }
            try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
                long spread = 0, count = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int argb = image.getPixel(x, y);
                        if ((argb >>> 24) < 16) {
                            continue;
                        }
                        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
                        spread += Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                        count++;
                    }
                }
                return count == 0 || spread / count < 16;
            } catch (IOException e) {
                return true;
            }
        });
    }

    // ---------------------------------------------------------------- soil conditioner overlay

    /**
     * Dusting on the soil inside the frame, one layer per amended property ({@code block/amendment/<kind>_<1|2>}),
     * so a conditioned soil reads at a glance even under a cloche. The trellis is the only thing drawn there, so
     * the overlay sits on the floor of the trellis block rather than on (any mod's) soil model.
     */
    private static List<Identifier> soilOverlays(BlockPos soilPos) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return List.of();
        }
        Amendment a = SoilAmendments.client(level.dimension(), soilPos);
        if (a.isEmpty()) {
            return List.of();
        }
        List<Identifier> out = new ArrayList<>(3);
        overlay(out, a.acidity(), "alkaline", "acidic");
        overlay(out, a.nutrients(), "rich", "lean");
        overlay(out, a.humidity(), "wet", "dry");
        return out;
    }

    private static void overlay(List<Identifier> out, int steps, String up, String down) {
        if (steps != 0) {
            out.add(Cultivar.id("block/amendment/" + (steps > 0 ? up : down) + "_" + Math.min(2, Math.abs(steps))));
        }
    }

    /** An up-facing quad covering the block floor at height {@code y}. */
    private static BakedQuad floor(Identifier texture, float y) {
        MutableQuad q = start(BlockSprites.get(texture), Direction.UP);
        vertex(q, 0, 0, y, 0, 0, 0);
        vertex(q, 1, 0, y, 1, 0, 1);
        vertex(q, 2, 1, y, 1, 1, 1);
        vertex(q, 3, 1, y, 0, 1, 0);
        return q.toBakedQuad();
    }

    // ---------------------------------------------------------------- quad building

    private static List<BakedQuad> bake(Key key) {
        TextureAtlasSprite sprite = BlockSprites.get(key.texture());
        List<BakedQuad> quads = new ArrayList<>();
        if (key.shape() == PlantRender.Shape.HASH) {
            for (float c : key.outside() ? new float[]{0.19f, 0.81f} : new float[]{0.25f, 0.75f}) {
                plane(quads, sprite, c, 0, c, 1, Direction.EAST);   // x = c, spans z
                plane(quads, sprite, 0, c, 1, c, Direction.SOUTH);  // z = c, spans x
            }
        } else {
            plane(quads, sprite, 0.15f, 0.15f, 0.85f, 0.85f, Direction.EAST);
            plane(quads, sprite, 0.15f, 0.85f, 0.85f, 0.15f, Direction.EAST);
        }
        return List.copyOf(quads);
    }

    /** A vertical, double-sided plane from (x0, z0) to (x1, z1), full block height. */
    private static void plane(List<BakedQuad> out, TextureAtlasSprite sprite, float x0, float z0, float x1, float z1, Direction facing) {
        out.add(quad(sprite, facing, x0, z0, x1, z1));
        out.add(quad(sprite, facing.getOpposite(), x1, z1, x0, z0));
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, Direction facing, float x0, float z0, float x1, float z1) {
        MutableQuad q = start(sprite, facing);
        // Counter-clockwise from the front: top-left, bottom-left, bottom-right, top-right.
        vertex(q, 0, x0, 1, z0, 0, 0);
        vertex(q, 1, x0, 0, z0, 0, 1);
        vertex(q, 2, x1, 0, z1, 1, 1);
        vertex(q, 3, x1, 1, z1, 1, 0);
        return q.toBakedQuad();
    }

    private static MutableQuad start(TextureAtlasSprite sprite, Direction facing) {
        return new MutableQuad().setSprite(new Material.Baked(sprite, false)).setDirection(facing).setShade(true)
                .setAmbientOcclusion(false).setNormal(BakedNormals.of(BakedNormals.pack(facing.getStepX(), facing.getStepY(), facing.getStepZ())));
    }

    private static void vertex(MutableQuad q, int i, float x, float y, float z, float u, float v) {
        q.setPosition(i, x, y, z).setUvFromSprite(i, u, v);
    }
}
