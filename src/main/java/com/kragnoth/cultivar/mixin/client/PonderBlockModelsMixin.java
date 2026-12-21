package com.kragnoth.cultivar.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import java.util.List;
import net.createmod.catnip.impl.client.render.TransformingVertexConsumer;
import net.createmod.catnip.impl.neoforge.render.BakedModelBuffererImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Catnip 1.0.52+mc26.1.2 builds Ponder's blocks without telling their models where they are, and without block tints:
 * crops on trellises and bed soil (read from the block entity) are missing in scenes, and grass is grey. This passes
 * the level and position on, and applies the tints. Optional ({@code require = 0}); drop it once Catnip does both.
 */
@Mixin(value = BakedModelBuffererImpl.class, remap = false)
abstract class PonderBlockModelsMixin {
    private static final String BUFFER_BLOCKS = "bufferBlocks(Ljava/util/Iterator;Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/PoseStack;ZLnet/createmod/catnip/api/client/render/model/ShadeSeparatedBufferSource;)V";

    @WrapOperation(method = BUFFER_BLOCKS, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;collectParts(Lnet/minecraft/util/RandomSource;Ljava/util/List;)V"))
    private static void cultivar$placeModel(BlockStateModel model, RandomSource random, List<BlockStateModelPart> parts,
            Operation<Void> original, @Local(argsOnly = true) BlockAndTintGetter level, @Local BlockPos pos, @Local BlockState state) {
        model.collectParts(level, pos, state, random, parts);
    }

    @WrapOperation(method = BUFFER_BLOCKS, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/createmod/catnip/impl/client/render/TransformingVertexConsumer;putBakedQuad(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"))
    private static void cultivar$tintQuad(TransformingVertexConsumer out, PoseStack.Pose pose, BakedQuad quad, QuadInstance instance,
            Operation<Void> original, @Local(argsOnly = true) BlockAndTintGetter level, @Local BlockPos pos, @Local BlockState state) {
        int layer = quad.materialInfo().tintIndex();
        var tint = layer < 0 ? null : Minecraft.getInstance().getBlockColors().getTintSource(state, layer);
        if (tint != null) instance.multiplyColor(0xFF000000 | tint.colorInWorld(state, level, pos));
        original.call(out, pose, quad, instance);
    }
}
