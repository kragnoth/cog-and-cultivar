package com.kragnoth.cultivar.content.core.condition;

import java.util.Optional;
import com.kragnoth.cultivar.api.soil.SoilLevels;
import net.minecraft.network.chat.Component;

/** Plain advice for meeting a requirement by hand, shown beside it in readouts and JEI. */
final class HowTo {
    private HowTo() {}

    static Optional<Component> humidity(SoilLevels.Humidity value, ToleranceWindow.Comparison comparison) {
        if (comparison == ToleranceWindow.Comparison.AT_MOST) {
            return hint(value == SoilLevels.Humidity.ARID ? "arid" : "dry");
        }
        return hint(switch (value) {
            case ARID -> "arid";
            case DRY -> comparison == ToleranceWindow.Comparison.EQUAL ? "dry" : "water";
            case DAMP -> "damp";
            case WET -> "wet";
            case WATERY, FLOODED -> "mud";
        });
    }

    static Optional<Component> acidity(SoilLevels.Acidity value, ToleranceWindow.Comparison comparison) {
        boolean alkaline = value.compareTo(SoilLevels.Acidity.NEUTRAL) > 0;
        if (alkaline && comparison == ToleranceWindow.Comparison.EQUAL) {
            return hint("soul"); // lime would overshoot
        }
        if (comparison == ToleranceWindow.Comparison.AT_LEAST) {
            return hint("alkaline");
        }
        return hint(value.compareTo(SoilLevels.Acidity.ACIDIC) <= 0 ? "acidic" : "mild");
    }

    static Optional<Component> nutrients(SoilLevels.Nutrients value, ToleranceWindow.Comparison comparison) {
        if (comparison == ToleranceWindow.Comparison.AT_MOST) {
            return hint("poor");
        }
        return hint(switch (value) {
            case VERY_HIGH -> "very_rich";
            case HIGH -> "rich";
            default -> "fair";
        });
    }

    static Optional<Component> light(int min, int max) {
        if (max >= 15) {
            return min <= 0 ? Optional.empty() : hint("bright");
        }
        return hint(min <= 0 ? "shade" : "dim");
    }

    private static Optional<Component> hint(String key) {
        return Optional.of(Component.translatable("cultivar.howto." + key));
    }
}
