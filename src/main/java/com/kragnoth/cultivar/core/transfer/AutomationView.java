package com.kragnoth.cultivar.core.transfer;

import net.neoforged.neoforge.transfer.DelegatingResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

import java.util.function.IntPredicate;

/** What pipes see of a {@link SlotInventory}: every slot, but only some take items and only some give them. */
public final class AutomationView extends DelegatingResourceHandler<ItemResource> {
    private final IntPredicate canInsert;
    private final IntPredicate canExtract;

    public AutomationView(SlotInventory inventory, IntPredicate canInsert, IntPredicate canExtract) {
        super(inventory);
        this.canInsert = canInsert;
        this.canExtract = canExtract;
    }

    @Override
    public boolean isValid(int slot, ItemResource resource) {
        return canInsert.test(slot) && super.isValid(slot, resource);
    }

    @Override
    public int insert(int slot, ItemResource resource, int amount, TransactionContext tx) {
        return canInsert.test(slot) ? super.insert(slot, resource, amount, tx) : 0;
    }

    @Override
    public int extract(int slot, ItemResource resource, int amount, TransactionContext tx) {
        return canExtract.test(slot) ? super.extract(slot, resource, amount, tx) : 0;
    }
}
