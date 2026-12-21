package com.kragnoth.cultivar.client.vault;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.vault.SeedVaultBlock;
import com.kragnoth.cultivar.content.vault.SeedVaultBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The drawer labels on a Seed Vault's front: the most-stocked species, one per drawer, top-left first (upper half,
 * then lower), drawn as small seed icons on the label plates. Data is the block's summary only (see
 * {@link SeedVaultBlockEntity#labels()}), so this costs nothing however full the vault is.
 */
public class SeedVaultRenderer implements BlockEntityRenderer<SeedVaultBlockEntity, SeedVaultRenderer.State> {
    /** Label-plate centres on the 16 px front texture (3 x 3 drawers per half): columns from the left, rows from the top. */
    private static final int[] CENTRES = {3, 8, 13};
    private static final int[] LABEL_ROW = {2, 7, 12};
    private static final double MAX_DISTANCE_SQ = 24 * 24;

    public static final class State extends BlockEntityRenderState {
        private final List<ItemStackRenderState> icons = new ArrayList<>();
        private float yRot;
    }

    private final ItemModelResolver items;

    public SeedVaultRenderer(BlockEntityRendererProvider.Context context) {
        this.items = context.itemModelResolver();
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(SeedVaultBlockEntity be, State state, float partialTick, Vec3 camera,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(be, state, partialTick, camera, breaking);
        state.icons.clear();
        var labels = be.labels();
        if (labels.isEmpty() || be.getLevel() == null || camera.distanceToSqr(be.getBlockPos().getCenter()) > MAX_DISTANCE_SQ) {
            return;
        }
        state.yRot = -be.getBlockState().getValue(SeedVaultBlock.FACING).toYRot(); // turns the front to +z
        var plants = be.getLevel().registryAccess().lookupOrThrow(CultivarRegistries.PLANT);
        for (int i = 0; i < labels.size() && i < SeedVaultBlockEntity.LABELS; i++) {
            ItemStackRenderState icon = new ItemStackRenderState(); // left empty for a plant this client doesn't know
            int seed = (int) be.getBlockPos().asLong() + i;
            plants.get(labels.get(i)).ifPresent(holder -> items.updateForTopItem(icon, CultivarSeedItem.of(Genome.base(holder)),
                    ItemDisplayContext.GUI, be.getLevel(), null, seed));
            state.icons.add(icon);
        }
    }

    @Override
    public void submit(State state, PoseStack ms, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.icons.isEmpty()) {
            return;
        }
        ms.pushPose();
        ms.translate(0.5, 0, 0.5);
        ms.mulPose(Axis.YP.rotationDegrees(state.yRot));
        for (int i = 0; i < state.icons.size(); i++) {
            ItemStackRenderState icon = state.icons.get(i);
            if (icon.isEmpty()) {
                continue;
            }
            int half = i / 9, cell = i % 9; // half 0 = upper
            // The front texture is squeezed onto 15 px of height: the lower body sits on a 1 px plinth, the upper one
            // under a 1 px cornice. Label plates are centred at texel (CENTRES[col], LABEL_ROW[row]).
            double v = LABEL_ROW[cell / 3] * 15 / 16.0;
            double y = half == 0 ? 1 + (15 - v) / 16.0 : (16 - v) / 16.0;
            double x = (CENTRES[cell % 3] - 8) / 16.0; // seen from the front, texel u runs left to right = -x to +x
            ms.pushPose();
            ms.translate(x, y, 0.5 + 0.003);
            ms.scale(0.2f, 0.2f, 0.01f);
            icon.submit(ms, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
            ms.popPose();
        }
        ms.popPose();
    }

    @Override
    public AABB getRenderBoundingBox(SeedVaultBlockEntity be) {
        return new AABB(be.getBlockPos()).expandTowards(0, 1, 0);
    }
}
