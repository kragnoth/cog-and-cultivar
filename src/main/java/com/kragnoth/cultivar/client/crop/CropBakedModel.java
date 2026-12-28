package com.kragnoth.cultivar.client.crop;

import com.mojang.math.Transformation;
import net.neoforged.neoforge.client.model.QuadTransformers;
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
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;
import org.jetbrains.annotations.Nullable;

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
public class CropBakedModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Visual> VISUAL = new ModelProperty<>();

    /** What to draw inside the frame; plant and weed may be null, soil overlays may be empty. */
    private record Visual(@Nullable ResourceLocation plant, PlantRender.Shape shape, boolean model, @Nullable ResourceLocation weed,
                          List<ResourceLocation> soilOverlays, int quarterTurns) {}

    /** A crop model turned by {@code quarterTurns} × 90° about the block's vertical axis. */
    private record ModelKey(ResourceLocation model, int quarterTurns) {}

    /** {@code outside}: a weed's planes stand just outside a crop's, so it shows among wheat. */
    private record Key(ResourceLocation texture, PlantRender.Shape shape, boolean outside) {}

    private final Map<Key, List<BakedQuad>> cache = new ConcurrentHashMap<>();
    private final Map<ModelKey, List<BakedQuad>> modelCache = new ConcurrentHashMap<>();
    private final Map<ResourceLocation, BakedQuad> floorCache = new ConcurrentHashMap<>();
    private final Map<ResourceLocation, Boolean> greyscale = new ConcurrentHashMap<>();

    public CropBakedModel(BakedModel original) {
        super(original);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
        // A field crop: the plant alone, standing on the soil; tall ones stack field-crop segments like cane.
        if (state.getBlock() instanceof FieldCropBlock) {
            BlockPos base = FieldCropBlock.basePos(level, pos);
            if (!(level.getBlockEntity(base) instanceof FieldCropBlockEntity field) || field.genome() == null) {
                return modelData;
            }
            Visual v = plantVisual(field.genome(), field.stage(), pos.getY() - base.getY(), pos.equals(base) ? weedTexture(field.plant()) : null,
                    pos.equals(base) ? soilOverlays(base.below()) : List.of(), base, false);
            return v == null ? modelData : modelData.derive().with(VISUAL, v).build();
        }
        // Segments of a stacked trellis draw their share of the plant rooted at the base.
        if (!(CropBlockEntity.resolve(level, pos).orElse(null) instanceof CropBlockEntity crop)) {
            return modelData;
        }
        int segment = pos.getY() - crop.getBlockPos().getY();
        ResourceLocation weedTex = segment == 0 ? weedTexture(crop.plant()) : null;
        List<ResourceLocation> overlays = segment == 0 ? soilOverlays(crop.getBlockPos().below()) : List.of();
        Visual v = plantVisual(crop.genome(), crop.stage(), segment, weedTex, overlays, crop.getBlockPos(), true);
        return v == null ? modelData : modelData.derive().with(VISUAL, v).build();
    }

    @Nullable
    private static ResourceLocation weedTexture(com.kragnoth.cultivar.content.crop.plant.PlantCore plant) {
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
    private static Visual plantVisual(@Nullable Genome genome, int stage, int segment, @Nullable ResourceLocation weedTex,
                                      List<ResourceLocation> overlays, BlockPos root, boolean onTrellis) {
        int turns = 0;
        ResourceLocation plantTex = null;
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

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand,
                                    ModelData data, @Nullable RenderType renderType) {
        List<BakedQuad> base = super.getQuads(state, side, rand, data, renderType);
        Visual visual = data.get(VISUAL);
        if (visual == null || side != null || (renderType != null && renderType != RenderType.cutout())) {
            return base;
        }
        List<BakedQuad> out = new ArrayList<>(base);
        if (visual.plant() != null && visual.model()) {
            out.addAll(modelCache.computeIfAbsent(new ModelKey(visual.plant(), visual.quarterTurns()), this::bakeModel));
        } else if (visual.plant() != null) {
            out.addAll(cache.computeIfAbsent(new Key(visual.plant(), visual.shape(), false), CropBakedModel::bake));
        }
        if (visual.weed() != null) {
            out.addAll(cache.computeIfAbsent(new Key(visual.weed(), PlantRender.Shape.HASH, true), CropBakedModel::bake));
        }
        for (int i = 0; i < visual.soilOverlays().size(); i++) {
            ResourceLocation tex = visual.soilOverlays().get(i);
            int layer = i;
            out.add(floorCache.computeIfAbsent(tex.withSuffix("_l" + layer), k -> floor(tex, 0.012f + 0.004f * layer)));
        }
        return out;
    }

    // ---------------------------------------------------------------- crop models

    /** Model ids registered by {@link CropClientModule}: everything under {@code models/crop/}. */
    public static ModelResourceLocation modelLocation(ResourceLocation id) {
        return ModelResourceLocation.standalone(id);
    }

    private List<BakedQuad> bakeModel(ModelKey key) {
        List<BakedQuad> quads = bakeModel(key.model());
        if (key.quarterTurns() == 0) {
            return quads;
        }
        Matrix4f m = new Matrix4f().translate(0.5f, 0, 0.5f)
                .rotateY((float) (-Math.PI / 2 * key.quarterTurns())).translate(-0.5f, 0, -0.5f);
        var transformer = QuadTransformers.applying(new Transformation(m));
        List<BakedQuad> out = new ArrayList<>(quads.size());
        for (BakedQuad q : quads) {
            BakedQuad t = transformer.process(q);
            out.add(new BakedQuad(t.getVertices(), t.getTintIndex(), Direction.rotate(m, q.getDirection()), t.getSprite(),
                    t.isShade(), t.hasAmbientOcclusion()));
        }
        return List.copyOf(out);
    }

    private List<BakedQuad> bakeModel(ResourceLocation id) {
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(modelLocation(id));
        RandomSource rand = RandomSource.create(42L);
        List<BakedQuad> quads = new ArrayList<>();
        for (BakedQuad q : model.getQuads(null, null, rand, ModelData.EMPTY, null)) {
            quads.add(q);
        }
        for (Direction d : Direction.values()) {
            quads.addAll(model.getQuads(null, d, rand, ModelData.EMPTY, null));
        }
        // Drop the tint where the pack already coloured the texture, so it isn't tinted twice.
        quads.replaceAll(q -> q.isTinted() && !isGreyscale(q.getSprite())
                ? new BakedQuad(q.getVertices(), -1, q.getDirection(), q.getSprite(), q.isShade(), q.hasAmbientOcclusion())
                : q);
        return List.copyOf(quads);
    }

    private boolean isGreyscale(TextureAtlasSprite sprite) {
        return greyscale.computeIfAbsent(sprite.contents().name(), name -> {
            ResourceLocation file = name.withPath(p -> "textures/" + p + ".png");
            var resource = Minecraft.getInstance().getResourceManager().getResource(file);
            if (resource.isEmpty()) {
                return true;
            }
            try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
                long spread = 0, count = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int abgr = image.getPixelRGBA(x, y);
                        if ((abgr >>> 24) < 16) {
                            continue;
                        }
                        int r = abgr & 0xFF, g = (abgr >> 8) & 0xFF, b = (abgr >> 16) & 0xFF;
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
    private static List<ResourceLocation> soilOverlays(BlockPos soilPos) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return List.of();
        }
        Amendment a = SoilAmendments.client(level.dimension(), soilPos);
        if (a.isEmpty()) {
            return List.of();
        }
        List<ResourceLocation> out = new ArrayList<>(3);
        overlay(out, a.acidity(), "alkaline", "acidic");
        overlay(out, a.nutrients(), "rich", "lean");
        overlay(out, a.humidity(), "wet", "dry");
        return out;
    }

    private static void overlay(List<ResourceLocation> out, int steps, String up, String down) {
        if (steps != 0) {
            out.add(Cultivar.id("block/amendment/" + (steps > 0 ? up : down) + "_" + Math.min(2, Math.abs(steps))));
        }
    }

    /** An up-facing quad covering the block floor at height {@code y}. */
    private static BakedQuad floor(ResourceLocation texture, float y) {
        TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS).getSprite(texture);
        QuadBakingVertexConsumer b = new QuadBakingVertexConsumer();
        b.setSprite(sprite);
        b.setDirection(Direction.UP);
        b.setShade(true);
        b.setHasAmbientOcclusion(false);
        float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
        vertex(b, 0, y, 0, u0, v0, 0, 1, 0);
        vertex(b, 0, y, 1, u0, v1, 0, 1, 0);
        vertex(b, 1, y, 1, u1, v1, 0, 1, 0);
        vertex(b, 1, y, 0, u1, v0, 0, 1, 0);
        return b.bakeQuad();
    }

    // ---------------------------------------------------------------- quad building

    private static List<BakedQuad> bake(Key key) {
        TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager()
                .getAtlas(InventoryMenu.BLOCK_ATLAS).getSprite(key.texture());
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
        QuadBakingVertexConsumer b = new QuadBakingVertexConsumer();
        b.setSprite(sprite);
        b.setDirection(facing);
        b.setShade(true);
        b.setHasAmbientOcclusion(false);
        float nx = facing.getStepX(), ny = facing.getStepY(), nz = facing.getStepZ();
        float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
        // Counter-clockwise from the front: top-left, bottom-left, bottom-right, top-right.
        vertex(b, x0, 1, z0, u0, v0, nx, ny, nz);
        vertex(b, x0, 0, z0, u0, v1, nx, ny, nz);
        vertex(b, x1, 0, z1, u1, v1, nx, ny, nz);
        vertex(b, x1, 1, z1, u1, v0, nx, ny, nz);
        return b.bakeQuad();
    }

    private static void vertex(QuadBakingVertexConsumer b, float x, float y, float z, float u, float v,
                               float nx, float ny, float nz) {
        b.addVertex(x, y, z).setColor(-1).setUv(u, v).setUv2(0, 0).setNormal(nx, ny, nz);
    }
}
