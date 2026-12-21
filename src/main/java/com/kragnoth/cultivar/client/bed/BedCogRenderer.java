package com.kragnoth.cultivar.client.bed;

import com.kragnoth.slagworks.AllPartialModels;
import com.kragnoth.slagworks.content.kinetics.base.KineticBlockEntity;
import com.kragnoth.slagworks.content.kinetics.base.KineticBlockEntityRenderer;
import com.kragnoth.slagworks.content.kinetics.base.KineticRenderState;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;

/**
 * Planter and Trial Beds: a Create cogwheel spinning in the crafter-style window of the bed's body (vertical axis, so
 * it meshes with neighbouring beds and cogwheels), and the half-shaft below. Same look as the Assayer's.
 */
public class BedCogRenderer<T extends KineticBlockEntity> extends KineticBlockEntityRenderer<T> {
    public BedCogRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected void extractModel(T be, KineticRenderState state) {
        state.renderBlockModel = false;
        state.orientedPart = AllPartialModels.SHAFTLESS_COGWHEEL.get(Direction.Axis.Y);
        state.partial = AllPartialModels.SHAFT_HALF.get();
        state.partialFacing = Direction.DOWN;
    }
}
