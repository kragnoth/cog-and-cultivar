package com.kragnoth.cultivar.core.transfer;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;

/**
 * A machine's item slots on NeoForge's transfer API, with stack-based calls for the machine's own logic. Those apply
 * at once: call them from ticks and clicks, never from inside someone else's transaction.
 */
public class SlotInventory extends ItemStacksResourceHandler {
    public SlotInventory(int size) {
        super(size);
    }

    /** Which items a slot takes (inserts only; {@link #setStackInSlot} doesn't ask). */
    public boolean isItemValid(int slot, ItemStack stack) {
        return true;
    }

    public int getSlotLimit(int slot) {
        return 64;
    }

    protected void onContentsChanged(int slot) {}

    public int getSlots() {
        return size();
    }

    /** The live stack: changing it in place needs a {@link #setStackInSlot} afterwards to be saved and synced. */
    public ItemStack getStackInSlot(int slot) {
        return stacks.get(slot);
    }

    public void setStackInSlot(int slot, ItemStack stack) {
        stacks.set(slot, stack);
        onContentsChanged(slot);
    }

    /** Returns what didn't fit. */
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (stack.isEmpty() || !isItemValid(slot, stack)) {
            return stack;
        }
        ItemStack held = stacks.get(slot);
        if (!held.isEmpty() && !ItemStack.isSameItemSameComponents(held, stack)) {
            return stack;
        }
        int in = Math.min(stack.getCount(), Math.min(getSlotLimit(slot), stack.getMaxStackSize()) - held.getCount());
        if (in <= 0) {
            return stack;
        }
        if (!simulate) {
            setStackInSlot(slot, stack.copyWithCount(held.getCount() + in));
        }
        return stack.copyWithCount(stack.getCount() - in);
    }

    /** Returns what came out. */
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        ItemStack held = stacks.get(slot);
        int out = Math.min(amount, held.getCount());
        if (out <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack taken = held.copyWithCount(out);
        if (!simulate) {
            setStackInSlot(slot, held.copyWithCount(held.getCount() - out));
        }
        return taken;
    }

    @Override
    public final boolean isValid(int slot, ItemResource resource) {
        return isItemValid(slot, resource.toStack(1));
    }

    @Override
    protected final int getCapacity(int slot, ItemResource resource) {
        return Math.min(getSlotLimit(slot), super.getCapacity(slot, resource));
    }

    @Override
    protected final void onContentsChanged(int slot, ItemStack previous) {
        onContentsChanged(slot);
    }
}
