package com.kragnoth.cultivar.content.tools;

import java.util.Optional;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.plant.PlantCore;
import com.kragnoth.cultivar.content.field.FieldCropBlock;
import com.kragnoth.cultivar.content.field.FieldCropBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/** Dusts the 3x3 of crops and trellises around the click: no new weed takes root there. Weeds already growing stay. */
public class WeedbaneItem extends Item {
    public WeedbaneItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        Optional<PlantCore> clicked = plantAt(level, ctx.getClickedPos());
        if (clicked.isEmpty()) {
            return InteractionResult.PASS;
        }
        int dusted = 0;
        for (BlockPos p : BlockPos.betweenClosed(ctx.getClickedPos().offset(-1, 0, -1), ctx.getClickedPos().offset(1, 0, 1))) {
            PlantCore plant = plantAt(level, p).orElse(null);
            if (plant == null || plant.isWarded()) {
                continue;
            }
            dusted++;
            if (level instanceof ServerLevel server) {
                plant.setWarded(true);
                server.sendParticles(ParticleTypes.WHITE_ASH, p.getX() + 0.5, p.getY() + 0.6, p.getZ() + 0.5, 12, 0.3, 0.2, 0.3, 0);
            }
        }
        if (dusted == 0) {
            return InteractionResult.CONSUME;
        }
        if (!level.isClientSide()) {
            ctx.getItemInHand().consume(1, ctx.getPlayer());
            level.playSound(null, ctx.getClickedPos(), SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.8f, 1.4f);
        }
        return InteractionResult.SUCCESS;
    }

    /** The plant logic of a field crop or trellis at {@code pos} (any segment). */
    public static Optional<PlantCore> plantAt(Level level, BlockPos pos) {
        if (level.getBlockState(pos).getBlock() instanceof FieldCropBlock) {
            return FieldCropBlock.baseEntity(level, pos).map(FieldCropBlockEntity::plant);
        }
        return CropBlockEntity.resolve(level, pos).map(CropBlockEntity::plant);
    }
}
