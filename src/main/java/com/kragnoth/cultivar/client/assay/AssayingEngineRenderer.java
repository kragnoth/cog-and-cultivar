package com.kragnoth.cultivar.client.assay;

import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.plant.PlantRender;
import com.kragnoth.cultivar.client.BlockSprites;
import com.kragnoth.cultivar.content.assay.AssayingEngineBlockEntity;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.slagworks.AllPartialModels;
import com.kragnoth.slagworks.content.kinetics.base.KineticBlockEntityRenderer;
import com.kragnoth.slagworks.content.kinetics.base.KineticRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * Spins a Create cogwheel in the Assayer's gear window (like the Mechanical Crafter's, on the vertical axis, so it meshes
 * with neighbouring Assayers and cogwheels) and the half-shaft below. The seed under test is drawn as a sprout in the
 * soil pit, using that plant's own textures: it grows from the first stage toward the second as the assay progresses,
 * and starts over with the next seed.
 */
public class AssayingEngineRenderer extends KineticBlockEntityRenderer<AssayingEngineBlockEntity> {
    /** Soil surface in the pit, and the sprout's footprint (inside the 6 px window). */
    private static final float SOIL = 11 / 16f, HALF = 2.6f / 16f, MIN_H = 1.5f / 16f, MAX_H = 5.2f / 16f;

    /** The sprout, as either a texture (with its height) or the seed item lying in the soil. */
    private static final class State extends KineticRenderState {
        @Nullable
        private TextureAtlasSprite sprite;
        private float height;
        private final ItemStackRenderState seed = new ItemStackRenderState();
    }

    private final ItemModelResolver items;

    public AssayingEngineRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
        this.items = context.itemModelResolver();
    }

    @Override
    public KineticRenderState createRenderState() {
        return new State();
    }

    @Override
    protected void extractModel(AssayingEngineBlockEntity be, KineticRenderState state) {
        state.renderBlockModel = false;
        state.orientedPart = AllPartialModels.SHAFTLESS_COGWHEEL.get(Direction.Axis.Y);
        state.partial = AllPartialModels.SHAFT_HALF.get();
        state.partialFacing = Direction.DOWN;
        extractSprout(be, (State) state);
    }

    private void extractSprout(AssayingEngineBlockEntity be, State state) {
        state.sprite = null;
        state.seed.clear();
        ItemStack seed = be.inventory.getStackInSlot(AssayingEngineBlockEntity.SEED_IN);
        Genome genome = seed.get(CoreModule.GENOME.get());
        if (genome == null) {
            return;
        }
        Plant plant = genome.species().value();
        PlantRender render = plant.render().orElse(null);
        float t = Math.min(1f, be.progress() / AssayingEngineBlockEntity.WORK);
        int stages = plant.stages();
        Identifier tex = render == null || render.textures().isEmpty() ? null
                : render.textureFor(t < 0.5f ? 0 : Math.min(1, stages - 1), stages);
        if (tex == null) { // model-only plants (melons, cocoa): the seed itself lies in the soil
            items.updateForTopItem(state.seed, seed, ItemDisplayContext.FIXED, be.getLevel(), null, (int) be.getBlockPos().asLong());
            return;
        }
        state.sprite = BlockSprites.get(tex);
        state.height = MIN_H + (MAX_H - MIN_H) * t;
    }

    @Override
    public void submit(KineticRenderState kinetic, PoseStack ms, SubmitNodeCollector collector, CameraRenderState camera) {
        super.submit(kinetic, ms, collector, camera);
        State state = (State) kinetic;
        int light = state.lightCoords;
        if (!state.seed.isEmpty()) {
            ms.pushPose();
            ms.translate(0.5, SOIL + 0.01, 0.5);
            ms.mulPose(Axis.XP.rotationDegrees(90));
            ms.scale(0.3f, 0.3f, 0.3f);
            state.seed.submit(ms, collector, light, OverlayTexture.NO_OVERLAY, 0);
            ms.popPose();
        }
        if (state.sprite != null) {
            TextureAtlasSprite sprite = state.sprite;
            float h = state.height;
            // Two crossed planes, like a crop, the texture squeezed to the sprout's height.
            collector.submitCustomGeometry(ms, Sheets.cutoutBlockSheet(), (m, vc) -> {
                quad(vc, m, sprite, 0.5f - HALF, 0.5f - HALF, 0.5f + HALF, 0.5f + HALF, h, light);
                quad(vc, m, sprite, 0.5f - HALF, 0.5f + HALF, 0.5f + HALF, 0.5f - HALF, h, light);
            });
        }
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose m, TextureAtlasSprite s, float x0, float z0, float x1, float z1,
                             float h, int light) {
        float u0 = s.getU0(), u1 = s.getU1(), v0 = s.getV0(), v1 = s.getV1();
        float y0 = SOIL, y1 = SOIL + h;
        // Front and back, so the plane shows from both sides.
        vertex(vc, m, x0, y0, z0, u0, v1, light);
        vertex(vc, m, x1, y0, z1, u1, v1, light);
        vertex(vc, m, x1, y1, z1, u1, v0, light);
        vertex(vc, m, x0, y1, z0, u0, v0, light);
        vertex(vc, m, x0, y1, z0, u0, v0, light);
        vertex(vc, m, x1, y1, z1, u1, v0, light);
        vertex(vc, m, x1, y0, z1, u1, v1, light);
        vertex(vc, m, x0, y0, z0, u0, v1, light);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose m, float x, float y, float z, float u, float v, int light) {
        vc.addVertex(m, x, y, z).setColor(255, 255, 255, 255).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(m, 0, 1, 0);
    }
}
