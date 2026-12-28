package com.kragnoth.cultivar.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.condition.GrowthCondition;
import com.kragnoth.cultivar.api.condition.GrowthContext;
import com.kragnoth.cultivar.api.condition.GrowthResponse;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Mutation;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.bed.BedMode;
import com.kragnoth.cultivar.content.bed.PlanterBedBlockEntity;
import com.kragnoth.cultivar.content.bed.PlanterBedModule;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CropModule;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Whole breeding runs on real blocks: every cross by hand, and a line taken to all-10 by hand and by Planter Beds. */
@GameTestHolder(com.kragnoth.cultivar.Cultivar.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BreedingRunTests {
    /** Real minutes between random ticks on one block at the default random tick speed. */
    private static final double MINUTES = 4096 / 3.0 / 20 / 60;

    /** Planter Bed work cycles at 32 RPM between two random ticks. */
    private static final int CYCLES = 34;

    private BreedingRunTests() {}

    private static void report(String line, Object... args) {
        LogUtils.getLogger().info("[breeding] " + String.format(Locale.ROOT, line, args));
    }

    /** Soils a player can lay by hand on the first day (soul sand after a trip to the Nether). */
    private static List<BlockState> handSoils() {
        return List.of(Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7), Blocks.DIRT.defaultBlockState(),
                Blocks.MUD.defaultBlockState(), Blocks.SAND.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState(),
                Blocks.PODZOL.defaultBlockState(), Blocks.SOUL_SAND.defaultBlockState());
    }

    private static String name(Holder<Plant> plant) {
        return plant.unwrapKey().orElseThrow().location().getPath();
    }

    /**
     * Every cross in the game, in a dark room with one lamp: no cloches, conditioners, bees or machines. Both parents
     * must grow where they stand, the cross must happen, and the child must ripen on the spot.
     */
    @GameTest(template = "empty", timeoutTicks = 12000, batch = "breeding_run")
    public static void everyCrossWorksByHand(GameTestHelper h) {
        new CrossRun(h, false).start();
    }

    /** The same with three Planter Beds in Breed mode: the beds frame, breed and put the child's seed in their outputs. */
    @GameTest(template = "empty", timeoutTicks = 12000, batch = "breeding_run")
    public static void everyCrossWorksOnPlanterBeds(GameTestHelper h) {
        new CrossRun(h, true).start();
    }

    private static final class CrossRun {
        private static final int LIMIT = 20_000;
        private final GameTestHelper h;
        private final net.minecraft.server.level.ServerLevel level;
        private final boolean beds;
        private final BlockPos frame;
        private final List<Holder.Reference<Mutation>> all;
        private final List<String> slow = new ArrayList<>();
        private int ticks;
        private double totalMinutes;

        CrossRun(GameTestHelper h, boolean beds) {
            this.h = h;
            this.level = h.getLevel();
            this.beds = beds;
            BlockPos at = h.absolutePos(new BlockPos(3, 2, 2)); // beds frame the odd squares of the world
            this.frame = new BlockPos(3, 2, ((at.getX() + at.getZ()) & 1) == 1 ? 2 : 3);
            this.all = level.registryAccess().registryOrThrow(CultivarRegistries.MUTATION).holders().toList();
        }

        void start() {
            for (BlockPos p : BlockPos.betweenClosed(0, 0, 0, 6, 6, 5)) {
                boolean wall = p.getX() == 0 || p.getX() == 6 || p.getY() == 0 || p.getY() == 6 || p.getZ() == 0 || p.getZ() == 5;
                h.setBlock(p, wall ? Blocks.STONE : Blocks.AIR);
            }
            cross(0, 45);
        }

        /** Tries cross {@code index} with the lamp above the frame, then above either parent, from bright to dark. */
        private void cross(int index, int lamp) {
            if (index == all.size()) {
                report("all %d crosses bred %s, %.0f min on average; over two hours: %s", all.size(), beds ? "on Planter Beds (32 RPM)" : "by hand",
                        totalMinutes / all.size(), slow);
                h.succeed();
                return;
            }
            Mutation m = all.get(index).value();
            String title = name(m.parentA()) + " x " + name(m.parentB()) + " -> " + name(m.child());
            if (lamp == 0) {
                h.fail(title + " can't be bred");
                return;
            }
            List<BlockPos> lamps = List.of(frame.above(2), frame.east().above(3), frame.west().above(3));
            for (int i = 0; i < 3; i++) {
                h.setBlock(lamps.get(i), i == (45 - lamp) / 15 ? Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, (lamp - 1) % 15 + 1)
                        : Blocks.AIR.defaultBlockState());
            }
            h.runAfterDelay(12, () -> {
                if (!plant(frame.west(), m.parentA()) || !plant(frame.east(), m.parentB()) || !breed(m)) {
                    cross(index, lamp - 1);
                    return;
                }
                double minutes = ticks * MINUTES;
                totalMinutes += minutes;
                if (minutes > 120) {
                    slow.add(name(m.child()) + String.format(Locale.ROOT, " %.1f h", minutes / 60));
                }
                if (beds) {
                    report("beds: %s: %.0f min", title, minutes);
                } else {
                    CropBlockEntity child = ((CropBlockEntity) h.getBlockEntity(frame));
                    int ripe = 0;
                    while (!child.isMature() && ripe++ < 5000) {
                        if (child.plant().hasRoomToGrow()) {
                            child.plant().tickGrowth(level.getRandom(), false);
                        } else {
                            child.plant().setStage(child.stage() + 1); // a tall plant: more trellis on top
                        }
                    }
                    h.assertTrue(child.isMature(), name(m.child()) + " never ripened where it was bred");
                    report("hand: %s: %.0f min to cross, %.0f min to ripen, light %d", title, minutes, ripe * MINUTES,
                            level.getRawBrightness(h.absolutePos(frame), 0));
                }
                cross(index + 1, 45);
            });
        }

        /** Stands the plant there, ripe, on the first hand soil it grows on at full speed (else one it tolerates). */
        private boolean plant(BlockPos at, Holder<Plant> plant) {
            BlockState fallback = null;
            for (BlockState soil : handSoils()) {
                CropBlockEntity crop = put(h, at, soil, plant, true, beds);
                if (crop.plant().response(false) == GrowthResponse.FERTILE) {
                    if (crop.plant().soilSpeed() == 1) {
                        return true;
                    }
                    fallback = fallback == null ? soil : fallback;
                }
            }
            if (fallback != null) {
                put(h, at, fallback, plant, true, beds);
            }
            return fallback != null;
        }

        /** Runs the frame until the wanted child appears, on a soil that suits both the cross and the child. */
        private boolean breed(Mutation m) {
            for (BlockState soil : handSoils()) {
                CropBlockEntity crop = put(h, frame, soil, m.child(), false, beds);
                GrowthContext context = crop.plant().context(crop.soil());
                if (crop.plant().response(false) != GrowthResponse.FERTILE
                        || GrowthCondition.testAll(m.conditions(), context, 1) != GrowthResponse.FERTILE) {
                    continue;
                }
                crop.uproot();
                ticks = 0;
                return beds ? breedOnBeds(m) : breedByHand(m, crop);
            }
            return false;
        }

        private boolean breedByHand(Mutation m, CropBlockEntity crop) {
            while (ticks < LIMIT) {
                rearm(h, crop);
                while (!crop.hasPlant() && ticks++ < LIMIT) {
                    crop.randomTick(level, level.getRandom());
                }
                if (crop.hasPlant() && crop.genome().species().value() == m.child().value()) {
                    return true;
                }
                crop.uproot();
            }
            return false;
        }

        private boolean breedOnBeds(Mutation m) {
            PlanterBedBlockEntity bed = ((PlanterBedBlockEntity) h.getBlockEntity(frame.below()));
            bed.setPlotMode(BedMode.BREED);
            bed.inventory.setStackInSlot(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get(), 8));
            for (int cycle = 0; cycle < LIMIT * CYCLES; cycle++) {
                bed.work(level, true);
                if (cycle % CYCLES == 0) {
                    ticks++;
                    ((CropBlockEntity) h.getBlockEntity(frame)).randomTick(level, level.getRandom());
                }
                for (BlockPos p : List.of(frame, frame.west(), frame.east())) {
                    var outputs = ((PlanterBedBlockEntity) h.getBlockEntity(p.below())).inventory;
                    for (int i = PlanterBedBlockEntity.OUT_START; i < PlanterBedBlockEntity.SLOTS; i++) {
                        Genome out = outputs.getStackInSlot(i).get(CoreModule.GENOME.get());
                        outputs.setStackInSlot(i, ItemStack.EMPTY);
                        if (out != null && out.species().value() == m.child().value()) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    private static CropBlockEntity put(GameTestHelper h, BlockPos at, BlockState soil, Holder<Plant> plant, boolean stacked, boolean bed) {
        for (int y = stacked ? 2 : 0; y >= 0; y--) {
            h.setBlock(at.above(y), Blocks.AIR);
        }
        if (bed) {
            h.setBlock(at.below(), Blocks.AIR);
            h.setBlock(at.below(), PlanterBedModule.BED.get());
            ((PlanterBedBlockEntity) h.getBlockEntity(at.below())).setSoil(soil);
        } else {
            h.setBlock(at.below(), soil);
        }
        for (int y = 0; y < (stacked ? plant.value().height() : 1); y++) { // tall plants need trellis on trellis
            h.setBlock(at.above(y), CropModule.TIMBER_TRELLIS.get());
        }
        CropBlockEntity crop = ((CropBlockEntity) h.getBlockEntity(at));
        crop.plant().set(Genome.base(plant), plant.value().matureStage(), true);
        return crop;
    }

    private static int lowest(Genome g) {
        return CoreModule.STATS.getEntries().stream().mapToInt(s -> Genetics.expressed(g, s.getKey())).min().orElse(0);
    }

    private static int total(Genome g) {
        return CoreModule.STATS.getEntries().stream().mapToInt(s -> Genetics.expressed(g, s.getKey())).sum();
    }

    private static Holder<Plant> wheat(GameTestHelper h) {
        return h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.PLANT)
                .getHolderOrThrow(ResourceKey.create(CultivarRegistries.PLANT, ResourceLocation.withDefaultNamespace("wheat")));
    }

    /** By hand: frames between parents on farmland. Each better child replaces the weakest parent at once. */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "breeding_run")
    public static void trellisesTakeALineToTheTop(GameTestHelper h) {
        double one = byHand(h, 1, 1), four = byHand(h, 4, 1);
        byHand(h, 1, 8);
        byHand(h, 4, 8);
        h.assertTrue(one < 60 && four < one, "all stats 10 by hand within 60 h: " + one + " h with one frame, " + four + " h with four");
        h.succeed();
    }

    private static Genome level(GameTestHelper h, int value) {
        return FrameTests.level(wheat(h), value);
    }

    private static double byHand(GameTestHelper h, int frames, int from) {
        var level = h.getLevel();
        List<Double> half = new ArrayList<>(), full = new ArrayList<>();
        // A checkerboard: every frame touches parents.
        List<BlockPos> frameSpots = frames == 1 ? List.of(new BlockPos(2, 1, 2))
                : List.of(new BlockPos(2, 1, 1), new BlockPos(1, 1, 2), new BlockPos(3, 1, 2), new BlockPos(2, 1, 3));
        List<BlockPos> parentSpots = frames == 1 ? List.of(new BlockPos(1, 1, 2), new BlockPos(3, 1, 2))
                : List.of(new BlockPos(1, 1, 1), new BlockPos(3, 1, 1), new BlockPos(2, 1, 2), new BlockPos(1, 1, 3), new BlockPos(3, 1, 3));
        for (int run = 0; run < 15; run++) {
            List<CropBlockEntity> parents = new ArrayList<>(), crosses = new ArrayList<>();
            for (BlockPos p : parentSpots) {
                parents.add(put(h, p, handSoils().getFirst(), wheat(h), false, false));
                parents.getLast().plant().set(level(h, from), 0, true);
            }
            for (BlockPos p : frameSpots) {
                crosses.add(put(h, p, handSoils().getFirst(), wheat(h), false, false));
                crosses.getLast().uproot();
                rearm(h, crosses.getLast());
            }
            int ticks = 0;
            double halfAt = -1;
            while (parents.stream().mapToInt(p -> lowest(p.genome())).max().orElse(0) < 10 && ticks < 20_000) {
                ticks++;
                // Light is a matter for the other test: here every plant stands in full sun.
                parents.forEach(p -> p.plant().tickGrowth(level.getRandom(), true));
                for (CropBlockEntity crop : crosses) {
                    crop.randomTick(level, level.getRandom());
                    if (!crop.hasPlant()) {
                        continue;
                    }
                    Genome child = crop.genome();
                    crop.uproot();
                    rearm(h, crop);
                    CropBlockEntity worst = parents.stream().min(Comparator.comparingInt(p -> total(p.genome()))).orElseThrow();
                    if (total(child) > total(worst.genome())) {
                        worst.plant().set(child, 0, true);
                    }
                }
                if (halfAt < 0 && parents.stream().anyMatch(p -> lowest(p.genome()) >= 5)) {
                    halfAt = ticks * MINUTES / 60;
                }
            }
            half.add(halfAt);
            full.add(ticks * MINUTES / 60);
        }
        report("by hand, %d frame(s), from all " + from + ": all stats 5 in %.1f h, all 10 in %.1f h (median of 15; real hours of play)", frames, median(half), median(full));
        return median(full);
    }

    private static void rearm(GameTestHelper h, CropBlockEntity crop) {
        h.getLevel().setBlock(crop.getBlockPos(), crop.getBlockState().setValue(TrellisBlock.CROSS, true), Block.UPDATE_ALL);
    }

    private static double median(List<Double> values) {
        Collections.sort(values);
        return values.get(values.size() / 2);
    }

    /** A 3x3 of watered Planter Beds in Breed mode, from four plain seeds, at 32 and 256 RPM. */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "breeding_run")
    public static void planterBedsTakeALineToTheTop(GameTestHelper h) {
        double slow = byBeds(h, 32), fast = byBeds(h, 256);
        h.assertTrue(slow < 60 && fast < slow, "beds reach their limit: " + slow + " h at 32 RPM, " + fast + " h at 256 RPM");
        h.succeed();
    }

    private static double byBeds(GameTestHelper h, int rpm) {
        var level = h.getLevel();
        List<Double> half = new ArrayList<>(), full = new ArrayList<>();
        for (int run = 0; run < 5; run++) {
            List<PlanterBedBlockEntity> beds = new ArrayList<>();
            for (BlockPos p : BlockPos.betweenClosed(1, 1, 1, 3, 1, 3)) {
                h.setBlock(p.above(), Blocks.AIR);
                h.setBlock(p, Blocks.AIR);
                h.setBlock(p, PlanterBedModule.BED.get());
                PlanterBedBlockEntity bed = ((PlanterBedBlockEntity) h.getBlockEntity(p.immutable()));
                bed.setSoil(Blocks.FARMLAND.defaultBlockState());
                bed.inventory.setStackInSlot(PlanterBedBlockEntity.TRELLIS, new ItemStack(CropModule.TIMBER_TRELLIS.get(), 4));
                beds.add(bed);
            }
            beds.getFirst().setPlotMode(BedMode.BREED);
            beds.getFirst().inventory.setStackInSlot(PlanterBedBlockEntity.SEEDS, CultivarSeedItem.of(Genome.base(wheat(h))).copyWithCount(8));
            double halfAt = -1;
            int cycles = 0;
            int cyclesPerTick = (int) Math.round(CYCLES * PlanterBedBlockEntity.workSpeed(rpm, true));
            int best = 1, target = com.kragnoth.cultivar.core.config.CultivarServerConfig.BED_BREED_MAX_STAT.get();
            while (best < target && cycles < 4000 * cyclesPerTick) {
                cycles++;
                for (PlanterBedBlockEntity bed : beds) {
                    bed.work(level, true);
                    if (level.getRandom().nextInt(cyclesPerTick) == 0 && level.getBlockEntity(bed.getBlockPos().above()) instanceof CropBlockEntity crop) {
                        crop.randomTick(level, level.getRandom());
                    }
                    for (int i = PlanterBedBlockEntity.OUT_START; i < PlanterBedBlockEntity.SLOTS; i++) {
                        bed.inventory.setStackInSlot(i, ItemStack.EMPTY); // pipes carry the rejects off
                    }
                    if (level.getBlockEntity(bed.getBlockPos().above()) instanceof CropBlockEntity crop && crop.hasPlant()) {
                        best = Math.max(best, lowest(crop.genome()));
                    }
                }
                if (halfAt < 0 && best >= 5) {
                    halfAt = cycles * MINUTES / 60 / cyclesPerTick;
                }
            }
            half.add(halfAt);
            full.add(cycles * MINUTES / 60 / cyclesPerTick);
        }
        report("3x3 Planter Beds at %d RPM: all stats 5 in %.1f h, at their limit (8) in %.1f h (median of 5; real hours)", rpm, median(half), median(full));
        return median(full);
    }
}
