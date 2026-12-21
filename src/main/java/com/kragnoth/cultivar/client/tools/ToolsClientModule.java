package com.kragnoth.cultivar.client.tools;

import com.kragnoth.cultivar.client.ClientModule;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;

/** The satchel screen. (The spade's sprout and the satchel's dial are conditions in assets/cultivar/items/.) */
public final class ToolsClientModule implements ClientModule {
    @Override
    public String id() {
        return "tools";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        com.kragnoth.cultivar.content.tools.SeedSatchelItem.openScreen =
                hand -> net.minecraft.client.Minecraft.getInstance().setScreen(new SatchelScreen(hand));
    }
}
