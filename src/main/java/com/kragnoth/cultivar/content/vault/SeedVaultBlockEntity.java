package com.kragnoth.cultivar.content.vault;

import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.CultivarRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The Seed Vault's lower half holds everything ({@link VaultStorage}). Clients never get the contents through the
 * block: its update tag carries only a summary (totals and the {@link #LABELS} most-stocked species, for the drawer
 * labels on its front). Open screens get pages of data through {@link VaultMenu}'s payloads instead.
 */
public class SeedVaultBlockEntity extends BlockEntity implements com.kragnoth.slagworks.api.equipment.goggles.IHaveGoggleInformation {
    /** Drawer labels on the front: 3 x 3 per half. */
    public static final int LABELS = 18;

    public final VaultStorage storage = new VaultStorage(this::onStorageChanged);

    /** Client copy of the summary (the server reads {@link #storage}). */
    private final List<ResourceKey<Plant>> labels = new ArrayList<>();
    private long clientTotal;
    private int clientSpecies;
    private boolean syncQueued;
    /** Game time of the last hand insert, for "click again to put in everything". */
    long lastInsert = Long.MIN_VALUE;
    /** Cleared when a creative player breaks an empty vault, or once it has dropped. */
    boolean dropSelf = true;

    private final VaultHandler.Pending pending = new VaultHandler.Pending(storage);
    /** Automation, and what storage buses (AE2, Tarbound) list: every kind of seed. */
    public final ResourceHandler<ItemResource> automation = new VaultHandler(storage, pending, null);
    /**
     * The lower half's marked sides (seen from the front): left, a "?" plaque, gives unassayed seeds only (for Assayer
     * lines); right, a "!" plaque, gives assayed seeds only, best first (for Planter Beds). Inserts work as on any side.
     */
    public final ResourceHandler<ItemResource> unassayedOnly = new VaultHandler(storage, pending, false);
    public final ResourceHandler<ItemResource> assayedOnly = new VaultHandler(storage, pending, true);

    public SeedVaultBlockEntity(BlockPos pos, BlockState state) {
        super(VaultModule.VAULT_BE.get(), pos, state);
    }

    private void onStorageChanged() {
        setChanged();
        syncQueued = true;
    }

    /** Server: at most one summary update per tick, however many seeds moved. */
    void serverTick() {
        if (level != null && level.getGameTime() % 20 == 0) {
            storage.reorder(); // let piles that grew or shrank settle into rank order, once a second at most
        }
        if (syncQueued && level != null) {
            syncQueued = false;
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    // ---------------------------------------------------------------- hands

    /** Takes a full stack (or one) of {@code species}' best seed. */
    public ItemStack takeBest(ResourceKey<Plant> species, boolean one) {
        VaultStorage.Key best = storage.best(species);
        return best == null ? ItemStack.EMPTY : storage.extract(best, one ? 1 : 64, false);
    }

    /** The best seed of the most-stocked species: what sneak + empty hand takes. */
    public ItemStack takeTopBest(boolean one) {
        var list = storage.species();
        return list.isEmpty() ? ItemStack.EMPTY : takeBest(list.getFirst().species(), one);
    }

    /**
     * The block was removed: drop one Seed Vault item that keeps the seeds (filed in {@link VaultStash}, the item holding
     * only an id and a summary), whatever removed it (a player, an explosion). Never spills loose seeds.
     */
    void dropSelf() {
        if (!(level instanceof ServerLevel server) || !dropSelf) {
            return;
        }
        dropSelf = false;
        ItemStack item = new ItemStack(VaultModule.VAULT_ITEM.get());
        if (!storage.isEmpty()) {
            long total = storage.total();
            int species = storage.species().size();
            java.util.UUID id = VaultStash.get(server.getServer()).put(storage.saveRaw(server.registryAccess()));
            item.set(VaultModule.CONTENTS.get(), new VaultStash.Contents(id, total, species));
            storage.clear();
        }
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), item);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        dropSelf(); // the vault drops itself, seeds kept inside; the loot table is empty
    }

    /** Comparator: how much of the genome cap is used. */
    public int comparatorSignal() {
        return storage.isEmpty() ? 0 : 1 + (int) (14L * storage.distinct() / Math.max(1, VaultStorage.maxGenomes()));
    }

    // ---------------------------------------------------------------- client summary

    public List<ResourceKey<Plant>> labels() {
        return labels;
    }

    public long clientTotal() {
        return clientTotal;
    }

    public int clientSpecies() {
        return clientSpecies;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        var species = storage.species();
        ListTag top = new ListTag();
        species.stream().limit(LABELS).forEach(s -> top.add(StringTag.valueOf(s.species().identifier().toString())));
        tag.put("Labels", top);
        tag.putLong("Total", storage.total());
        tag.putInt("Species", species.size());
        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void handleUpdateTag(ValueInput tag) {
        readSummary(tag);
    }

    @Override
    public void onDataPacket(net.minecraft.network.Connection net, ValueInput tag) {
        readSummary(tag);
    }

    private void readSummary(ValueInput tag) {
        labels.clear();
        for (Identifier id : tag.listOrEmpty("Labels", Identifier.CODEC)) {
            labels.add(ResourceKey.create(CultivarRegistries.PLANT, id));
        }
        clientTotal = tag.getLongOr("Total", 0L);
        clientSpecies = tag.getIntOr("Species", 0);
    }

    // ---------------------------------------------------------------- persistence

    @Override
    protected void saveAdditional(ValueOutput tag) {
        super.saveAdditional(tag);
        storage.save(tag.list("Seeds", VaultStorage.Saved.CODEC));
    }

    @Override
    protected void loadAdditional(ValueInput tag) {
        super.loadAdditional(tag);
        tag.list("Seeds", VaultStorage.Saved.CODEC).ifPresent(storage::load); // absent in the client summary
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(Component.literal("    ").append(Component.translatable("block.cultivar.seed_vault").withStyle(ChatFormatting.GOLD)));
        tooltip.add(Component.literal("    ").append(Component.translatable("cultivar.vault.summary",
                String.format("%,d", clientTotal), clientSpecies).withStyle(ChatFormatting.GRAY)));
        return true;
    }
}
