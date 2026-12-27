package com.kragnoth.cultivar.client.ponder;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.belt.behaviour.DirectBeltInputBehaviour;
import com.simibubi.create.content.logistics.funnel.FunnelBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.createmod.ponder.api.client.scene.SceneBuilder;
import net.createmod.ponder.api.client.scene.Selection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;

/** The few machine instructions the scenes need; kept independent of Create's own CreateSceneBuilder. */
final class KineticScenes {
    private KineticScenes() {}

    static void setKineticSpeed(SceneBuilder scene, Selection selection, float speed) {
        scene.world().modifyBlockEntityNBT(selection, KineticBlockEntity.class, tag -> tag.putFloat("Speed", speed));
    }

    static void flapFunnel(SceneBuilder scene, BlockPos pos, boolean outward) {
        scene.world().modifyBlockEntity(pos, FunnelBlockEntity.class, be -> be.flap(!outward));
    }

    static void createItemOnBeltLike(SceneBuilder scene, BlockPos pos, Direction from, ItemStack stack) {
        scene.world().modifyBlockEntity(pos, SmartBlockEntity.class, be -> {
            DirectBeltInputBehaviour input = BlockEntityBehaviour.get(be, DirectBeltInputBehaviour.TYPE);
            if (input != null) {
                input.handleInsertion(stack, from.getOpposite(), false);
            }
        });
    }
}
