package com.kragnoth.cultivar.client;

import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.Direction;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** Quads a block model adds to its own: never culled by neighbours, no ambient occlusion. */
public record ExtraQuads(List<BakedQuad> quads, Material.Baked particleMaterial) implements BlockStateModelPart {
    @Override
    public List<BakedQuad> getQuads(@Nullable Direction side) {
        return side == null ? quads : List.of();
    }

    @Override
    public boolean useAmbientOcclusion() {
        return false;
    }

    @Override
    @BakedQuad.MaterialFlags
    public int materialFlags() {
        int flags = 0;
        for (BakedQuad q : quads) {
            flags |= q.materialInfo().flags();
        }
        return flags;
    }
}
