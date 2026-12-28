package com.kragnoth.cultivar.content.crop;

import java.util.function.Consumer;
import net.minecraft.world.item.component.TooltipDisplay;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.util.Unit;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** One item for every species; identity and stats live in the {@code cultivar:genome} component. */
public class CultivarSeedItem extends Item {
    public CultivarSeedItem(Properties properties) {
        super(properties);
    }

    public static ItemStack of(Genome genome) {
        return of(genome, false);
    }

    public static ItemStack of(Genome genome, boolean assayed) {
        ItemStack stack = new ItemStack(CropModule.SEED.get());
        stack.set(CoreModule.GENOME.get(), genome);
        if (assayed) {
            stack.set(CoreModule.ASSAYED.get(), Unit.INSTANCE);
        }
        return stack;
    }

    /** As {@link #of(Genome, boolean)}; {@code seen}: not assayed, but its visible stats are known from its family. */
    public static ItemStack of(Genome genome, boolean assayed, boolean seen) {
        ItemStack stack = of(genome, assayed);
        markSeen(stack, seen && !assayed);
        return stack;
    }

    public static void markSeen(ItemStack stack, boolean seen) {
        if (seen) {
            stack.set(CoreModule.SEEN.get(), Unit.INSTANCE);
        }
    }

    /** Whether this seed's stats may be shown (assayed, known from its family, or assaying not required by the server). */
    public static boolean statsVisible(ItemStack stack) {
        boolean required = !CultivarServerConfig.SPEC.isLoaded() || CultivarServerConfig.REQUIRE_ASSAY.get();
        return !required || stack.has(CoreModule.ASSAYED.get()) || stack.has(CoreModule.SEEN.get());
    }

    @Override
    public Component getName(ItemStack stack) {
        Genome genome = stack.get(CoreModule.GENOME.get());
        if (genome == null) {
            return super.getName(stack);
        }
        return Component.translatable("item.cultivar.seed.named", plantName(genome));
    }

    public static Component plantName(Genome genome) {
        return plantName(genome.species().unwrapKey().map(k -> k.identifier())
                .orElse(Identifier.withDefaultNamespace("unknown")));
    }

    public static Component plantName(Identifier id) {
        String fallback = Character.toUpperCase(id.getPath().charAt(0)) + id.getPath().substring(1).replace('_', ' ');
        return Component.translatableWithFallback("plant." + id.getNamespace() + "." + id.getPath(), fallback);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        Genome genome = stack.get(CoreModule.GENOME.get());
        if (genome == null) {
            return;
        }
        if (!statsVisible(stack)) {
            tooltip.accept(Component.translatable("item.cultivar.seed.unassayed").withStyle(ChatFormatting.DARK_GRAY));
        } else {
            CoreModule.STATS.getEntries().forEach(stat -> tooltip.accept(Genetics.describe(genome, stat.getKey(), stack.has(CoreModule.ASSAYED.get()))
                    .withStyle(ChatFormatting.GRAY)));
            if (stack.has(CoreModule.SEEN.get())) {
                tooltip.accept(Component.translatable("item.cultivar.seed.seen").withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        // What the species needs: not genetic, so shown whether or not the seed is assayed.
        List<Component> needs = new java.util.ArrayList<>();
        for (var condition : genome.species().value().requirements()) {
            condition.describe().ifPresent(what -> needs.add(Component.literal("  ").append(what).withStyle(ChatFormatting.DARK_AQUA)));
        }
        if (!needs.isEmpty()) {
            tooltip.accept(Component.translatable("item.cultivar.seed.needs").withStyle(ChatFormatting.GRAY));
            needs.forEach(tooltip);
        }
    }
}
