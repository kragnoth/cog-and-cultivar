package com.kragnoth.cultivar.client.vault;

import com.kragnoth.cultivar.client.ClientModule;
import com.kragnoth.cultivar.content.vault.VaultModule;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Seed Vault: its screen and the drawer labels on its front. */
public final class VaultClientModule implements ClientModule {
    @Override
    public String id() {
        return "vault";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        modBus.addListener((RegisterMenuScreensEvent e) -> e.register(VaultModule.VAULT_MENU.get(), VaultScreen::new));
        modBus.addListener((EntityRenderersEvent.RegisterRenderers e) ->
                e.registerBlockEntityRenderer(VaultModule.VAULT_BE.get(), SeedVaultRenderer::new));
    }
}
