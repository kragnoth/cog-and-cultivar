package com.kragnoth.cultivar.content.vault;

import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.CultivarRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The Seed Vault's lower half holds everything ({@link VaultStorage}). Clients never get the contents through the
 * block: its update tag carries only a summary (totals and the {@link #LABELS} most-stocked species, for the drawer
 * labels on its front). Open screens get pages of data through {@link VaultMenu}'s payloads instead.
 */
public class SeedVaultBlockEntity extends BlockEntity implements com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation {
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

    /**
     * Automation, and what storage buses (AE2, Tarbound) list: one slot per kind of seed with its real count, in
     * {@link VaultStorage#ranked} order (species most-stocked first, each species best seed first), plus a last slot
     * that only accepts. So a pipe pulling the first slot, or a funnel filtered to a species, gets the best seed, the
     * same one a right-click in the screen gives. Every slot takes inserts.
     */
    public final IItemHandler automation = new IItemHandler() {
        private @Nullable VaultStorage.Key key(int slot) {
            var list = storage.ranked();
            return slot >= 0 && slot < list.size() ? list.get(slot) : null;
        }

        @Override
        public int getSlots() {
            return storage.ranked().size() + 1;
        }

        @Override
        public @NotNull ItemStack getStackInSlot(int slot) {
            VaultStorage.Key k = key(slot);
            long n = k == null ? 0 : storage.count(k);
            return n <= 0 ? ItemStack.EMPTY : k.stack((int) Math.min(Integer.MAX_VALUE, n));
        }

        @Override
        public @NotNull ItemStack insertItem(int slot, @NotNull ItemStack stack, boolean simulate) {
            return storage.insert(stack, simulate);
        }

        @Override
        public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
            VaultStorage.Key k = key(slot);
            return k == null ? ItemStack.EMPTY : storage.extract(k, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            return Integer.MAX_VALUE;
        }

        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            return VaultStorage.keyOf(stack) != null;
        }
    };

    /**
     * The lower half's marked sides (seen from the front): left, a "?" plaque, gives unassayed seeds only (for Assayer
     * lines); right, a "!" plaque, gives assayed seeds only, best first (for Planter Beds). Inserts work as on any side.
     */
    public final IItemHandler unassayedOnly = new Filtered(false);
    public final IItemHandler assayedOnly = new Filtered(true);

    /** The ranked slots ({@link #automation}) narrowed to assayed or to unassayed seeds. */
    private final class Filtered implements IItemHandler {
        private final boolean assayed;
        private List<VaultStorage.Key> source = List.of();
        private List<VaultStorage.Key> keys = List.of();

        Filtered(boolean assayed) {
            this.assayed = assayed;
        }

        private List<VaultStorage.Key> keys() {
            List<VaultStorage.Key> ranked = storage.ranked();
            if (ranked != source) {
                source = ranked;
                keys = ranked.stream().filter(k -> k.assayed() == assayed).toList();
            }
            return keys;
        }

        private @Nullable VaultStorage.Key key(int slot) {
            var list = keys();
            return slot >= 0 && slot < list.size() ? list.get(slot) : null;
        }

        @Override
        public int getSlots() {
            return keys().size() + 1;
        }

        @Override
        public @NotNull ItemStack getStackInSlot(int slot) {
            VaultStorage.Key k = key(slot);
            long n = k == null ? 0 : storage.count(k);
            return n <= 0 ? ItemStack.EMPTY : k.stack((int) Math.min(Integer.MAX_VALUE, n));
        }

        @Override
        public @NotNull ItemStack insertItem(int slot, @NotNull ItemStack stack, boolean simulate) {
            return storage.insert(stack, simulate);
        }

        @Override
        public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
            VaultStorage.Key k = key(slot);
            return k == null ? ItemStack.EMPTY : storage.extract(k, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            return Integer.MAX_VALUE;
        }

        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            return VaultStorage.keyOf(stack) != null;
        }
    }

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
            java.util.UUID id = VaultStash.get(server.getServer()).put(storage.save(server.registryAccess()));
            item.set(VaultModule.CONTENTS.get(), new VaultStash.Contents(id, total, species));
            storage.clear();
        }
        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), item);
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
        species.stream().limit(LABELS).forEach(s -> top.add(StringTag.valueOf(s.species().location().toString())));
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
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        readSummary(tag);
    }

    @Override
    public void onDataPacket(net.minecraft.network.Connection net, ClientboundBlockEntityDataPacket packet, HolderLookup.Provider registries) {
        readSummary(packet.getTag());
    }

    private void readSummary(CompoundTag tag) {
        labels.clear();
        for (Tag t : tag.getList("Labels", Tag.TAG_STRING)) {
            ResourceLocation id = ResourceLocation.tryParse(t.getAsString());
            if (id != null) {
                labels.add(ResourceKey.create(CultivarRegistries.PLANT, id));
            }
        }
        clientTotal = tag.getLong("Total");
        clientSpecies = tag.getInt("Species");
    }

    // ---------------------------------------------------------------- persistence

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Seeds", storage.save(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Seeds")) {
            storage.load(tag.getList("Seeds", Tag.TAG_COMPOUND), registries);
        }
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(Component.literal("    ").append(Component.translatable("block.cultivar.seed_vault").withStyle(ChatFormatting.GOLD)));
        tooltip.add(Component.literal("    ").append(Component.translatable("cultivar.vault.summary",
                String.format("%,d", clientTotal), clientSpecies).withStyle(ChatFormatting.GRAY)));
        return true;
    }
}
