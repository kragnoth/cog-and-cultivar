package com.kragnoth.cultivar.gametest;

import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.minecraft.world.level.material.Fluid;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.content.bed.PlanterBedBlockEntity;
import com.kragnoth.cultivar.content.bed.PlanterBedModule;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CropModule;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;

public final class PlanterBedTests {
    private PlanterBedTests() {}

    @CultivarTest
    public static void bedPlotPlantsWatersHarvestsAndShares(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos a = new BlockPos(1, 1, 1), b = new BlockPos(2, 1, 1);
        h.setBlock(a, PlanterBedModule.BED.get());
        h.setBlock(b, PlanterBedModule.BED.get());
        PlanterBedBlockEntity bedA = h.getBlockEntity(a, PlanterBedBlockEntity.class);
        PlanterBedBlockEntity bedB = h.getBlockEntity(b, PlanterBedBlockEntity.class);
        bedA.setSoil(Blocks.FARMLAND.defaultBlockState());
        h.setBlock(a.above(), CropModule.TIMBER_TRELLIS.get());

        // Feed through bed B: the whole plot shares it.
        TestItems items = TestItems.at(level, h.absolutePos(b), Direction.UP);
        ResourceHandler<FluidResource> fluids = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(b), Direction.UP);
        h.assertTrue(items.getSlots() == 2 * PlanterBedBlockEntity.SLOTS, "two touching beds form one plot");
        ItemStack seeds = new ItemStack(Items.WHEAT_SEEDS, 4);
        for (int i = 0; i < items.getSlots() && !seeds.isEmpty(); i++) {
            seeds = items.insertItem(i, seeds, false);
        }
        h.assertTrue(seeds.isEmpty(), "vanilla seeds accepted");
        h.assertTrue(fill(fluids, Fluids.WATER, 5000) == 5000, "water spreads across the plot");
        h.assertTrue(bedA.tank.getFluidAmount() == 2500 && bedB.tank.getFluidAmount() == 2500, "one pipe waters the plot evenly");

        CropBlockEntity crop = h.getBlockEntity(a.above(), CropBlockEntity.class);
        h.assertTrue(crop.soil().isPresent(), "the bed acts as its soil");
        bedA.work(level, true);
        h.assertTrue(crop.hasPlant(), "bed A planted from seeds stored in bed B");

        crop.plant(crop.genome(), crop.genome().species().value().matureStage());
        crop.uproot();
        crop.plant(com.kragnoth.cultivar.api.genetics.Genome.base(level.registryAccess().lookupOrThrow(CultivarRegistries.PLANT)
                .getOrThrow(ResourceKey.create(CultivarRegistries.PLANT, Identifier.withDefaultNamespace("wheat")))), 7);
        bedA.work(level, true);
        boolean gotWheat = false;
        for (int i = 0; i < items.getSlots(); i++) {
            if (items.extractItem(i, 64, true).is(Items.WHEAT)) {
                gotWheat = true;
            }
        }
        h.assertTrue(gotWheat && !crop.isMature(), "mature crop harvested into the plot outputs");
        h.assertTrue(com.kragnoth.cultivar.content.core.condition.Hydration.effective(level, h.absolutePos(a),
                com.kragnoth.cultivar.api.soil.SoilLevels.Humidity.WET) == com.kragnoth.cultivar.api.soil.SoilLevels.Humidity.WATERY,
                "a watered bed is one humidity step wetter");
        h.succeed();
    }

    private static com.kragnoth.cultivar.api.genetics.Genome wheat(GameTestHelper h, int gain) {
        var wheat = h.getLevel().registryAccess().lookupOrThrow(CultivarRegistries.PLANT)
                .getOrThrow(ResourceKey.create(CultivarRegistries.PLANT, Identifier.withDefaultNamespace("wheat")));
        var stats = new java.util.HashMap<>(com.kragnoth.cultivar.api.genetics.Genome.base(wheat).stats());
        stats.put(com.kragnoth.cultivar.content.core.CoreModule.GAIN.getKey(), new com.kragnoth.cultivar.api.genetics.AllelePair(gain, gain));
        return new com.kragnoth.cultivar.api.genetics.Genome(wheat, stats);
    }

    @CultivarTest
    public static void bedPlacesAndStripsTrellisAndCloche(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos pos = new BlockPos(1, 1, 1);
        h.setBlock(pos, PlanterBedModule.BED.get());
        h.setBlock(pos.above(), Blocks.AIR); // the test frame's barrier roof sits here
        PlanterBedBlockEntity bed = h.getBlockEntity(pos, PlanterBedBlockEntity.class);
        bed.setSoil(Blocks.FARMLAND.defaultBlockState());
        TestItems items = TestItems.at(level, h.absolutePos(pos), Direction.UP);
        h.assertTrue(items.insertItem(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get()), false).isEmpty(),
                "pipes can feed trellises");
        h.assertTrue(items.insertItem(PlanterBedBlockEntity.CLOCHE, new ItemStack(com.kragnoth.cultivar.content.cloche.ClocheModule.BELL_CLOCHE.get()), false).isEmpty(),
                "pipes can feed cloches");

        bed.work(level, false);
        h.assertTrue(h.getBlockState(pos.above()).is(CropModule.TIMBER_TRELLIS.get()), "a fed trellis is placed on top, found "
                + h.getBlockState(pos.above()) + ", supply " + bed.inventory.getStackInSlot(PlanterBedBlockEntity.TRELLIS));
        h.getBlockEntity(pos.above(), CropBlockEntity.class).plant(wheat(h, 4), 3);
        bed.work(level, false);
        h.assertTrue(h.getBlockState(pos.above()).getValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CLOCHE),
                "a fed cloche covers the planted crop (wheat in daylight: a Bell)");
        h.assertTrue(items.extractItem(PlanterBedBlockEntity.SEEDS, 1, true).isEmpty()
                && items.extractItem(PlanterBedBlockEntity.FERTILIZER, 1, true).isEmpty(),
                "growing: pipes pull only crop outputs");
        bed.inventory.setStackInSlot(PlanterBedBlockEntity.SEEDS, new ItemStack(Items.WHEAT_SEEDS, 3));

        h.setBlock(pos.east(), Blocks.REDSTONE_BLOCK);
        bed.work(level, false);
        h.assertTrue(h.getBlockState(pos.above()).getValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CLOCHE),
                "redstone only pauses the plot");
        h.setBlock(pos.east(), Blocks.AIR);
        bed.invalidatePowerForTests();
        bed.setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.DISMANTLE);
        h.assertTrue(bed.isPlotDismantling(), "the mode panel puts the plot into dismantle mode");
        bed.work(level, false);
        h.assertTrue(!h.getBlockState(pos.above()).getValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CLOCHE)
                && !bed.inventory.getStackInSlot(PlanterBedBlockEntity.CLOCHE).isEmpty(), "dismantling takes the cloche back");
        bed.work(level, false);
        h.assertTrue(h.getBlockState(pos.above()).isAir() && !bed.inventory.getStackInSlot(PlanterBedBlockEntity.TRELLIS).isEmpty(),
                "then the trellis");
        h.assertTrue(!bed.inventory.getStackInSlot(PlanterBedBlockEntity.SEEDS).isEmpty(), "the plant is banked as a seed");
        h.assertTrue(!items.extractItem(PlanterBedBlockEntity.TRELLIS, 1, false).isEmpty()
                && !items.extractItem(PlanterBedBlockEntity.SEEDS, 1, false).isEmpty(), "dismantling: every slot can be pulled");
        h.succeed();
    }

    @CultivarTest
    public static void bedUpgradesToBetterSeedsAndBanksBredChildren(GameTestHelper h) {
        var level = h.getLevel();
        // Breed mode puts frames on the odd squares of a checkerboard (by world position): pick the breeder by parity.
        BlockPos first = new BlockPos(1, 1, 1), second = new BlockPos(2, 1, 1);
        boolean firstOdd = ((h.absolutePos(first).getX() + h.absolutePos(first).getZ()) & 1) == 1;
        BlockPos breeder = firstOdd ? first : second, producer = firstOdd ? second : first;
        for (BlockPos p : new BlockPos[]{producer, breeder}) {
            h.setBlock(p, PlanterBedModule.BED.get());
            h.getBlockEntity(p, PlanterBedBlockEntity.class).setSoil(Blocks.FARMLAND.defaultBlockState());
            h.setBlock(p.above(), CropModule.TIMBER_TRELLIS.get());
        }
        PlanterBedBlockEntity prod = h.getBlockEntity(producer, PlanterBedBlockEntity.class);
        PlanterBedBlockEntity breed = h.getBlockEntity(breeder, PlanterBedBlockEntity.class);
        CropBlockEntity prodCrop = h.getBlockEntity(producer.above(), CropBlockEntity.class);
        CropBlockEntity breedCrop = h.getBlockEntity(breeder.above(), CropBlockEntity.class);

        prod.setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.BREED);
        prodCrop.plant(wheat(h, 2), 7); // the parent beside the frame: its child is wheat too, so it competes for stock
        // Breeder: a grafting frame the bed adopts and re-arms after a child is born.
        h.setBlock(breeder.above(), h.getBlockState(breeder.above()).setValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CROSS, true));
        breed.work(level, false);
        h.assertTrue(breed.isBreeding(), "a bed under a grafting frame becomes a breeder");
        h.setBlock(breeder.above(), h.getBlockState(breeder.above()).setValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CROSS, false));
        breedCrop = h.getBlockEntity(breeder.above(), CropBlockEntity.class);
        breedCrop.plant(wheat(h, 9), 0); // as if just born
        breed.work(level, false);
        h.assertTrue(h.getBlockState(breeder.above()).getValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CROSS), "frame re-armed");

        // Producer: mature low-Gain wheat; the stock now holds the bred Gain 9 seed, which replaces it.
        for (int i = 0; i < 60 && prodCrop.genome() != null
                && com.kragnoth.cultivar.content.core.genetics.Genetics.expressed(prodCrop.genome(),
                com.kragnoth.cultivar.content.core.CoreModule.GAIN.getKey(),
                com.kragnoth.cultivar.content.core.genetics.Genetics.current()) == 2; i++) {
            prod.work(level, false); // Breed mode: replants with the better seed at once
        }
        int gain = com.kragnoth.cultivar.content.core.genetics.Genetics.expressed(prodCrop.genome(),
                com.kragnoth.cultivar.content.core.CoreModule.GAIN.getKey(), com.kragnoth.cultivar.content.core.genetics.Genetics.current());
        h.assertTrue(gain == 9, "the producer upgraded to the bred Gain 9 seed, got " + gain);
        h.succeed();
    }

    /** No weed turns up in a bed (default weedMultiplier 0), but one moved there by hand lives on. */
    @CultivarTest
    public static void weedsOnlyReachBedsByHand(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos bed = new BlockPos(1, 1, 1);
        h.setBlock(bed, PlanterBedModule.BED.get());
        h.getBlockEntity(bed, PlanterBedBlockEntity.class).setSoil(Blocks.FARMLAND.defaultBlockState());
        h.setBlock(bed.above(), CropModule.TIMBER_TRELLIS.get());
        var crop = h.getBlockEntity(bed.above(), com.kragnoth.cultivar.content.crop.CropBlockEntity.class);
        var weed = level.registryAccess().lookupOrThrow(com.kragnoth.cultivar.api.CultivarRegistries.WEED).listElements().findFirst().orElseThrow();
        for (int i = 0; i < 20000; i++) {
            crop.tickWeeds(level, level.getRandom(), com.kragnoth.cultivar.api.influence.InfluenceEffects.NONE);
        }
        h.assertTrue(crop.weed() == null, "no weed turned up in the bed");
        crop.setWeed(weed, 0);
        for (int i = 0; i < 2000; i++) {
            crop.tickWeeds(level, level.getRandom(), com.kragnoth.cultivar.api.influence.InfluenceEffects.NONE);
        }
        h.assertTrue(crop.weed() != null && crop.plant().hasRipeWeed(), "a weed moved there ripens");
        h.succeed();
    }

    /** Like a Create machine, a bed does nothing without rotation. */
    @CultivarTest
    public static void unpoweredBedDoesNothing(GameTestHelper h) {
        BlockPos pos = new BlockPos(1, 1, 1);
        h.setBlock(pos, PlanterBedModule.BED.get());
        h.setBlock(pos.above(), Blocks.AIR);
        var bed = h.getBlockEntity(pos, PlanterBedBlockEntity.class);
        bed.setSoil(Blocks.FARMLAND.defaultBlockState());
        bed.inventory.insertItem(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get(), 4), false);
        for (int i = 0; i < 400; i++) {
            bed.tick();
        }
        h.assertTrue(h.getBlockState(pos.above()).isAir(), "an unpowered bed places nothing");
        h.succeed();
    }

    /** Beds pick the cloche a plant needs: Shade for dark-lovers in light, Lamp for light-lovers in the dark, else Bell. */
    @CultivarTest
    public static void bedsChooseClochesByLightNeed(GameTestHelper h) {
        var level = h.getLevel();
        var plants = level.registryAccess().lookupOrThrow(com.kragnoth.cultivar.api.CultivarRegistries.PLANT);
        java.util.function.Function<String, com.kragnoth.cultivar.api.plant.Plant> plant = id -> plants.getValue(Identifier.parse(id));
        BlockPos dark = new BlockPos(1, 1, 1), lit = new BlockPos(1, 1, 3);
        // A sealed stone box: no sky or block light at all.
        for (BlockPos p : BlockPos.betweenClosed(dark.offset(-1, -1, -1), dark.offset(1, 1, 1))) {
            h.setBlock(p, Blocks.STONE);
        }
        h.setBlock(dark, Blocks.AIR);
        h.setBlock(lit, Blocks.AIR);
        h.setBlock(lit.east(), Blocks.GLOWSTONE); // block light 14 at the crop, whatever the sky does
        h.runAfterDelay(40, () -> { // let light settle, on a busy machine too
            var cave = h.absolutePos(dark);
            var bright = h.absolutePos(lit);
            h.assertTrue(PlanterBedBlockEntity.wantedCloche(level, cave, plant.apply("minecraft:wheat"))
                    == com.kragnoth.cultivar.content.cloche.ClocheType.LAMP, "wheat in the dark gets a Lamp Cloche");
            h.assertTrue(PlanterBedBlockEntity.wantedCloche(level, cave, plant.apply("cultivar:glowcap"))
                    == com.kragnoth.cultivar.content.cloche.ClocheType.BELL, "glowcap in the dark needs no light change: Bell");
            h.assertTrue(PlanterBedBlockEntity.wantedCloche(level, bright, plant.apply("cultivar:glowcap"))
                    == com.kragnoth.cultivar.content.cloche.ClocheType.SHADE, "glowcap in bright light gets a Shade Cloche");
            h.succeed();
        });
    }

    /** Breed mode sets grafting frames on a checkerboard by itself; Harvest mode takes them down again. */
    @CultivarTest
    public static void breedModePlacesFramesHarvestModeRemovesThem(GameTestHelper h) {
        var level = h.getLevel();
        var TB = com.kragnoth.cultivar.content.crop.TrellisBlock.CROSS;
        BlockPos a = new BlockPos(1, 1, 1), b = new BlockPos(2, 1, 1);
        for (BlockPos p : new BlockPos[]{a, b}) {
            h.setBlock(p, PlanterBedModule.BED.get());
            h.setBlock(p.above(), Blocks.AIR);
            h.getBlockEntity(p, PlanterBedBlockEntity.class).setSoil(Blocks.FARMLAND.defaultBlockState());
        }
        PlanterBedBlockEntity bedA = h.getBlockEntity(a, PlanterBedBlockEntity.class), bedB = h.getBlockEntity(b, PlanterBedBlockEntity.class);
        bedA.inventory.setStackInSlot(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get(), 8));
        h.assertTrue(bedA.plotMode() == com.kragnoth.cultivar.content.bed.BedMode.HARVEST, "new plots start in Harvest");
        bedA.setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.BREED);
        h.assertTrue(bedB.plotMode() == com.kragnoth.cultivar.content.bed.BedMode.BREED, "the mode is plot-wide");
        for (int i = 0; i < 3; i++) {
            bedA.work(level, false);
            bedB.work(level, false);
        }
        BlockPos frame = ((h.absolutePos(a).getX() + h.absolutePos(a).getZ()) & 1) == 1 ? a : b, producer = frame == a ? b : a;
        h.assertTrue(h.getBlockState(frame.above()).getValue(TB), "the odd square gets a grafting frame");
        h.assertTrue(!h.getBlockState(producer.above()).getValue(TB), "its neighbour stays a plain trellis to grow parents");
        h.assertTrue(bedA.inventory.getStackInSlot(PlanterBedBlockEntity.TRELLIS).getCount() == 5, "a frame costs two trellises");

        bedA.setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.HARVEST);
        h.getBlockEntity(frame, PlanterBedBlockEntity.class).work(level, false);
        h.assertTrue(!h.getBlockState(frame.above()).getValue(TB), "Harvest takes the frame down to a plain trellis");
        h.assertTrue(bedA.inventory.getStackInSlot(PlanterBedBlockEntity.TRELLIS).getCount()
                + bedB.inventory.getStackInSlot(PlanterBedBlockEntity.TRELLIS).getCount() == 6, "and stocks the spare trellis");
        h.succeed();
    }

    /** Two stocked species share the parent beds of a breeding plot, however many seeds of each there are. */
    @CultivarTest
    public static void breedModeSpreadsSpecies(GameTestHelper h) {
        var level = h.getLevel();
        var potato = level.registryAccess().lookupOrThrow(CultivarRegistries.PLANT)
                .getOrThrow(ResourceKey.create(CultivarRegistries.PLANT, Identifier.withDefaultNamespace("potato")));
        java.util.List<PlanterBedBlockEntity> beds = new java.util.ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(1, 1, 1, 4, 1, 1)) {
            h.setBlock(p, PlanterBedModule.BED.get());
            h.setBlock(p.above(), CropModule.TIMBER_TRELLIS.get());
            beds.add(h.getBlockEntity(p.immutable(), PlanterBedBlockEntity.class));
            beds.getLast().setSoil(Blocks.FARMLAND.defaultBlockState());
        }
        var stock = beds.getFirst().inventory;
        stock.setStackInSlot(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get(), 8));
        stock.setStackInSlot(PlanterBedBlockEntity.SEEDS, com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(wheat(h, 5)).copyWithCount(16));
        stock.setStackInSlot(PlanterBedBlockEntity.SEEDS + 1, com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(
                com.kragnoth.cultivar.api.genetics.Genome.base(potato)).copyWithCount(16));
        beds.getFirst().setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.BREED);
        for (int i = 0; i < 4; i++) {
            beds.forEach(bed -> bed.work(level, false));
        }
        java.util.Set<Object> growing = new java.util.HashSet<>();
        for (BlockPos p : BlockPos.betweenClosed(1, 2, 1, 4, 2, 1)) {
            if (h.getBlockEntity(p.immutable(), CropBlockEntity.class).genome() != null
                    && !h.getBlockState(p).getValue(com.kragnoth.cultivar.content.crop.TrellisBlock.CROSS)) {
                growing.add(h.getBlockEntity(p.immutable(), CropBlockEntity.class).genome().species());
            }
        }
        h.assertTrue(growing.size() == 2, "the two parent beds grow one species each");
        h.succeed();
    }

    /** Breed mode never harvests: ripe plants stay as parents, and a better stocked seed of the species replants them. */
    @CultivarTest
    public static void breedModeKeepsParentsAndUpgrades(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos pos = new BlockPos(1, 1, 1);
        h.setBlock(pos, PlanterBedModule.BED.get());
        h.setBlock(pos.above(), CropModule.TIMBER_TRELLIS.get());
        PlanterBedBlockEntity bed = h.getBlockEntity(pos, PlanterBedBlockEntity.class);
        bed.setSoil(Blocks.FARMLAND.defaultBlockState());
        bed.setPlotMode(com.kragnoth.cultivar.content.bed.BedMode.BREED);
        CropBlockEntity crop = h.getBlockEntity(pos.above(), CropBlockEntity.class);
        var plain = wheat(h, 1);
        crop.plant(plain, 7);
        h.assertTrue(crop.isMature(), "a ripe wheat parent");
        for (int i = 0; i < 5; i++) {
            bed.work(level, false);
        }
        h.assertTrue(crop.isMature() && crop.genome() != null && crop.genome().equals(plain), "Breed mode leaves it unharvested");
        for (int i = PlanterBedBlockEntity.OUT_START; i < PlanterBedBlockEntity.SLOTS; i++) {
            h.assertTrue(bed.inventory.getStackInSlot(i).isEmpty(), "and makes no crops");
        }
        var better = wheat(h, 8);
        bed.inventory.setStackInSlot(PlanterBedBlockEntity.SEEDS, com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(better));
        bed.work(level, false);
        h.assertTrue(crop.genome() != null && crop.genome().equals(better) && !crop.isMature(), "a better seed replants it at once");
        h.succeed();
    }

    private static int fill(ResourceHandler<FluidResource> tank, Fluid fluid, int amount) {
        try (Transaction tx = Transaction.openRoot()) {
            int in = tank.insert(FluidResource.of(fluid), amount, tx);
            tx.commit();
            return in;
        }
    }
}
