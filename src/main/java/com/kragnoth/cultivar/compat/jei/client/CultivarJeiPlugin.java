package com.kragnoth.cultivar.compat.jei.client;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Mutation;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.crop.CropModule;
import com.kragnoth.cultivar.content.ledger.ClientKnowledge;
import com.kragnoth.cultivar.content.ledger.LedgerItem;
import com.kragnoth.cultivar.content.ledger.LedgerModule;
import com.kragnoth.cultivar.content.tools.ToolsModule;
import com.kragnoth.cultivar.content.trial.TrialModule;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import com.kragnoth.cultivar.api.plant.Fertilizer;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.api.soil.Soil;
import com.kragnoth.cultivar.content.assay.AssayModule;
import com.kragnoth.cultivar.content.bed.PlanterBedModule;
import com.kragnoth.cultivar.content.cloche.ClocheModule;
import com.kragnoth.cultivar.content.irrigation.IrrigationModule;
import java.util.ArrayList;
import java.util.Locale;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.ingredients.subtypes.ISubtypeInterpreter;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * JEI integration, discovered by annotation and only loaded when JEI is installed.
 * <ul>
 *   <li>Seeds and cuttings are one item each; the species makes them distinct (stats don't).</li>
 *   <li>Crosses are a category, each hidden until the player knows the child and both parents (the same rule as the
 *       Ledger), so JEI never spoils discovery. {@code genetics.revealAllMutations} shows them all.</li>
 *   <li>Every bred plant gets an info page saying how it is found.</li>
 *   <li>Reference pages that spoil nothing: soils, fertilizers, the Assayers; info pages for the machines.</li>
 * </ul>
 */
@JeiPlugin
public final class CultivarJeiPlugin implements IModPlugin {
    private static final List<MutationCategory.Cross> CROSSES = new ArrayList<>();
    private static final List<GrowingCategory.Growing> GROWING = new ArrayList<>();
    private static final List<HarvestCategory.Harvest> HARVESTS = new ArrayList<>();
    private static @Nullable IJeiRuntime runtime;
    private static boolean listening;

    @Override
    public Identifier getPluginUid() {
        return Cultivar.id("jei");
    }

    @Override
    public void registerItemSubtypes(ISubtypeRegistration registration) {
        ISubtypeInterpreter<ItemStack> bySpecies = new ISubtypeInterpreter<>() {
            @Override
            public @Nullable Object getSubtypeData(ItemStack stack, UidContext context) {
                Genome genome = stack.get(CoreModule.GENOME.get());
                return genome == null ? null : genome.species().unwrapKey().map(k -> k.identifier()).orElse(null);
            }
        };
        registration.registerSubtypeInterpreter(CropModule.SEED.get(), bySpecies);
        registration.registerSubtypeInterpreter(ToolsModule.CUTTING.get(), bySpecies);
    }

    record SoilPage(Soil soil) {}

    record FertilizerPage(Fertilizer fertilizer) {}

    record BlightPage(Identifier id, Weed weed) {}

    static final IRecipeType<SoilPage> SOILS = IRecipeType.create(net.minecraft.resources.Identifier.fromNamespaceAndPath(Cultivar.MOD_ID, "soil"), SoilPage.class);
    static final IRecipeType<BlightPage> BLIGHTS = IRecipeType.create(net.minecraft.resources.Identifier.fromNamespaceAndPath(Cultivar.MOD_ID, "blight"), BlightPage.class);
    static final IRecipeType<FertilizerPage> FERTILIZERS = IRecipeType.create(net.minecraft.resources.Identifier.fromNamespaceAndPath(Cultivar.MOD_ID, "fertilizer"), FertilizerPage.class);

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        IGuiHelper gui = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(
                new MutationCategory(gui),
                new GrowingCategory(gui),
                new HarvestCategory(gui),
                new AssayCategory(gui),
                new LinesCategory<>(gui, SOILS, "jei.cultivar.soil", new ItemStack(Items.FARMLAND), 6, CultivarJeiPlugin::soilItems, CultivarJeiPlugin::soilLines),
                new LinesCategory<>(gui, FERTILIZERS, "jei.cultivar.fertilizer", new ItemStack(Items.BONE_MEAL), 3,
                        p -> p.fertilizer().items().stream().map(h -> new ItemStack(h.value())).toList(),
                        CultivarJeiPlugin::fertilizerLines),
                new LinesCategory<>(gui, BLIGHTS, "jei.cultivar.blight", new ItemStack(Items.IRON_HOE), 5,
                        p -> p.weed().rakeProducts().stream().map(pr -> new ItemStack(pr.item(), pr.max())).toList(),
                        CultivarJeiPlugin::blightLines));
    }

    private static List<ItemStack> soilItems(SoilPage page) {
        return page.soil().blocks().stream().map(h -> new ItemStack(h.value().asItem())).filter(st -> !st.isEmpty()).toList();
    }

    private static List<Component> soilLines(SoilPage page) {
        Soil soil = page.soil();
        List<Component> lines = new ArrayList<>();
        var first = soil.blocks().stream().findFirst();
        first.ifPresent(h -> lines.add(h.value().getName().copy().withStyle(ChatFormatting.BOLD)));
        lines.add(Component.translatable("ledger.cultivar.cond.humidity", level(soil.humidity().getSerializedName())));
        lines.add(Component.translatable("ledger.cultivar.cond.acidity", level(soil.acidity().getSerializedName())));
        lines.add(Component.translatable("ledger.cultivar.cond.nutrients", level(soil.nutrients().getSerializedName())));
        lines.add(Component.translatable("jei.cultivar.soil.growth", String.format(Locale.ROOT, "%.2f", soil.growthModifier())));
        lines.add(Component.translatable("jei.cultivar.soil.shifts").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    private static List<Component> blightLines(BlightPage page) {
        Weed weed = page.weed();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatableWithFallback("weed." + page.id().getNamespace() + "." + page.id().getPath(),
                page.id().getPath()).withStyle(ChatFormatting.BOLD));
        if (weed.habitat().isEmpty()) {
            lines.add(Component.translatable("jei.cultivar.blight.anywhere"));
        }
        weed.habitat().forEach(c -> lines.add(com.kragnoth.cultivar.client.ledger.LedgerScreen.describe(c)));
        String traits = (weed.lethal() ? "lethal" : "") + (weed.aggressive() ? "spreads" : "");
        lines.add(Component.translatable("jei.cultivar.blight." + (traits.isEmpty() ? "harmless" : traits)));
        lines.add(Component.translatable("jei.cultivar.blight.drops").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    private static List<Component> fertilizerLines(FertilizerPage page) {
        Fertilizer f = page.fertilizer();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("jei.cultivar.fertilizer.potency", f.potency()));
        if (f.triggersMutation()) {
            lines.add(Component.translatable("jei.cultivar.fertilizer.mutation"));
        }
        if (f.triggersWeeds()) {
            lines.add(Component.translatable("jei.cultivar.fertilizer.weeds"));
        }
        return lines;
    }

    private static String level(String serialized) {
        return serialized.replace('_', ' ');
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        CROSSES.clear();
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        Set<Holder<Plant>> bred = new LinkedHashSet<>();
        var mutations = level.registryAccess().lookupOrThrow(CultivarRegistries.MUTATION);
        for (Mutation m : mutations) {
            // Three pages per cross, one shown at a time: fully known, or half-known with either parent as "?".
            var key = mutations.getResourceKey(m).orElse(null);
            for (int hidden = 0; hidden <= 2; hidden++) {
                CROSSES.add(new MutationCategory.Cross(m, key, hidden));
            }
            bred.add(m.child());
        }
        registration.addRecipes(MutationCategory.TYPE, List.copyOf(CROSSES));
        Component info = Component.translatable("jei.cultivar.bred_info");
        bred.forEach(plant -> registration.addItemStackInfo(MutationCategory.seed(plant), info));

        var access = level.registryAccess();
        GROWING.clear();
        var soilList = access.lookupOrThrow(CultivarRegistries.SOIL).stream().toList();
        var conditioners = access.lookupOrThrow(CultivarRegistries.SOIL_CONDITIONER).stream().toList();
        var reach = com.kragnoth.cultivar.content.core.condition.SoilMatch.Reach.of(conditioners,
                com.kragnoth.cultivar.content.soil.SoilAmendments.maxSteps());
        access.lookupOrThrow(CultivarRegistries.PLANT).listElements()
                .forEach(h -> GROWING.add(GrowingCategory.Growing.of(h, soilList, reach)));
        // Every conditioner item (datapacks can add any) gets an info page spelling out what it shifts.
        for (var c : conditioners) {
            Component text = conditionerInfo(c);
            c.items().forEach(item -> registration.addIngredientInfo(item.value(), text));
        }
        registration.addRecipes(GrowingCategory.TYPE, List.copyOf(GROWING));
        // Harvest pages: what each plant's products list (and clip_products) gives, read from the plant JSONs.
        HARVESTS.clear();
        access.lookupOrThrow(CultivarRegistries.PLANT).listElements().map(HarvestCategory.Harvest::of)
                .filter(h -> !h.isEmpty()).forEach(HARVESTS::add);
        registration.addRecipes(HarvestCategory.TYPE, List.copyOf(HARVESTS));
        registration.addRecipes(SOILS, access.lookupOrThrow(CultivarRegistries.SOIL).stream().map(SoilPage::new).toList());
        registration.addRecipes(BLIGHTS, access.lookupOrThrow(CultivarRegistries.WEED).entrySet().stream()
                .map(e -> new BlightPage(e.getKey().identifier(), e.getValue())).toList());
        registration.addRecipes(FERTILIZERS,
                access.lookupOrThrow(CultivarRegistries.FERTILIZER).stream().map(FertilizerPage::new).toList());
        List<ItemStack> seeds = access.lookupOrThrow(CultivarRegistries.PLANT).listElements()
                .map(h -> MutationCategory.seed(h)).toList();
        registration.addRecipes(AssayCategory.TYPE, List.of(new AssayCategory.Assay(seeds)));

        AssayModule.tiers().forEach(b -> info(registration, b.get(), "assayer"));
        info(registration, PlanterBedModule.BED_ITEM.get(), "planter_bed");
        info(registration, TrialModule.TRIAL_BED_ITEM.get(), "trial_bed");
        info(registration, IrrigationModule.SPRINKLER_ITEM.get(), "sprinkler");
        info(registration, IrrigationModule.OLLA_ITEM.get(), "olla");
        info(registration, ToolsModule.WEEDBANE.get(), "weedbane");
        info(registration, ClocheModule.BELL_CLOCHE.get(), "bell_cloche");
        info(registration, ClocheModule.SHADE_CLOCHE.get(), "shade_cloche");
        info(registration, ClocheModule.LAMP_CLOCHE.get(), "lamp_cloche");
        info(registration, LedgerModule.LEDGER.get(), "botanical_ledger");
        info(registration, com.kragnoth.cultivar.content.vault.VaultModule.VAULT_ITEM.get(), "seed_vault");
        info(registration, CropModule.TIMBER_TRELLIS.get(), "trellis");
        info(registration, CropModule.IRON_TRELLIS.get(), "trellis");
    }

    private static Component conditionerInfo(com.kragnoth.cultivar.api.soil.SoilConditioner c) {
        var steps = new com.kragnoth.cultivar.content.soil.Amendment(c.acidity(), c.nutrients(), c.humidity());
        return Component.translatable("jei.cultivar.info.conditioner", com.kragnoth.cultivar.content.soil.SoilAmendments.steps(steps),
                com.kragnoth.cultivar.content.soil.SoilAmendments.maxSteps());
    }

    private static void info(IRecipeRegistration registration, ItemLike item, String key) {
        registration.addIngredientInfo(item, Component.translatable("jei.cultivar.info." + key));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addCraftingStation(MutationCategory.TYPE, LedgerModule.LEDGER.get());
        registration.addCraftingStation(MutationCategory.TYPE, CropModule.TIMBER_TRELLIS.get());
        registration.addCraftingStation(MutationCategory.TYPE, CropModule.IRON_TRELLIS.get());
        registration.addCraftingStation(MutationCategory.TYPE, TrialModule.TRIAL_BED.get());
        AssayModule.tiers().forEach(b -> registration.addCraftingStation(AssayCategory.TYPE, b.get()));
        for (var trellis : List.of(CropModule.TIMBER_TRELLIS.get(), CropModule.IRON_TRELLIS.get())) {
            registration.addCraftingStation(GrowingCategory.TYPE, trellis);
            registration.addCraftingStation(HarvestCategory.TYPE, trellis);
            registration.addCraftingStation(SOILS, trellis);
            registration.addCraftingStation(FERTILIZERS, trellis);
            registration.addCraftingStation(BLIGHTS, trellis);
        }
        registration.addCraftingStation(FERTILIZERS, PlanterBedModule.BED_ITEM.get());
        registration.addCraftingStation(HarvestCategory.TYPE, PlanterBedModule.BED_ITEM.get());
        registration.addCraftingStation(HarvestCategory.TYPE, ToolsModule.PRUNING_SHEARS.get());
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
        if (!listening) {
            listening = true;
            ClientKnowledge.onChange(CultivarJeiPlugin::applyKnowledge);
        }
        applyKnowledge();
    }

    /**
     * Recipes per Cultivar JEI category, hidden ones included (for {@code /test cultivaraudit}); empty if JEI's runtime
     * isn't up yet.
     */
    public static java.util.Map<String, Long> recipeCounts() {
        IJeiRuntime rt = runtime;
        java.util.Map<String, Long> out = new java.util.LinkedHashMap<>();
        if (rt == null) {
            return out;
        }
        for (IRecipeType<?> type : List.of(MutationCategory.TYPE, GrowingCategory.TYPE, HarvestCategory.TYPE, AssayCategory.TYPE, SOILS, BLIGHTS, FERTILIZERS)) {
            out.put(type.getUid().getPath(), rt.getRecipeManager().createRecipeLookup(type).includeHidden().get().count());
        }
        return out;
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
    }

    /** Shows the crosses the player knows and hides the rest. */
    private static void applyKnowledge() {
        IJeiRuntime rt = runtime;
        if (rt == null || CROSSES.isEmpty() && GROWING.isEmpty() && HARVESTS.isEmpty()) {
            return;
        }
        LedgerItem.Data known = ClientKnowledge.get();
        boolean reveal = reveal();
        List<MutationCategory.Cross> shown = new ArrayList<>();
        List<MutationCategory.Cross> hidden = new ArrayList<>();
        for (MutationCategory.Cross cross : CROSSES) {
            Mutation m = cross.mutation();
            boolean full = reveal || knows(known, m.parentA()) && knows(known, m.parentB()) && (reachable() || knows(known, m.child()));
            boolean visible;
            if (cross.hidden() == 0) {
                visible = full;
            } else {
                // Half-known (an Assayer's family-tree hint): show the parent the hint names, the other as "?".
                var hint = cross.key() == null ? java.util.Optional.<LedgerItem.Hint>empty() : known.hintFor(cross.key());
                int hide = hint.map(h -> m.parentA().is(h.shown()) ? 2 : 1).orElse(0);
                visible = !full && hide == cross.hidden();
            }
            (visible ? shown : hidden).add(cross);
        }
        rt.getRecipeManager().unhideRecipes(MutationCategory.TYPE, shown);
        rt.getRecipeManager().hideRecipes(MutationCategory.TYPE, hidden);

        // Growing pages: any plant with a real seed item (vanilla or modded) always shows; plants that only exist by
        // breeding (the blooms) show once you know them.
        java.util.Set<Holder<Plant>> bred = new java.util.HashSet<>();
        CROSSES.forEach(c -> bred.add(c.mutation().child()));
        List<GrowingCategory.Growing> grow = new ArrayList<>(), hide = new ArrayList<>();
        for (GrowingCategory.Growing g : GROWING) {
            boolean breedOnly = g.plant().value().seeds().isEmpty() && bred.stream().anyMatch(x -> x.is(g.plant()));
            boolean visible = reveal || !breedOnly || knows(known, g.plant());
            (visible ? grow : hide).add(g);
        }
        rt.getRecipeManager().unhideRecipes(GrowingCategory.TYPE, grow);
        rt.getRecipeManager().hideRecipes(GrowingCategory.TYPE, hide);

        // Harvest pages follow the same rule: a bred-only plant's products stay hidden until you know the plant.
        List<HarvestCategory.Harvest> harvestShown = new ArrayList<>(), harvestHidden = new ArrayList<>();
        for (HarvestCategory.Harvest h : HARVESTS) {
            boolean breedOnly = h.plant().value().seeds().isEmpty() && bred.stream().anyMatch(x -> x.is(h.plant()));
            ((reveal || !breedOnly || knows(known, h.plant())) ? harvestShown : harvestHidden).add(h);
        }
        rt.getRecipeManager().unhideRecipes(HarvestCategory.TYPE, harvestShown);
        rt.getRecipeManager().hideRecipes(HarvestCategory.TYPE, harvestHidden);
    }

    private static boolean knows(LedgerItem.Data known, Holder<Plant> plant) {
        return plant.unwrapKey().map(known::knows).orElse(false);
    }

    private static boolean reachable() {
        try {
            return CultivarServerConfig.SHOW_REACHABLE_CROSSES.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    private static boolean reveal() {
        try {
            return CultivarServerConfig.REVEAL_ALL_MUTATIONS.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }
}
