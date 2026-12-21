package com.kragnoth.cultivar.content.vault;

import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Automation's view of a vault: one slot per kind of seed with its real count, in {@link VaultStorage#ranked} order
 * (species most-stocked first, each species best seed first), plus a last slot that only accepts. So a pipe pulling the
 * first slot, or a funnel filtered to a species, gets the best seed, the same one a right-click in the screen gives.
 * Every slot takes inserts.
 *
 * <p>Moves inside a transaction are kept as pending amounts, and reach the storage when the outermost transaction
 * commits: slots stay put while a pipe is trying things out, and a simulated move never re-ranks the vault.
 */
final class VaultHandler implements ResourceHandler<ItemResource> {
    /** Shared by a vault's handlers, so its sides can't promise the same seeds twice in one transaction. */
    static final class Pending extends SnapshotJournal<Map<VaultStorage.Key, Long>> {
        private final VaultStorage storage;
        private Map<VaultStorage.Key, Long> moved = new HashMap<>();

        Pending(VaultStorage storage) {
            this.storage = storage;
        }

        long count(VaultStorage.Key key) {
            return storage.count(key) + (moved.isEmpty() ? 0 : moved.getOrDefault(key, 0L));
        }

        boolean accepts(VaultStorage.Key key) {
            if (storage.count(key) > 0 || moved.containsKey(key)) {
                return true;
            }
            long fresh = moved.isEmpty() ? 0 : moved.keySet().stream().filter(k -> storage.count(k) == 0).count();
            return storage.distinct() + fresh < VaultStorage.maxGenomes();
        }

        void move(VaultStorage.Key key, long amount, TransactionContext tx) {
            updateSnapshots(tx);
            moved.merge(key, amount, Long::sum);
        }

        @Override
        protected Map<VaultStorage.Key, Long> createSnapshot() {
            return new HashMap<>(moved);
        }

        @Override
        protected void revertToSnapshot(Map<VaultStorage.Key, Long> snapshot) {
            moved = snapshot;
        }

        @Override
        protected void onRootCommit(Map<VaultStorage.Key, Long> original) {
            Map<VaultStorage.Key, Long> done = moved;
            moved = new HashMap<>();
            storage.apply(done);
        }
    }

    private final VaultStorage storage;
    private final Pending pending;
    /** Null: every seed; else only assayed or only unassayed ones. Inserts work the same on all three. */
    private final @Nullable Boolean assayed;
    private List<VaultStorage.Key> source = List.of();
    private List<VaultStorage.Key> filtered = List.of();

    VaultHandler(VaultStorage storage, Pending pending, @Nullable Boolean assayed) {
        this.storage = storage;
        this.pending = pending;
        this.assayed = assayed;
    }

    private List<VaultStorage.Key> keys() {
        List<VaultStorage.Key> ranked = storage.ranked();
        if (assayed == null) {
            return ranked;
        }
        if (ranked != source) {
            source = ranked;
            filtered = ranked.stream().filter(k -> k.assayed() == assayed).toList();
        }
        return filtered;
    }

    private VaultStorage.@Nullable Key key(int slot) {
        var list = keys();
        return slot >= 0 && slot < list.size() ? list.get(slot) : null;
    }

    @Override
    public int size() {
        return keys().size() + 1;
    }

    @Override
    public ItemResource getResource(int slot) {
        VaultStorage.Key k = key(slot);
        return k == null || pending.count(k) <= 0 ? ItemResource.EMPTY : ItemResource.of(k.stack(1));
    }

    @Override
    public long getAmountAsLong(int slot) {
        VaultStorage.Key k = key(slot);
        return k == null ? 0 : pending.count(k);
    }

    @Override
    public long getCapacityAsLong(int slot, ItemResource resource) {
        return resource.isEmpty() || isValid(slot, resource) ? Long.MAX_VALUE : 0;
    }

    @Override
    public boolean isValid(int slot, ItemResource resource) {
        return VaultStorage.keyOf(resource.toStack(1)) != null;
    }

    @Override
    public int insert(int slot, ItemResource resource, int amount, TransactionContext tx) {
        VaultStorage.Key k = amount <= 0 ? null : VaultStorage.keyOf(resource.toStack(1));
        if (k == null || !pending.accepts(k)) {
            return 0;
        }
        pending.move(k, amount, tx);
        return amount;
    }

    @Override
    public int extract(int slot, ItemResource resource, int amount, TransactionContext tx) {
        VaultStorage.Key k = key(slot);
        if (k == null || amount <= 0 || !k.equals(VaultStorage.keyOf(resource.toStack(1)))) {
            return 0;
        }
        int out = (int) Math.min(amount, pending.count(k));
        if (out <= 0) {
            return 0;
        }
        pending.move(k, -out, tx);
        return out;
    }
}
