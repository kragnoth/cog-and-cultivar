package com.kragnoth.cultivar.gametest;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.AllelePair;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.bed.PlanterBedBlockEntity;
import com.kragnoth.cultivar.content.bed.PlanterBedModule;
import com.kragnoth.cultivar.content.cloche.ClocheModule;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.condition.CropLight;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CropInfo;
import com.kragnoth.cultivar.content.crop.CropModule;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.kragnoth.cultivar.content.tools.ToolsModule;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Grafting frames by hand: waiting for a second parent, taking seedlings, cloches, readouts, and the Planter Bed's limit. */
@GameTestHolder(com.kragnoth.cultivar.Cultivar.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FrameTests {
    private static final BlockPos FRAME = new BlockPos(2, 1, 2);

    private FrameTests() {}

    private static Holder<Plant> plant(GameTestHelper h, String id) {
        return h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.PLANT)
                .getHolderOrThrow(ResourceKey.create(CultivarRegistries.PLANT, ResourceLocation.withDefaultNamespace(id)));
    }

    /** A plant with every stat at {@code value}. */
    static Genome level(Holder<Plant> plant, int value) {
        Genome genome = Genome.base(plant);
        for (var stat : CoreModule.STATS.getEntries()) {
            genome = genome.with(stat.getKey(), AllelePair.of(value, value));
        }
        return genome;
    }

    private static CropBlockEntity trellis(GameTestHelper h, BlockPos at, boolean frame) {
        h.setBlock(at.below(), Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7));
        h.setBlock(at, CropModule.TIMBER_TRELLIS.get().defaultBlockState().setValue(TrellisBlock.CROSS, frame));
        return ((CropBlockEntity) h.getBlockEntity(at));
    }

    private static CropBlockEntity parent(GameTestHelper h, BlockPos at, String id, boolean ripe) {
        CropBlockEntity crop = trellis(h, at, false);
        Holder<Plant> plant = plant(h, id);
        crop.plant().set(Genome.base(plant), ripe ? plant.value().matureStage() : 0, true);
        return crop;
    }

    private static void breed(GameTestHelper h, CropBlockEntity frame, int tries) {
        for (int i = 0; i < tries && !frame.hasPlant(); i++) {
            frame.randomTick(h.getLevel(), h.getLevel().getRandom());
        }
    }

    /** One ripe parent and one still growing: no copy. Once both are ripe, or the other is gone, it carries on. */
    @GameTest(template = "empty")
    public static void frameWaitsForTheSecondParent(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        parent(h, FRAME.west(), "wheat", true);
        CropBlockEntity potato = parent(h, FRAME.east(), "potato", false);
        h.runAfterDelay(20, () -> { // light settles
            breed(h, frame, 2000);
            h.assertTrue(!frame.hasPlant(), "it waited for the potato");
            potato.uproot();
            breed(h, frame, 2000);
            h.assertTrue(frame.hasPlant(), "alone, the wheat spreads a copy");
            h.succeed();
        });
    }

    /** A click takes the seedling's seed (stats known, both parents were) and the frame is ready again; a satchel bags it. */
    @GameTest(template = "empty")
    public static void seedlingsComeOffWithAClick(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        parent(h, FRAME.west(), "wheat", true);
        parent(h, FRAME.east(), "wheat", true);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        breed(h, frame, 2000);
        h.assertTrue(frame.isSeedling() && frame.statsKnown(), "a seedling of known parents shows its stats");
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(FRAME)), Direction.NORTH, h.absolutePos(FRAME), false);
        h.getBlockState(FRAME).useWithoutItem(h.getLevel(), player, hit);
        h.assertTrue(frame.isCross() && !frame.hasPlant(), "the frame is set again");
        h.assertItemEntityPresent(CropModule.SEED.get(), FRAME, 2);

        breed(h, frame, 2000);
        ItemStack satchel = new ItemStack(ToolsModule.SEED_SATCHEL.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, satchel);
        satchel.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        h.assertTrue(frame.isCross() && satchel.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 1, "the satchel took the seed");

        breed(h, frame, 2000);
        frame.plant().setStage(frame.plant().species().matureStage());
        int[] picked = {0};
        h.assertTrue(frame.takeSeedling(s -> picked[0]++).isPresent() && picked[0] > 0 && frame.isCross(), "a ripe one is harvested and lifted");
        breed(h, frame, 2000);
        frame.plant().setStage(frame.plant().species().matureStage());
        frame.harvest(s -> {});
        h.assertTrue(frame.hasPlant() && !frame.isSeedling(), "and is an ordinary crop from then on");
        CropBlockEntity planted = parent(h, FRAME.south(), "wheat", false);
        h.assertTrue(planted.takeSeedling(s -> {}).isEmpty() && planted.hasPlant(), "planted crops stay put");
        h.succeed();
    }

    /** A Shade Cloche goes on a frame, darkens only the frame, and stays on when a seedling is taken. */
    @GameTest(template = "empty")
    public static void framesTakeCloches(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        parent(h, FRAME.west(), "potato", true);
        parent(h, FRAME.east(), "beetroot", true);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        ItemStack cloche = new ItemStack(ClocheModule.SHADE_CLOCHE.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, cloche);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(FRAME)), Direction.UP, h.absolutePos(FRAME), false);
        h.runAfterDelay(20, () -> {
            cloche.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            h.assertTrue(h.getBlockState(FRAME).getValue(TrellisBlock.CLOCHE) && frame.isCross(), "the cloche is on the frame");
            h.assertTrue(CropLight.at(h.getLevel(), h.absolutePos(FRAME)) <= 3, "the frame is in shade");
            boolean mushroom = false;
            for (int i = 0; i < 300 && !mushroom; i++) {
                breed(h, frame, 2000);
                h.assertTrue(!frame.genome().species().is(plant(h, "carrot").unwrapKey().orElseThrow()), "no carrots in the shade");
                mushroom = frame.genome().species().is(plant(h, "brown_mushroom").unwrapKey().orElseThrow());
                h.assertTrue(frame.takeSeedling(s -> {}).isPresent() && h.getBlockState(FRAME).getValue(TrellisBlock.CLOCHE), "frame and cloche stay");
            }
            h.assertTrue(mushroom, "potato and beetroot give a mushroom in the shade");
            h.succeed();
        });
    }

    /** Planter Beds stop raising stats at 8, but keep and copy better ones. */
    @GameTest(template = "empty")
    public static void planterBedsStopShortOfTheTop(GameTestHelper h) {
        for (int start : new int[] {8, 10}) {
            for (BlockPos p : new BlockPos[] {FRAME, FRAME.west(), FRAME.east()}) {
                h.setBlock(p, Blocks.AIR);
                h.setBlock(p.below(), PlanterBedModule.BED.get());
                ((PlanterBedBlockEntity) h.getBlockEntity(p.below())).setSoil(Blocks.FARMLAND.defaultBlockState());
                h.setBlock(p, CropModule.TIMBER_TRELLIS.get().defaultBlockState().setValue(TrellisBlock.CROSS, p.equals(FRAME)));
            }
            Holder<Plant> wheat = plant(h, "wheat");
            for (BlockPos p : new BlockPos[] {FRAME.west(), FRAME.east()}) {
                ((CropBlockEntity) h.getBlockEntity(p)).plant().set(level(wheat, start), wheat.value().matureStage(), true);
            }
            CropBlockEntity frame = ((CropBlockEntity) h.getBlockEntity(FRAME));
            int best = 0;
            for (int i = 0; i < 200; i++) {
                breed(h, frame, 2000);
                Genome child = frame.genome();
                best = Math.max(best, CoreModule.STATS.getEntries().stream().mapToInt(s -> Genetics.expressed(child, s.getKey())).max().orElse(0));
                frame.takeSeedling(s -> {});
            }
            h.assertTrue(best == start, "from " + start + " the best on beds is " + start + ", got " + best);
        }
        h.succeed();
    }

    /** The readout names nothing this player doesn't know, lists what blocks each cross, and spots crops on bare soil. */
    @GameTest(template = "empty")
    public static void frameReadoutSeparatesCrosses(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        parent(h, FRAME.west(), "potato", true);
        parent(h, FRAME.east(), "beetroot", true);
        h.runAfterDelay(20, () -> {
            var lines = CropInfo.lines(frame);
            h.assertTrue(lines.stream().anyMatch(l -> ReadoutTests.hasKey(java.util.List.of(l), "cultivar.cross.possible"))
                    && ReadoutTests.hasKey(lines, "cultivar.cross.not_here") && !ReadoutTests.hasKey(lines, "cultivar.cross.can_give"),
                    "bright: one cross possible, one blocked, neither named");
            h.succeed();
        });
    }

    /** Two 8s hiding 1s: children stay at 7 or more, and the hidden value only shows once assayed. */
    @GameTest(template = "empty")
    public static void statsNeverFallFar(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        Genome mixed = Genome.base(plant(h, "wheat"));
        for (var stat : CoreModule.STATS.getEntries()) {
            mixed = mixed.with(stat.getKey(), AllelePair.of(8, 1));
        }
        for (BlockPos p : new BlockPos[] {FRAME.west(), FRAME.east()}) {
            CropBlockEntity parent = parent(h, p, "wheat", true);
            parent.plant().set(mixed, 7, false);
            parent.plant().setSeen(true);
        }
        for (int i = 0; i < 300; i++) {
            breed(h, frame, 2000);
            for (var stat : CoreModule.STATS.getEntries()) {
                int value = Genetics.expressed(frame.genome(), stat.getKey());
                h.assertTrue(value >= 7, "two 8s gave a " + value);
            }
            h.assertTrue(frame.statsKnown() && (!frame.isAssayed() || frame.genome().equals(mixed)), "seen, not assayed");
            frame.takeSeedling(s -> {});
        }
        var gain = CoreModule.GAIN.getKey();
        h.assertTrue(Genetics.describe(mixed, gain, true).getString().contains("1") && !Genetics.describe(mixed, gain, false).getString().contains("1"),
                "only an assay shows the hidden 1");
        ItemStack seen = com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(mixed, false, true);
        h.assertTrue(com.kragnoth.cultivar.content.assay.AssayingEngineBlockEntity.isAssayable(seen)
                && com.kragnoth.cultivar.content.crop.CultivarSeedItem.statsVisible(seen), "a seed with visible stats still goes in an Assayer");
        ItemStack satchel = new ItemStack(ToolsModule.SEED_SATCHEL.get());
        com.kragnoth.cultivar.content.tools.SeedSatchelItem.insert(satchel, seen.copy());
        h.assertTrue(ItemStack.isSameItemSameComponents(seen, com.kragnoth.cultivar.content.tools.SeedSatchelItem.takeOne(satchel).orElseThrow()), "a satchel keeps that");
        var key = com.kragnoth.cultivar.content.vault.VaultStorage.keyOf(seen);
        h.assertTrue(key != null && key.known() && !key.assayed(), "so does a vault");
        h.succeed();
    }

    /** A better seed clicked onto a crop replaces it and the old one comes back; a worse, unknown or other seed does nothing. */
    @GameTest(template = "empty")
    public static void betterSeedsSwapIn(GameTestHelper h) {
        CropBlockEntity crop = parent(h, FRAME, "wheat", true);
        Holder<Plant> wheat = plant(h, "wheat");
        crop.plant().set(level(wheat, 4), 7, true);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(FRAME)), Direction.NORTH, h.absolutePos(FRAME), false);
        for (ItemStack no : new ItemStack[] {com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(level(wheat, 3), true),
                com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(level(wheat, 6), false),
                com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(level(plant(h, "potato"), 6), true)}) {
            h.assertTrue(!crop.improvesOn(no), "not an upgrade");
        }
        ItemStack better = com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(level(wheat, 6), false, true).copyWithCount(2);
        player.setItemInHand(InteractionHand.MAIN_HAND, better);
        h.getBlockState(FRAME).useItemOn(better, h.getLevel(), player, InteractionHand.MAIN_HAND, hit);
        h.assertTrue(crop.genome().equals(level(wheat, 6)) && crop.stage() == 0 && better.getCount() == 1 && crop.statsKnown(), "swapped in one click");
        h.assertItemEntityPresent(CropModule.SEED.get(), FRAME, 2);
        h.succeed();
    }

    /** Two ripe wheats wait for a growing beetroot, and a tall plant short of trellis is waited for and named. */
    @GameTest(template = "empty")
    public static void frameWaitsForADifferentParent(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        parent(h, FRAME.west(), "wheat", true);
        parent(h, FRAME.north(), "wheat", true);
        CropBlockEntity cane = parent(h, FRAME.east(), "sugar_cane", false);
        h.runAfterDelay(20, () -> {
            breed(h, frame, 2000);
            h.assertTrue(!frame.hasPlant() && ReadoutTests.hasKey(CropInfo.lines(frame), "cultivar.cross.needs_height"), "it waits, and says the cane needs trellises");
            cane.plant().set(Genome.base(plant(h, "wheat")), 0, true);
            breed(h, frame, 2000);
            h.assertTrue(frame.hasPlant(), "a third wheat is nothing to wait for");
            h.succeed();
        });
    }

    /** Keep best: beaten seeds go, trade-offs and unknown ones stay. */
    @GameTest(template = "empty")
    public static void satchelKeepsTheBest(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat");
        Genome five = level(wheat, 5), six = level(wheat, 6), odd = level(wheat, 3).with(CoreModule.GAIN.getKey(), AllelePair.of(9, 9));
        Genome hidden = six.with(CoreModule.GAIN.getKey(), AllelePair.of(6, 2));
        var in = java.util.List.of(entry(five, true), entry(six, true), entry(odd, true), entry(hidden, true), entry(level(wheat, 1), false));
        var kept = com.kragnoth.cultivar.content.tools.SeedSatchelItem.keepBest(in);
        h.assertTrue(kept.equals(java.util.List.of(in.get(1), in.get(2), in.get(4))), "kept " + kept.size());
        h.succeed();
    }

    private static com.kragnoth.cultivar.content.tools.SeedSatchelItem.Entry entry(Genome genome, boolean assayed) {
        return new com.kragnoth.cultivar.content.tools.SeedSatchelItem.Entry(genome, 2, assayed);
    }

    /** Fertilizer and Trial Beds hurry an ore bloom's seeds and breeding, not its diamonds, even if it is moved. Other crops give all. */
    @GameTest(template = "empty")
    public static void gemsNeedNaturalGrowth(GameTestHelper h) {
        CropBlockEntity crop = trellis(h, FRAME, false);
        Genome briar = level(h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.PLANT).getHolderOrThrow(ResourceKey.create(CultivarRegistries.PLANT, com.kragnoth.cultivar.Cultivar.id("diamond_briar"))), 10);
        var bone = com.kragnoth.cultivar.content.core.lookup.FertilizerLookup.forItem(h.getLevel(), new ItemStack(net.minecraft.world.item.Items.BONE_MEAL)).orElseThrow();
        int[] got = new int[4]; // diamonds: fertilized, moved, trial bed, natural
        int[] meal = new int[1];
        for (int i = 0; i < 400; i++) {
            for (int way = 0; way < 4; way++) {
                int w = way;
                crop.plant().set(briar, way == 3 ? 3 : 0, true);
                for (int n = 0; n < 200 && way < 3 && !crop.isMature(); n++) {
                    if (way == 2) {
                        crop.plant().tickGrowth(h.getLevel().getRandom(), true);
                    } else {
                        crop.plant().fertilize(bone, true);
                    }
                }
                h.assertTrue(crop.isMature(), "ripe");
                if (way == 1) {
                    var held = crop.uproot().orElseThrow();
                    crop.plant(held.genome(), held.stage());
                    crop.plant().setForced(held.forced());
                }
                crop.harvest(s -> {
                    if (s.is(net.minecraft.world.item.Items.DIAMOND)) {
                        got[w] += s.getCount();
                    } else if (w == 0) {
                        meal[0] += s.getCount();
                    }
                });
            }
        }
        h.assertTrue(got[0] == 0 && got[1] == 0 && got[2] == 0, "no diamonds from forced growth: " + java.util.Arrays.toString(got));
        h.assertTrue(got[3] > 20 && got[3] < 90, "about 48 from 400 natural harvests: " + got[3]);
        h.assertTrue(meal[0] == 1600, "everything else as usual: " + meal[0]);
        crop.plant().set(briar, 1, true); // one stage by itself, two by bone meal
        crop.plant().fertilize(bone, true);
        h.assertTrue(crop.isMature() && Math.abs(crop.plant().naturalShare() - 1 / 3.0) < 1e-6, "a third: " + crop.plant().naturalShare());
        crop.harvest(s -> {});
        h.assertTrue(crop.plant().naturalShare() == 1, "the next growth starts clean");
        h.succeed();
    }

    /** Bone meal on a frame with nothing to try is not used up. */
    @GameTest(template = "empty")
    public static void framesDontWasteBoneMeal(GameTestHelper h) {
        CropBlockEntity frame = trellis(h, FRAME, true);
        var bone = com.kragnoth.cultivar.content.core.lookup.FertilizerLookup.forItem(h.getLevel(), new ItemStack(net.minecraft.world.item.Items.BONE_MEAL)).orElseThrow();
        h.assertTrue(!frame.fertilize(h.getLevel(), h.getLevel().getRandom(), bone), "no parents: kept");
        parent(h, FRAME.west(), "wheat", true);
        CropBlockEntity potato = parent(h, FRAME.east(), "potato", false);
        h.assertTrue(!frame.fertilize(h.getLevel(), h.getLevel().getRandom(), bone), "waiting for the potato: kept");
        potato.plant().setStage(7);
        h.assertTrue(frame.fertilize(h.getLevel(), h.getLevel().getRandom(), bone), "both ripe: one attempt, one bone meal");
        h.succeed();
    }

    /** Right-clicking with a Seed Satchel on a slot that takes nothing, or gives nothing up, neither loses nor copies seeds. */
    @GameTest(template = "empty")
    public static void satchelRespectsSlots(GameTestHelper h) {
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        ItemStack satchel = new ItemStack(ToolsModule.SEED_SATCHEL.get());
        ItemStack seeds = com.kragnoth.cultivar.content.crop.CultivarSeedItem.of(level(plant(h, "wheat"), 5), true).copyWithCount(5);
        com.kragnoth.cultivar.content.tools.SeedSatchelItem.insert(satchel, seeds);
        var box = new net.minecraft.world.SimpleContainer(2);
        var closed = new net.minecraft.world.inventory.Slot(box, 0, 0, 0) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return false;
            }

            @Override
            public boolean mayPickup(Player who) {
                return false;
            }
        };
        var right = net.minecraft.world.inventory.ClickAction.SECONDARY;
        satchel.overrideStackedOnOther(closed, right, player);
        h.assertTrue(satchel.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 5, "no seed lost to a slot that takes none");
        box.setItem(0, seeds.copy());
        satchel.overrideStackedOnOther(closed, right, player);
        h.assertTrue(satchel.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 5 && box.getItem(0).getCount() == 5, "no seed copied from a locked slot");
        var open = new net.minecraft.world.inventory.Slot(box, 1, 0, 0);
        box.setItem(1, seeds.copy());
        satchel.overrideStackedOnOther(open, right, player);
        h.assertTrue(satchel.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 10 && box.getItem(1).isEmpty(), "an ordinary slot still empties into it");
        h.succeed();
    }

    /** Overlapping sprinklers all speed a plant up, but only one of them grows metals and gems. Cuttings' head start doesn't either. */
    @GameTest(template = "empty")
    public static void onlyOneSprinklerGrowsGems(GameTestHelper h) {
        CropBlockEntity crop = trellis(h, FRAME, false);
        Genome briar = level(h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.PLANT).getHolderOrThrow(ResourceKey.create(CultivarRegistries.PLANT,
                com.kragnoth.cultivar.Cultivar.id("diamond_briar"))), 10);
        var level = h.getLevel();
        BlockPos one = h.absolutePos(FRAME.above(3)), two = one.east();
        double[] share = new double[2];
        for (int extra = 0; extra < 2; extra++) {
            for (int i = 0; i < 40; i++) {
                crop.plant().set(briar, 0, true);
                for (int n = 0; n < 4000 && !crop.isMature(); n++) {
                    if (extra == 0 || n % 10 == 0) {
                        h.assertTrue(crop.plant().isMainSprinkler(one, level.getGameTime()), "the first keeps its place");
                        crop.randomTick(level, level.getRandom());
                    } else {
                        h.assertTrue(!crop.plant().isMainSprinkler(two, level.getGameTime()), "the second is extra");
                        crop.plant().hurry(() -> crop.randomTick(level, level.getRandom()));
                    }
                }
                h.assertTrue(crop.isMature(), "both grow it: " + crop.stage());
                share[extra] += crop.plant().naturalShare() / 40;
            }
        }
        h.assertTrue(share[0] > 0.999 && share[1] < 0.5, "one gives all, nine extra give little: " + share[0] + ", " + share[1]);
        h.assertTrue(crop.plant().isMainSprinkler(two, level.getGameTime() + 5000), "another takes over once the first stops");

        crop.uproot();
        ItemStack cutting = com.kragnoth.cultivar.content.tools.CuttingItem.of(briar);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, cutting);
        BlockPos at = h.absolutePos(FRAME);
        cutting.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.NORTH, at, false)));
        h.assertTrue(crop.hasPlant() && crop.stage() == 1 && crop.plant().forced() == 1, "a cutting starts at stage 1, not by growing");
        h.succeed();
    }

    /** A Trial Bed clearing away a plant someone set on it drops its seed; its own stock it just clears. */
    @GameTest(template = "empty")
    public static void trialBedsGiveBackYourPlant(GameTestHelper h) {
        BlockPos bed = new BlockPos(2, 1, 2);
        if (((h.absolutePos(bed).getX() + h.absolutePos(bed).getZ()) & 1) == 0) {
            bed = bed.east(); // a frame square, which clears at once
        }
        h.setBlock(bed, com.kragnoth.cultivar.content.trial.TrialModule.TRIAL_BED.get());
        h.setBlock(bed.above(), CropModule.TIMBER_TRELLIS.get());
        CropBlockEntity crop = (CropBlockEntity) h.getBlockEntity(bed.above());
        Genome mine = level(plant(h, "wheat"), 10);
        crop.plant(mine);
        var machine = (com.kragnoth.cultivar.content.trial.TrialBedBlockEntity) h.getBlockEntity(bed);
        machine.work(h.getLevel(), h.getLevel().getRandom());
        h.assertTrue(!crop.hasPlant(), "cleared for the trial");
        var drops = h.getEntities(net.minecraft.world.entity.EntityType.ITEM, bed.above(), 2);
        h.assertTrue(drops.size() == 1 && mine.equals(drops.getFirst().getItem().get(CoreModule.GENOME.get())), "its seed dropped: " + drops.size());
        h.succeed();
    }
}
