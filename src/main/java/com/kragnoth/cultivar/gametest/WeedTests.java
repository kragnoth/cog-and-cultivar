package com.kragnoth.cultivar.gametest;

import java.util.ArrayList;
import java.util.List;
import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.influence.InfluenceEffects;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CropModule;
import com.kragnoth.cultivar.content.field.FieldCropBlockEntity;
import com.kragnoth.cultivar.content.field.FieldCropModule;
import com.kragnoth.cultivar.content.tools.SeedSatchelItem;
import com.kragnoth.cultivar.content.tools.ToolsModule;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Lucky weeds: rare, harmless, worth picking, movable, and kept off by Weedbane. Also seeds from hand harvests. */
@GameTestHolder(com.kragnoth.cultivar.Cultivar.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WeedTests {
    private WeedTests() {}

    private static Holder<Plant> wheat(GameTestHelper h) {
        return h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.PLANT)
                .getHolderOrThrow(ResourceKey.create(CultivarRegistries.PLANT, ResourceLocation.withDefaultNamespace("wheat")));
    }

    private static Holder<Weed> weed(GameTestHelper h, String id) {
        return h.getLevel().registryAccess().registryOrThrow(CultivarRegistries.WEED)
                .getHolderOrThrow(ResourceKey.create(CultivarRegistries.WEED, Cultivar.id(id)));
    }

    private static void farmland(GameTestHelper h, BlockPos at) {
        h.setBlock(at, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7));
    }

    private static FieldCropBlockEntity field(GameTestHelper h, BlockPos at, int stage) {
        farmland(h, at.below());
        h.setBlock(at, FieldCropModule.FIELD_CROP.get());
        FieldCropBlockEntity crop = ((FieldCropBlockEntity) h.getBlockEntity(at));
        crop.plant().set(Genome.base(wheat(h)), stage, true);
        return crop;
    }

    private static CropBlockEntity trellis(GameTestHelper h, BlockPos at) {
        farmland(h, at.below());
        h.setBlock(at, CropModule.TIMBER_TRELLIS.get());
        return ((CropBlockEntity) h.getBlockEntity(at));
    }

    private static BlockHitResult hit(GameTestHelper h, BlockPos at) {
        return new BlockHitResult(Vec3.atCenterOf(h.absolutePos(at)), Direction.UP, h.absolutePos(at), false);
    }

    private static void use(GameTestHelper h, Player player, ItemStack stack, BlockPos at) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit(h, at)));
    }

    private static void click(GameTestHelper h, Player player, BlockPos at) {
        h.getBlockState(at).useWithoutItem(h.getLevel(), player, hit(h, at));
    }

    /** Rare, on bare soil as on a trellis; and never with Weedbane. */
    @GameTest(template = "empty")
    public static void weedsAreRareEverywhere(GameTestHelper h) {
        var level = h.getLevel();
        var field = field(h, new BlockPos(1, 1, 1), 3).plant();
        var trellis = trellis(h, new BlockPos(4, 1, 1)).plant();
        for (var plant : List.of(field, trellis)) {
            int found = 0;
            for (int i = 0; i < 100_000; i++) {
                plant.tickWeeds(level, level.getRandom(), InfluenceEffects.NONE);
                if (plant.weed() != null) {
                    found++;
                    plant.setWeed(null, 0);
                }
            }
            h.assertTrue(found > 20 && found < 90, "about 50 weeds in 100,000 random ticks, got " + found);
            plant.setWarded(true);
            for (int i = 0; i < 20_000; i++) {
                plant.tickWeeds(level, level.getRandom(), InfluenceEffects.NONE);
            }
            h.assertTrue(plant.weed() == null, "Weedbane keeps weeds away");
        }
        h.succeed();
    }

    /** A weed ripens beside a crop without costing it anything, and picking it leaves the crop alone. */
    @GameTest(template = "empty")
    public static void weedsDoNoHarm(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos at = new BlockPos(1, 1, 1);
        FieldCropBlockEntity crop = field(h, at, 3);
        crop.plant().setWeed(weed(h, "sour_moss"), 0);
        for (int i = 0; i < 2000; i++) {
            crop.plant().tickWeeds(level, level.getRandom(), InfluenceEffects.NONE);
        }
        h.assertTrue(crop.plant().hasRipeWeed() && crop.stage() == 3, "the weed ripened, the crop kept its growth");
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        click(h, player, at);
        h.assertTrue(crop.plant().weed() == null && crop.stage() == 3 && crop.plant().hasPlant(), "picked, and gone from beside the crop");
        h.assertItemEntityPresent(Items.GLOW_BERRIES, at, 2);
        h.succeed();
    }

    /** The spade moves a weed to a trellis of its own, where it grows back after every picking. */
    @GameTest(template = "empty")
    public static void spadeGivesAWeedItsOwnTrellis(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos from = new BlockPos(1, 1, 1), to = new BlockPos(4, 1, 1);
        FieldCropBlockEntity crop = field(h, from, 5);
        crop.plant().setWeed(weed(h, "bog_rot"), 2);
        CropBlockEntity own = trellis(h, to);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        ItemStack spade = new ItemStack(ToolsModule.TRANSPLANTING_SPADE.get());
        use(h, player, spade, from);
        h.assertTrue(crop.plant().weed() == null && crop.stage() == 5 && spade.has(ToolsModule.SPADE_WEED.get()), "lifted off the crop unharmed");
        use(h, player, spade, from);
        h.assertTrue(crop.plant().hasPlant(), "a full spade doesn't lift the crop too");
        use(h, player, spade, to);
        h.assertTrue(own.weed() != null && own.plant().weedStage() == 2 && !spade.has(ToolsModule.SPADE_WEED.get()), "set down as it was");
        for (int i = 0; i < 1000; i++) {
            own.plant().tickWeeds(level, level.getRandom(), InfluenceEffects.NONE);
        }
        List<ItemStack> drops = new ArrayList<>();
        CropModule.TIMBER_TRELLIS.get().harvestInPlace(level, h.absolutePos(to), drops::add);
        h.assertTrue(drops.stream().anyMatch(s -> s.is(Items.SLIME_BALL) && s.getCount() >= 6), "a harvester picks it: " + drops);
        h.assertTrue(own.weed() != null && own.plant().weedStage() == 0, "and it grows again");

        var tag = own.saveWithFullMetadata(level.registryAccess());
        var loaded = net.minecraft.world.level.block.entity.BlockEntity.loadStatic(own.getBlockPos(), own.getBlockState(), tag, level.registryAccess());
        h.assertTrue(loaded instanceof CropBlockEntity c && c.weed() != null && c.weed().is(Cultivar.id("bog_rot")), "saved with the world");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void weedbaneHasARecipe(GameTestHelper h) {
        h.assertTrue(h.getLevel().getRecipeManager().byKey(Cultivar.id("weedbane")).isPresent(), "the Weedbane recipe loads");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void weedbaneDustsNineSpots(GameTestHelper h) {
        CropBlockEntity near = trellis(h, new BlockPos(2, 1, 1)), far = trellis(h, new BlockPos(5, 1, 1));
        FieldCropBlockEntity mid = field(h, new BlockPos(1, 1, 1), 2);
        mid.plant().setWeed(weed(h, "rust_rot"), 1);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        ItemStack bane = new ItemStack(ToolsModule.WEEDBANE.get(), 4);
        use(h, player, bane, new BlockPos(1, 1, 1));
        h.assertTrue(near.plant().isWarded() && mid.plant().isWarded() && !far.plant().isWarded(), "the 3x3 is dusted");
        h.assertTrue(mid.plant().weed() != null && bane.getCount() == 3, "a weed already there stays; one powder spent");
        use(h, player, bane, new BlockPos(1, 1, 1));
        h.assertTrue(bane.getCount() == 3, "nothing left to dust, nothing spent");
        h.succeed();
    }

    /** Right-click harvest gives the crop and vanilla-like seeds, by Strength; a satchel in either hand takes them. */
    @GameTest(template = "empty")
    public static void handHarvestGivesSeeds(GameTestHelper h) {
        int ripe = wheat(h).value().matureStage();
        BlockPos a = new BlockPos(1, 1, 1), b = new BlockPos(4, 1, 1), c = new BlockPos(1, 1, 5);
        var stats = new java.util.HashMap<>(Genome.base(wheat(h)).stats());
        var strength = com.kragnoth.cultivar.content.core.CoreModule.STRENGTH.getKey();
        stats.put(strength, new com.kragnoth.cultivar.api.genetics.AllelePair(3, 3));
        Genome average = new Genome(wheat(h), stats);
        stats.put(strength, new com.kragnoth.cultivar.api.genetics.AllelePair(10, 10));
        Genome strong = new Genome(wheat(h), stats);
        int seeds = 0;
        for (int i = 0; i < 10_000; i++) {
            seeds += SeedSatchelItem.rollSeeds(average, true, h.getLevel().getRandom());
        }
        h.assertTrue(Math.abs(seeds / 10_000.0 - 1.714) < 0.05, "Strength 3 gives vanilla's 1.7 spare seeds, got " + seeds / 10_000.0);
        FieldCropBlockEntity field = field(h, a, ripe);
        field.plant().set(strong, ripe, true);
        Player player = h.makeMockPlayer(GameType.SURVIVAL);
        click(h, player, a);
        h.assertTrue(field.plant().hasPlant() && !field.isMature(), "harvested and still planted");
        h.assertItemEntityPresent(Items.WHEAT, a, 2);
        h.assertItemEntityPresent(com.kragnoth.cultivar.content.crop.CropModule.SEED.get(), a, 2);

        ItemStack satchel = new ItemStack(ToolsModule.SEED_SATCHEL.get());
        player.setItemInHand(InteractionHand.OFF_HAND, satchel);
        CropBlockEntity crop = trellis(h, b);
        crop.plant(strong, ripe);
        click(h, player, b);
        h.assertTrue(satchel.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 3, "the offhand satchel took all three seeds");
        h.assertItemEntityNotPresent(com.kragnoth.cultivar.content.crop.CropModule.SEED.get(), b, 2);

        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        field(h, c, ripe).plant().set(strong, ripe, true);
        ItemStack held = new ItemStack(ToolsModule.SEED_SATCHEL.get());
        use(h, player, held, c);
        h.assertTrue(held.get(ToolsModule.SATCHEL_CONTENTS.get()).total() == 3, "so did the one in the main hand");

        FieldCropBlockEntity broken = field(h, c, ripe);
        broken.plant().set(strong, ripe, true);
        int[] back = {0};
        broken.plant().collectBreakDrops(s -> back[0] += s.is(com.kragnoth.cultivar.content.crop.CropModule.SEED.get()) ? s.getCount() : 0);
        h.assertTrue(back[0] == 4, "breaking it gives the planted seed and three more, got " + back[0]);
        h.succeed();
    }
}
