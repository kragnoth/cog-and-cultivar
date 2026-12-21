package com.kragnoth.cultivar.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemUtil;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Slot-by-slot calls on an item handler, each in its own transaction, the way a pipe or funnel uses it. */
record TestItems(ResourceHandler<ItemResource> handler) {
    static @Nullable TestItems at(Level level, BlockPos pos, @Nullable Direction side) {
        var handler = level.getCapability(Capabilities.Item.BLOCK, pos, side);
        return handler == null ? null : new TestItems(handler);
    }

    int getSlots() {
        return handler.size();
    }

    ItemStack getStackInSlot(int slot) {
        return ItemUtil.getStack(handler, slot);
    }

    /** Returns what didn't fit. */
    ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return ItemUtil.insertItemReturnRemaining(handler, slot, stack, simulate, null);
    }

    ItemStack extractItem(int slot, int amount, boolean simulate) {
        ItemResource held = handler.getResource(slot);
        if (held.isEmpty()) {
            return ItemStack.EMPTY;
        }
        try (Transaction tx = Transaction.openRoot()) {
            int out = handler.extract(slot, held, amount, tx);
            if (!simulate) {
                tx.commit();
            }
            return out == 0 ? ItemStack.EMPTY : held.toStack(out);
        }
    }
}
