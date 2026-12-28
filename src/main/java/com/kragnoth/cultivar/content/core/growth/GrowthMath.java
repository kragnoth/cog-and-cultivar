package com.kragnoth.cultivar.content.core.growth;

import com.kragnoth.cultivar.api.influence.InfluenceEffects;
import com.kragnoth.cultivar.api.plant.Plant;

/** Growth and harvest odds (spec §2.3, §2.7). Pure functions; callers supply the random roll. */
public final class GrowthMath {
    private GrowthMath() {}

    /**
     * Chance this tick advances the plant one stage:
     * {@code soil × (base + growth × bonus × globalMultiplier) × influence}, clamped to [0, 1].
     */
    public static double growthChance(Plant plant, int growthStat, double soilModifier, double globalMultiplier,
                                      InfluenceEffects influence) {
        double chance = soilModifier * (plant.growthChance() + growthStat * plant.growthBonus() * globalMultiplier)
                * influence.growthMultiplier();
        return Math.max(0, Math.min(1, chance));
    }

    /** Product rolls per harvest: {@code floor((gain + 3) / 3)}, so gain 1→1, 3→2, 6→3, 9→4. */
    public static int harvestRolls(int gain) {
        return Math.max(1, (gain + 3) / 3);
    }
}
