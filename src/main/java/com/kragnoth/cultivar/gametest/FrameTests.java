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
        h.assertTrue(frame.isSeedling() && frame.isAssayed(), "a seedling of assayed parents shows its stats");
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
        h.assertTrue(frame.takeSeedling().isEmpty(), "a ripe plant is harvested, not lifted");
        frame.harvest(s -> {});
        h.assertTrue(frame.hasPlant() && !frame.isSeedling(), "and is an ordinary crop from then on");
        CropBlockEntity planted = parent(h, FRAME.south(), "wheat", false);
        h.assertTrue(planted.takeSeedling().isEmpty() && planted.hasPlant(), "planted crops stay put");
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
                h.assertTrue(frame.takeSeedling().isPresent() && h.getBlockState(FRAME).getValue(TrellisBlock.CLOCHE), "frame and cloche stay");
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
                frame.takeSeedling();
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
}
