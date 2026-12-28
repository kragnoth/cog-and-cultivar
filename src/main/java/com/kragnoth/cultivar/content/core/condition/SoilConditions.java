package com.kragnoth.cultivar.content.core.condition;

import com.kragnoth.cultivar.api.condition.GrowthCondition;
import com.kragnoth.cultivar.api.condition.GrowthConditionType;
import com.kragnoth.cultivar.api.condition.GrowthContext;
import com.kragnoth.cultivar.api.condition.GrowthResponse;
import com.kragnoth.cultivar.api.soil.SoilLevels;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Optional;

/**
 * Soil property requirements. No registered soil under the crop is always INFERTILE.
 * <pre>{"type": "cultivar:humidity", "value": "wet", "comparison": "equal", "tolerance": 0.15}</pre>
 * With {@code "slows": true} it is a preference: missing it slows the plant instead of stopping it.
 */
public final class SoilConditions {
    private SoilConditions() {}

    /** A soil level's display name: {@code cultivar.soil.<kind>.<value>} ("very low"). */
    public static net.minecraft.network.chat.MutableComponent levelName(String kind, net.minecraft.util.StringRepresentable value) {
        String v = value.getSerializedName();
        return net.minecraft.network.chat.Component.translatableWithFallback("cultivar.soil." + kind + "." + v,
                v.replace('_', ' ').toLowerCase(java.util.Locale.ROOT));
    }

    /** "Humidity: wet or wetter" and the like. */
    static java.util.Optional<net.minecraft.network.chat.Component> describe(String kind, net.minecraft.util.StringRepresentable value,
                                                                             ToleranceWindow.Comparison comparison) {
        return java.util.Optional.of(net.minecraft.network.chat.Component.translatable(
                "cultivar.condition." + kind + "." + comparison.getSerializedName(), levelName(kind, value)));
    }

    static <E extends net.minecraft.util.StringRepresentable> java.util.Optional<net.minecraft.network.chat.Component> current(
            String kind, java.util.Optional<E> actual) {
        return actual.map(a -> levelName(kind, a));
    }

    static <E extends Enum<E>> GrowthResponse test(Optional<E> actual, E target, ToleranceWindow.Comparison comparison,
                                                    double tolerance, int strength) {
        return actual.filter(a -> ToleranceWindow.accepts(a.ordinal(), target.ordinal(), comparison, tolerance, strength))
                .isPresent() ? GrowthResponse.FERTILE : GrowthResponse.INFERTILE;
    }

    public record Humidity(SoilLevels.Humidity value, ToleranceWindow.Comparison comparison, double tolerance, boolean slows)
            implements GrowthCondition {
        @Override
        public boolean isSoilProperty() {
            return true;
        }

        public static final MapCodec<Humidity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                SoilLevels.Humidity.CODEC.fieldOf("value").forGetter(Humidity::value),
                ToleranceWindow.Comparison.CODEC.optionalFieldOf("comparison", ToleranceWindow.Comparison.EQUAL).forGetter(Humidity::comparison),
                Codec.doubleRange(0, 4).optionalFieldOf("tolerance", 0.15).forGetter(Humidity::tolerance),
                Codec.BOOL.optionalFieldOf("slows", false).forGetter(Humidity::slows)
        ).apply(i, Humidity::new));

        @Override
        public GrowthConditionType<?> type() {
            return CoreConditions.HUMIDITY.get();
        }

        @Override
        public boolean onlySlows() {
            return slows;
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> howTo() {
            return HowTo.humidity(value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> describe() {
            return SoilConditions.describe("humidity", value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> current(GrowthContext context) {
            return SoilConditions.current("humidity", context.humidity());
        }

        @Override
        public GrowthResponse test(GrowthContext context, int strength) {
            return SoilConditions.test(context.humidity(), value, comparison, tolerance, strength);
        }
    }

    public record Acidity(SoilLevels.Acidity value, ToleranceWindow.Comparison comparison, double tolerance, boolean slows)
            implements GrowthCondition {
        @Override
        public boolean isSoilProperty() {
            return true;
        }

        public static final MapCodec<Acidity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                SoilLevels.Acidity.CODEC.fieldOf("value").forGetter(Acidity::value),
                ToleranceWindow.Comparison.CODEC.optionalFieldOf("comparison", ToleranceWindow.Comparison.EQUAL).forGetter(Acidity::comparison),
                Codec.doubleRange(0, 4).optionalFieldOf("tolerance", 0.2).forGetter(Acidity::tolerance),
                Codec.BOOL.optionalFieldOf("slows", false).forGetter(Acidity::slows)
        ).apply(i, Acidity::new));

        @Override
        public GrowthConditionType<?> type() {
            return CoreConditions.ACIDITY.get();
        }

        @Override
        public boolean onlySlows() {
            return slows;
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> howTo() {
            return HowTo.acidity(value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> describe() {
            return SoilConditions.describe("acidity", value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> current(GrowthContext context) {
            return SoilConditions.current("acidity", context.acidity());
        }

        @Override
        public GrowthResponse test(GrowthContext context, int strength) {
            return SoilConditions.test(context.acidity(), value, comparison, tolerance, strength);
        }
    }

    public record Nutrients(SoilLevels.Nutrients value, ToleranceWindow.Comparison comparison, double tolerance, boolean slows)
            implements GrowthCondition {
        @Override
        public boolean isSoilProperty() {
            return true;
        }

        public static final MapCodec<Nutrients> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                SoilLevels.Nutrients.CODEC.fieldOf("value").forGetter(Nutrients::value),
                ToleranceWindow.Comparison.CODEC.optionalFieldOf("comparison", ToleranceWindow.Comparison.AT_LEAST).forGetter(Nutrients::comparison),
                Codec.doubleRange(0, 4).optionalFieldOf("tolerance", 0.1).forGetter(Nutrients::tolerance),
                Codec.BOOL.optionalFieldOf("slows", false).forGetter(Nutrients::slows)
        ).apply(i, Nutrients::new));

        @Override
        public GrowthConditionType<?> type() {
            return CoreConditions.NUTRIENTS.get();
        }

        @Override
        public boolean onlySlows() {
            return slows;
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> howTo() {
            return HowTo.nutrients(value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> describe() {
            return SoilConditions.describe("nutrients", value, comparison);
        }

        @Override
        public java.util.Optional<net.minecraft.network.chat.Component> current(GrowthContext context) {
            return SoilConditions.current("nutrients", context.nutrients());
        }

        @Override
        public GrowthResponse test(GrowthContext context, int strength) {
            return SoilConditions.test(context.nutrients(), value, comparison, tolerance, strength);
        }
    }
}
