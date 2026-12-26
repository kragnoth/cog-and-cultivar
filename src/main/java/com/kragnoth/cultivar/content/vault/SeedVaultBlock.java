package com.kragnoth.cultivar.content.vault;

import org.jspecify.annotations.Nullable;

import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Seed Vault: a two-block-tall seed merchant's cabinet, placed from one item like a door. The lower half holds the
 * {@link SeedVaultBlockEntity}; the upper half forwards every interaction to it.
 *
 * <p>Hands: right-click with seeds puts them in (click again quickly to put in every seed you carry); right-click with
 * an empty hand opens the vault; sneak + right-click with an empty hand takes the best stack of the most-stocked
 * species (the machine rule: outputs come out).
 */
public class SeedVaultBlock extends BaseEntityBlock {
    public static final MapCodec<SeedVaultBlock> CODEC = simpleCodec(SeedVaultBlock::new);
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<net.minecraft.core.Direction> FACING = HorizontalDirectionalBlock.FACING;
    /** Ticks after a hand insert during which another click puts in every seed you carry. */
    private static final int DOUBLE_CLICK = 10;

    public SeedVaultBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(HALF, DoubleBlockHalf.LOWER).setValue(FACING, Direction.NORTH));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HALF, FACING);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    // ---------------------------------------------------------------- two halves

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Level level = context.getLevel();
        if (pos.getY() >= level.getMaxY() || !level.getBlockState(pos.above()).canBeReplaced(context)) {
            return null;
        }
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
        VaultStash.Contents contents = stack.get(VaultModule.CONTENTS.get());
        if (contents != null && level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof SeedVaultBlockEntity vault) {
            java.util.List<net.minecraft.nbt.Tag> seeds = VaultStash.get(server.getServer()).take(contents.id());
            if (seeds != null) { // null: a creative copy whose seeds were already placed elsewhere
                vault.storage.loadRaw(seeds, level.registryAccess());
            }
        }
    }

    @Override
    protected BlockState updateShape(BlockState state, net.minecraft.world.level.LevelReader level, net.minecraft.world.level.ScheduledTickAccess tickAccess, BlockPos pos, Direction dir, BlockPos neighborPos, BlockState neighbor, net.minecraft.util.RandomSource random) {
        DoubleBlockHalf half = state.getValue(HALF);
        boolean towardOther = dir == (half == DoubleBlockHalf.LOWER ? Direction.UP : Direction.DOWN);
        if (towardOther && !(neighbor.is(this) && neighbor.getValue(HALF) != half)) {
            return Blocks.AIR.defaultBlockState(); // the other half is gone
        }
        return super.updateShape(state, level, tickAccess, pos, dir, neighborPos, neighbor, random);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        if (state.getValue(HALF) == DoubleBlockHalf.LOWER) {
            return true;
        }
        BlockState below = level.getBlockState(pos.below());
        return below.is(this) && below.getValue(HALF) == DoubleBlockHalf.LOWER;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        // Creative, like a shulker box: an empty vault drops nothing, a full one still drops itself with its seeds.
        if (!level.isClientSide() && player.isCreative()) {
            SeedVaultBlockEntity vault = vault(level, pos, state);
            if (vault != null && vault.storage.isEmpty()) {
                vault.dropSelf = false;
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** The marked face: the lower half's left side, seen from the front. Pulls only unassayed seeds. */
    public static boolean isUnassayedFace(BlockState state, @Nullable Direction side) {
        return side != null && state.getValue(HALF) == DoubleBlockHalf.LOWER && side == state.getValue(FACING).getClockWise();
    }

    /** The other marked face: the lower half's right side, seen from the front. Pulls only assayed seeds, best first. */
    public static boolean isAssayedFace(BlockState state, @Nullable Direction side) {
        return side != null && state.getValue(HALF) == DoubleBlockHalf.LOWER && side == state.getValue(FACING).getCounterClockWise();
    }

    public static BlockPos lower(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
    }

    public static @Nullable SeedVaultBlockEntity vault(BlockGetter level, BlockPos pos, BlockState state) {
        return level.getBlockEntity(lower(pos, state)) instanceof SeedVaultBlockEntity v ? v : null;
    }

    // ---------------------------------------------------------------- block entity

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new SeedVaultBlockEntity(pos, state) : null;
    }

    @Override
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, VaultModule.VAULT_BE.get(), (l, p, s, be) -> be.serverTick());
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, net.minecraft.core.Direction direction) {
        SeedVaultBlockEntity v = vault(level, pos, state);
        return v == null ? 0 : v.comparatorSignal();
    }

    // ---------------------------------------------------------------- hands

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof CultivarSeedItem)) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        SeedVaultBlockEntity vault = vault(level, pos, state);
        if (vault == null) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        if (!level.isClientSide()) {
            int before = stack.getCount();
            player.setItemInHand(hand, vault.storage.insert(stack, false));
            boolean all = level.getGameTime() - vault.lastInsert <= DOUBLE_CLICK;
            if (all) { // second click: every Cultivar seed in the inventory
                var inv = player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack s = inv.getItem(i);
                    if (s.getItem() instanceof CultivarSeedItem) {
                        inv.setItem(i, vault.storage.insert(s, false));
                    }
                }
            }
            vault.lastInsert = level.getGameTime();
            if (all || player.getItemInHand(hand).getCount() != before) {
                level.playSound(null, pos, SoundEvents.ITEM_FRAME_ADD_ITEM, SoundSource.BLOCKS, 0.6f, all ? 1.0f : 1.2f);
            } else {
                player.sendOverlayMessage(Component.translatable("cultivar.vault.full"));
            }
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        SeedVaultBlockEntity vault = vault(level, pos, state);
        if (vault == null) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player.isShiftKeyDown()) {
            ItemStack out = vault.takeTopBest(false);
            if (!out.isEmpty()) {
                player.getInventory().placeItemBackInInventory(out);
                level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.4f, 1f);
            }
            return InteractionResult.SUCCESS;
        }
        BlockPos lower = lower(pos, state);
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new VaultMenu(id, inv, lower),
                Component.translatable("block.cultivar.seed_vault")), buf -> buf.writeBlockPos(lower));
        level.playSound(null, pos, SoundEvents.CHISELED_BOOKSHELF_PICKUP, SoundSource.BLOCKS, 0.6f, 1f);
        return InteractionResult.SUCCESS;
    }
}
