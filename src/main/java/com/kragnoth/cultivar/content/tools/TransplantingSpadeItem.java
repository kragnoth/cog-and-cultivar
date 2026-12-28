package com.kragnoth.cultivar.content.tools;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.content.crop.CropInfo;
import com.kragnoth.cultivar.content.crop.plant.PlantCore;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.field.FieldCropBlock;
import com.kragnoth.cultivar.content.field.FieldPlanting;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.RegistryFixedCodec;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Lifts a living plant (genome + growth stage) from a trellis and sets it down on an empty one. A lucky weed comes up
 * first, leaving its crop unharmed; given a trellis of its own it grows again after every picking.
 */
public class TransplantingSpadeItem extends Item {
    public record Held(Genome genome, int stage, boolean assayed, boolean seen, int forced) {
        public static final Codec<Held> CODEC = RecordCodecBuilder.create(i -> i.group(
                Genome.CODEC.fieldOf("genome").forGetter(Held::genome),
                Codec.INT.fieldOf("stage").forGetter(Held::stage),
                Codec.BOOL.optionalFieldOf("assayed", false).forGetter(Held::assayed),
                Codec.BOOL.optionalFieldOf("seen", false).forGetter(Held::seen),
                Codec.INT.optionalFieldOf("forced", 0).forGetter(Held::forced)
        ).apply(i, Held::new));
        public static final StreamCodec<RegistryFriendlyByteBuf, Held> STREAM_CODEC = StreamCodec.composite(
                Genome.STREAM_CODEC, Held::genome, ByteBufCodecs.VAR_INT, Held::stage, ByteBufCodecs.BOOL, Held::assayed,
                ByteBufCodecs.BOOL, Held::seen, ByteBufCodecs.VAR_INT, Held::forced, Held::new);
    }

    public record HeldWeed(Holder<Weed> weed, int stage) {
        public static final Codec<HeldWeed> CODEC = RecordCodecBuilder.create(i -> i.group(
                RegistryFixedCodec.create(CultivarRegistries.WEED).fieldOf("weed").forGetter(HeldWeed::weed),
                Codec.INT.fieldOf("stage").forGetter(HeldWeed::stage)
        ).apply(i, HeldWeed::new));
        public static final StreamCodec<RegistryFriendlyByteBuf, HeldWeed> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.holderRegistry(CultivarRegistries.WEED), HeldWeed::weed, ByteBufCodecs.VAR_INT, HeldWeed::stage, HeldWeed::new);
    }

    public TransplantingSpadeItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        InteractionResult weed = useOnWeed(ctx);
        if (weed != InteractionResult.PASS) {
            return weed;
        }
        InteractionResult field = useOnField(ctx);
        if (field != InteractionResult.PASS) {
            return field;
        }
        if (!(CropBlockEntity.resolve(level, ctx.getClickedPos()).orElse(null) instanceof CropBlockEntity crop)
                || ctx.getLevel().getBlockState(ctx.getClickedPos()).getValue(TrellisBlock.CROSS)) {
            return InteractionResult.PASS;
        }
        ItemStack stack = ctx.getItemInHand();
        Held held = stack.get(ToolsModule.SPADE_PLANT.get());
        if (held == null && crop.hasPlant()) {
            if (!level.isClientSide()) {
                crop.uproot().ifPresent(u -> stack.set(ToolsModule.SPADE_PLANT.get(), new Held(u.genome(), u.stage(), u.assayed(), u.seen(), u.forced())));
                level.playSound(null, ctx.getClickedPos(), SoundEvents.ROOTED_DIRT_BREAK, SoundSource.BLOCKS, 1f, 1f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (held != null && !crop.hasPlant()) {
            if (!level.isClientSide() && crop.plant(held.genome(), held.stage())) {
                crop.setAssayed(held.assayed());
                crop.plant().setSeen(held.seen());
                crop.plant().setForced(held.forced());
                stack.remove(ToolsModule.SPADE_PLANT.get());
                if (ctx.getPlayer() != null) {
                    stack.hurtAndBreak(1, ctx.getPlayer(), net.minecraft.world.entity.LivingEntity.getSlotForHand(ctx.getHand()));
                }
                level.playSound(null, ctx.getClickedPos(), SoundEvents.ROOTED_DIRT_PLACE, SoundSource.BLOCKS, 1f, 1f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return InteractionResult.PASS;
    }

    /** Lifts a weed off whatever it grows beside, or sets the held one down on an empty trellis. */
    private InteractionResult useOnWeed(UseOnContext ctx) {
        Level level = ctx.getLevel();
        ItemStack stack = ctx.getItemInHand();
        HeldWeed held = stack.get(ToolsModule.SPADE_WEED.get());
        PlantCore plant = WeedbaneItem.plantAt(level, ctx.getClickedPos()).orElse(null);
        if (held == null && plant != null && plant.weed() != null && !stack.has(ToolsModule.SPADE_PLANT.get())) {
            if (!level.isClientSide()) {
                stack.set(ToolsModule.SPADE_WEED.get(), new HeldWeed(plant.weed(), plant.weedStage()));
                plant.setWeed(null, 0);
                level.playSound(null, ctx.getClickedPos(), SoundEvents.ROOTED_DIRT_BREAK, SoundSource.BLOCKS, 1f, 1.2f);
            }
            return InteractionResult.SUCCESS;
        }
        if (held == null) {
            return InteractionResult.PASS;
        }
        if (plant == null || plant.hasPlant() || plant.weed() != null || !(level.getBlockState(ctx.getClickedPos()).getBlock() instanceof TrellisBlock)
                || level.getBlockState(ctx.getClickedPos()).getValue(TrellisBlock.CROSS)) {
            return InteractionResult.CONSUME; // hands full
        }
        if (!level.isClientSide()) {
            plant.setWeed(held.weed(), held.stage());
            stack.remove(ToolsModule.SPADE_WEED.get());
            if (ctx.getPlayer() != null) {
                stack.hurtAndBreak(1, ctx.getPlayer(), net.minecraft.world.entity.LivingEntity.getSlotForHand(ctx.getHand()));
            }
            level.playSound(null, ctx.getClickedPos(), SoundEvents.ROOTED_DIRT_PLACE, SoundSource.BLOCKS, 1f, 1.2f);
        }
        return InteractionResult.SUCCESS;
    }

    /** Lifts a field crop (the block goes; the soil stays), or sets the held plant down on bare soil. */
    private InteractionResult useOnField(UseOnContext ctx) {
        Level level = ctx.getLevel();
        ItemStack stack = ctx.getItemInHand();
        Held held = stack.get(ToolsModule.SPADE_PLANT.get());
        var field = FieldCropBlock.baseEntity(level, ctx.getClickedPos())
                .filter(f -> level.getBlockState(ctx.getClickedPos()).getBlock() instanceof FieldCropBlock);
        if (held == null && field.isPresent() && field.get().plant().hasPlant()) {
            if (!level.isClientSide()) {
                var f = field.get();
                f.plant().uproot().ifPresent(u -> stack.set(ToolsModule.SPADE_PLANT.get(), new Held(u.genome(), u.stage(), u.assayed(), u.seen(), u.forced())));
                level.removeBlock(f.getBlockPos(), false);
                level.playSound(null, f.getBlockPos(), SoundEvents.ROOTED_DIRT_BREAK, SoundSource.BLOCKS, 1f, 1f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (held != null && ctx.getClickedFace() == net.minecraft.core.Direction.UP) {
            var result = FieldPlanting.plant(level, ctx.getClickedPos(), held.genome(), held.stage(), held.assayed(), held.seen(), ctx.getPlayer());
            if (result == FieldPlanting.Result.PLANTED && !level.isClientSide()) {
                FieldCropBlock.baseEntity(level, ctx.getClickedPos().above()).ifPresent(f -> f.plant().setForced(held.forced()));
                stack.remove(ToolsModule.SPADE_PLANT.get());
                if (ctx.getPlayer() != null) {
                    stack.hurtAndBreak(1, ctx.getPlayer(), net.minecraft.world.entity.LivingEntity.getSlotForHand(ctx.getHand()));
                }
            }
            return result == FieldPlanting.Result.PASS ? InteractionResult.PASS : InteractionResult.sidedSuccess(level.isClientSide());
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        HeldWeed weed = stack.get(ToolsModule.SPADE_WEED.get());
        if (weed != null) {
            tooltip.add(Component.translatable("item.cultivar.transplanting_spade.holding", CropInfo.weedName(weed.weed()))
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        Held held = stack.get(ToolsModule.SPADE_PLANT.get());
        if (held != null) {
            tooltip.add(Component.translatable("item.cultivar.transplanting_spade.holding", CultivarSeedItem.plantName(held.genome()))
                    .withStyle(ChatFormatting.GREEN));
        }
    }
}
