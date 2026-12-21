package com.kragnoth.cultivar.core.plot;

import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

import java.util.List;
import java.util.function.Supplier;

/** One item handler over many: the members' slots end to end, so one pipe serves a whole plot or machine unit. */
public final class PlotItemHandler implements ResourceHandler<ItemResource> {
    private final Supplier<? extends List<? extends ResourceHandler<ItemResource>>> members;

    public PlotItemHandler(Supplier<? extends List<? extends ResourceHandler<ItemResource>>> members) {
        this.members = members;
    }

    private record At(ResourceHandler<ItemResource> handler, int slot) {}

    /** Null past the end: the plot can shrink while a pipe still holds an old slot count. */
    private At at(int slot) {
        for (ResourceHandler<ItemResource> h : members.get()) {
            if (slot < h.size()) {
                return new At(h, slot);
            }
            slot -= h.size();
        }
        return null;
    }

    @Override
    public int size() {
        int n = 0;
        for (ResourceHandler<ItemResource> h : members.get()) {
            n += h.size();
        }
        return n;
    }

    @Override
    public ItemResource getResource(int slot) {
        At at = at(slot);
        return at == null ? ItemResource.EMPTY : at.handler().getResource(at.slot());
    }

    @Override
    public long getAmountAsLong(int slot) {
        At at = at(slot);
        return at == null ? 0 : at.handler().getAmountAsLong(at.slot());
    }

    @Override
    public long getCapacityAsLong(int slot, ItemResource resource) {
        At at = at(slot);
        return at == null ? 0 : at.handler().getCapacityAsLong(at.slot(), resource);
    }

    @Override
    public boolean isValid(int slot, ItemResource resource) {
        At at = at(slot);
        return at != null && at.handler().isValid(at.slot(), resource);
    }

    @Override
    public int insert(int slot, ItemResource resource, int amount, TransactionContext tx) {
        At at = at(slot);
        return at == null ? 0 : at.handler().insert(at.slot(), resource, amount, tx);
    }

    @Override
    public int extract(int slot, ItemResource resource, int amount, TransactionContext tx) {
        At at = at(slot);
        return at == null ? 0 : at.handler().extract(at.slot(), resource, amount, tx);
    }
}
