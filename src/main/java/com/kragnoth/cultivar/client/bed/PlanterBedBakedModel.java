package com.kragnoth.cultivar.client.bed;

import com.kragnoth.cultivar.client.ExtraQuads;
import com.kragnoth.cultivar.content.bed.PlanterBedBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.DelegateBlockStateModel;
import net.neoforged.neoforge.client.model.quad.MutableQuad;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws the bed's soil: the soil block's own top face (so the active resource pack supplies it), lowered 2px to sit
 * inside the casing rim. Baked into the chunk mesh; no block entity renderer.
 */
public class PlanterBedBakedModel extends DelegateBlockStateModel {
    private static final float DROP = 2f / 16f;

    private final Map<BlockState, List<BakedQuad>> cache = new ConcurrentHashMap<>();

    public PlanterBedBakedModel(BlockStateModel original) {
        super(original);
    }

    /** Reads the bed, so it gives no geometry key (the default) and is asked again for every block. */
    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockStateModelPart> parts) {
        super.collectParts(level, pos, state, random, parts);
        if (level.getBlockEntity(pos) instanceof PlanterBedBlockEntity bed && bed.soil() != null) {
            parts.add(new ExtraQuads(cache.computeIfAbsent(bed.soil(), PlanterBedBakedModel::soilTop), particleMaterial(level, pos, state)));
        }
    }

    @SuppressWarnings("deprecation") // the soil isn't in the world here
    private static List<BakedQuad> soilTop(BlockState soil) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(soil).collectParts(RandomSource.create(42L), parts);
        List<BakedQuad> out = new ArrayList<>();
        for (BlockStateModelPart part : parts) {
            for (BakedQuad q : part.getQuads(Direction.UP)) {
                MutableQuad lowered = new MutableQuad().setFrom(q);
                for (int i = 0; i < BakedQuad.VERTEX_COUNT; i++) {
                    lowered.setY(i, q.position(i).y() - DROP);
                }
                out.add(lowered.toBakedQuad());
            }
        }
        return List.copyOf(out);
    }
}
