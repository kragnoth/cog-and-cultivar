package com.kragnoth.cultivar.client.tooltip;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.client.ClientModule;
import com.kragnoth.slagworks.foundation.item.ItemDescription;
import com.kragnoth.slagworks.foundation.item.TooltipModifier;
import com.kragnoth.slagworks.foundation.lib.lang.FontHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * Create-style item descriptions ("Hold [Shift] for Summary") for every Cultivar block and item. Text lives in lang
 * as {@code <item description id>.tooltip.summary / .conditionN / .behaviourN / .controlN / .actionN}, the format
 * Create uses, so translators and pack makers edit them like any Create addon.
 */
public final class TooltipClientModule implements ClientModule {
    @Override
    public String id() {
        return "tooltips";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        modBus.addListener((FMLClientSetupEvent e) -> e.enqueueWork(() -> {
            for (Item item : BuiltInRegistries.ITEM) {
                if (!BuiltInRegistries.ITEM.getKey(item).getNamespace().equals(Cultivar.MOD_ID)) {
                    continue;
                }
                // Slagworks has no KineticStats yet, so the stress lines on the Assayers wait for that.
                TooltipModifier.REGISTRY.register(item, new ItemDescription.Modifier(item, FontHelper.Palette.STANDARD_CREATE));
            }
        }));
    }
}
