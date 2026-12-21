package com.kragnoth.cultivar.content.bed;

import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.ResourceHandler;
import com.kragnoth.cultivar.core.plot.PlotItemHandler;

import com.kragnoth.cultivar.core.plot.PlotTracker;
import java.util.ArrayList;
import java.util.List;

/**
 * Touching Planter Beds (sideways, same height) form one plot: every bed's capabilities see the whole plot's
 * seeds, fertilizer, outputs and water. Each bed still stores its own share (so breaking one only drops its own).
 * The member list is a flood fill, recomputed at most once per tick and capped at {@link #MAX_BEDS}.
 */
public final class BedNetwork {
    public static final int MAX_BEDS = 64;

    private BedNetwork() {}

    public static List<PlanterBedBlockEntity> members(PlanterBedBlockEntity origin) {
        return PlotTracker.flood(origin, PlanterBedBlockEntity.class, MAX_BEDS);
    }

    /** Item view over the whole plot: slots are each bed's automation slots, end to end. */
    public static ResourceHandler<ItemResource> items(PlanterBedBlockEntity origin) {
        return new PlotItemHandler(() -> origin.cachedNetwork().stream().map(b -> b.automation).toList());
    }

    /** Water view over the whole plot: fills every bed's tank evenly whichever index is asked; never drains. */
    public static ResourceHandler<FluidResource> fluids(PlanterBedBlockEntity origin) {
        return new ResourceHandler<>() {
            @Override
            public int size() {
                return origin.cachedNetwork().size();
            }

            @Override
            public FluidResource getResource(int tank) {
                var beds = origin.cachedNetwork();
                return tank < beds.size() ? beds.get(tank).tank.getResource(0) : FluidResource.EMPTY;
            }

            @Override
            public long getAmountAsLong(int tank) {
                var beds = origin.cachedNetwork();
                return tank < beds.size() ? beds.get(tank).tank.getFluidAmount() : 0;
            }

            @Override
            public long getCapacityAsLong(int tank, FluidResource resource) {
                return origin.tank.getCapacityAsLong(0, resource);
            }

            @Override
            public boolean isValid(int tank, FluidResource resource) {
                return origin.tank.isValid(0, resource);
            }

            @Override
            public int insert(int tank, FluidResource resource, int amount, TransactionContext tx) {
                return insert(resource, amount, tx);
            }

            /** Balanced ("water-filling"): raises the lowest tanks to a common level, so one pipe waters the plot evenly. */
            @Override
            public int insert(FluidResource resource, int remaining, TransactionContext tx) {
                if (!origin.tank.isValid(0, resource)) {
                    return 0;
                }
                List<PlanterBedBlockEntity> beds = new ArrayList<>(origin.cachedNetwork());
                beds.sort(java.util.Comparator.comparingInt(b -> b.tank.getFluidAmount()));
                int n = beds.size(), cap = PlanterBedBlockEntity.CAPACITY;
                int[] lv = new int[n];
                for (int i = 0; i < n; i++) {
                    lv[i] = beds.get(i).tank.getFluidAmount();
                }
                // Find the common level t the lowest k tanks can be raised to.
                long sum = 0;
                int k = 0;
                double t = 0;
                for (k = 1; k <= n; k++) {
                    sum += lv[k - 1];
                    t = Math.min(cap, (remaining + sum) / (double) k);
                    if (k == n || t <= lv[k]) {
                        break;
                    }
                }
                k = Math.min(k, n);
                int filled = 0;
                int target = (int) Math.floor(t);
                for (int i = 0; i < k && filled < remaining; i++) {
                    int add = Math.min(remaining - filled, Math.max(0, target - lv[i]));
                    if (add > 0) {
                        filled += beds.get(i).tank.insert(0, resource, add, tx);
                    }
                }
                // Rounding leftovers, 1 mB at a time, lowest first.
                for (int i = 0; i < n && filled < remaining; i++) {
                    filled += beds.get(i).tank.insert(0, resource, 1, tx);
                }
                return filled;
            }

            @Override
            public int extract(int tank, FluidResource resource, int amount, TransactionContext tx) {
                return 0;
            }
        };
    }
}
