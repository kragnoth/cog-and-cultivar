package com.kragnoth.cultivar.client.bed;

import com.kragnoth.cultivar.client.ClientModule;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ModelEvent;

public final class BedClientModule implements ClientModule {
    @Override
    public String id() {
        return "bed";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers e) -> {
            e.registerBlockEntityRenderer(com.kragnoth.cultivar.content.bed.PlanterBedModule.BED_BE.get(), BedCogRenderer::new);
            e.registerBlockEntityRenderer(com.kragnoth.cultivar.content.trial.TrialModule.TRIAL_BED_BE.get(), BedCogRenderer::new);
        });
        modBus.addListener((ModelEvent.ModifyBakingResult event) -> event.getBakingResult().blockStateModels()
                .replaceAll((state, model) -> state.is(com.kragnoth.cultivar.content.bed.PlanterBedModule.BED.get()) ? new PlanterBedBakedModel(model) : model));
    }
}
