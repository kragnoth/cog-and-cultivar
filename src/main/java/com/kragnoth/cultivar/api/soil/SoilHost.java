package com.kragnoth.cultivar.api.soil;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * A block that holds a soil for the crop above it (the Planter Bed). Crops resolve their soil through this, so a
 * bed of mud is flooded soil, a bed of sand is arid, etc. Addon containers can implement it too.
 */
public interface SoilHost {
    /** The soil block this host holds, or null if it's empty. */
    @Nullable
    BlockState hostedSoil(BlockGetter level, BlockPos pos);

    /** Whether the host currently supplies water to its soil (one humidity step wetter, like water beside soil). */
    default boolean suppliesWater(BlockGetter level, BlockPos pos) {
        return false;
    }

    /**
     * An ideal host (the Trial Bed): the crop above ignores its growth requirements and weeds, and mutation habitat
     * conditions don't apply, so crosses can be tested anywhere.
     */
    default boolean isIdeal(BlockGetter level, BlockPos pos) {
        return false;
    }

    /**
     * Scales weed spawning, growth and spread on the crop above (1 = normal, 0 = none). A tended machine bed keeps its
     * crop clean, so automation isn't a constant battle with blight.
     */
    default double weedMultiplier(BlockGetter level, BlockPos pos) {
        return 1.0;
    }

    /** The highest value a stat can climb to by breeding above this host. Values the parents already have still pass on. */
    default int maxBredStat(BlockGetter level, BlockPos pos) {
        return Integer.MAX_VALUE;
    }
}
