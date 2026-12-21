package com.kragnoth.cultivar.core.transfer;

import net.minecraft.tags.FluidTags;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

import net.minecraft.world.level.material.Fluids;

/** One tank of water that pipes can fill but not empty; the machine itself uses {@link #consume}. */
public class WaterTank extends FluidStacksResourceHandler {
    private final Runnable onChange;

    public WaterTank(int capacity, Runnable onChange) {
        super(1, capacity);
        this.onChange = onChange;
    }

    public boolean isEmpty() {
        return getFluidAmount() == 0;
    }

    public int getFluidAmount() {
        return stacks.getFirst().getAmount();
    }

    public int space() {
        return capacity - getFluidAmount();
    }

    /** Adds plain water (a bucket) if all of it fits. */
    public boolean addWater(int amount, boolean simulate) {
        if (amount > space()) {
            return false;
        }
        if (!simulate) {
            set(0, isEmpty() ? FluidResource.of(Fluids.WATER) : getResource(0), getFluidAmount() + amount);
        }
        return true;
    }

    public void consume(int amount) {
        int left = Math.max(0, getFluidAmount() - amount);
        set(0, left == 0 ? FluidResource.EMPTY : getResource(0), left);
    }

    @Override
    public boolean isValid(int index, FluidResource resource) {
        return resource.toStack(1).is(FluidTags.WATER);
    }

    @Override
    public int extract(int index, FluidResource resource, int amount, TransactionContext tx) {
        return 0;
    }

    @Override
    protected void onContentsChanged(int index, FluidStack previous) {
        onChange.run();
    }
}
