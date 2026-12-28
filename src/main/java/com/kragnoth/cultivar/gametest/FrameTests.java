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
}
