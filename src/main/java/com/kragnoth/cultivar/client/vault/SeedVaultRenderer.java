package com.kragnoth.cultivar.client.vault;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.vault.SeedVaultBlock;
import com.kragnoth.cultivar.content.vault.SeedVaultBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/**
 * The drawer labels on a Seed Vault's front: the most-stocked species, one per drawer, top-left first (upper half,
 * then lower), drawn as small seed icons on the label plates. Data is the block's summary only (see
 * {@link SeedVaultBlockEntity#labels()}), so this costs nothing however full the vault is.
 */
public class SeedVaultRenderer implements BlockEntityRenderer<SeedVaultBlockEntity> {
    /** Label-plate centres on the 16 px front texture (3 x 3 drawers per half): columns from the left, rows from the top. */
    private static final int[] CENTRES = {3, 8, 13};
    private static final int[] LABEL_ROW = {2, 7, 12};
    private static final double MAX_DISTANCE_SQ = 24 * 24;

    public SeedVaultRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(SeedVaultBlockEntity be, float partialTick, PoseStack ms, MultiBufferSource buffer, int light, int overlay) {
        var labels = be.labels();
        var mc = Minecraft.getInstance();
        if (labels.isEmpty() || mc.level == null || mc.player == null
                || mc.player.distanceToSqr(be.getBlockPos().getCenter()) > MAX_DISTANCE_SQ) {
            return;
        }
        var plants = mc.level.registryAccess().registryOrThrow(CultivarRegistries.PLANT);
        Direction facing = be.getBlockState().getValue(SeedVaultBlock.FACING);
        ms.pushPose();
        ms.translate(0.5, 0, 0.5);
        ms.mulPose(Axis.YP.rotationDegrees(-facing.toYRot())); // the front now faces +z
        for (int i = 0; i < labels.size() && i < SeedVaultBlockEntity.LABELS; i++) {
            var holder = plants.getHolder(labels.get(i)).orElse(null);
            if (holder == null) {
                continue;
            }
            ItemStack icon = CultivarSeedItem.of(Genome.base(holder));
            int half = i / 9, cell = i % 9; // half 0 = upper
            // The front texture is squeezed onto 15 px of height: the lower body sits on a 1 px plinth, the upper one
            // under a 1 px cornice. Label plates are centred at texel (CENTRES[col], LABEL_ROW[row]).
            double v = LABEL_ROW[cell / 3] * 15 / 16.0;
            double y = half == 0 ? 1 + (15 - v) / 16.0 : (16 - v) / 16.0;
            double x = (CENTRES[cell % 3] - 8) / 16.0; // seen from the front, texel u runs left to right = -x to +x
            ms.pushPose();
            ms.translate(x, y, 0.5 + 0.003);
            ms.scale(0.2f, 0.2f, 0.01f);
            mc.getItemRenderer().renderStatic(icon, ItemDisplayContext.GUI, light, OverlayTexture.NO_OVERLAY, ms, buffer,
                    be.getLevel(), (int) be.getBlockPos().asLong() + i);
            ms.popPose();
        }
        ms.popPose();
    }

    @Override
    public AABB getRenderBoundingBox(SeedVaultBlockEntity be) {
        return new AABB(be.getBlockPos()).expandTowards(0, 1, 0);
    }
}
