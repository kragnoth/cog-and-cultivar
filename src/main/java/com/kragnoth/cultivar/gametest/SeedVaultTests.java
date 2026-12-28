package com.kragnoth.cultivar.gametest;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.AllelePair;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.vault.SeedVaultBlock;
import com.kragnoth.cultivar.content.vault.SeedVaultBlockEntity;
import com.kragnoth.cultivar.content.vault.VaultMenu;
import com.kragnoth.cultivar.content.vault.VaultModule;
import com.kragnoth.cultivar.content.vault.VaultStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class SeedVaultTests {
    private SeedVaultTests() {}

    private static Holder<Plant> plant(GameTestHelper h, String id) {
        return h.getLevel().registryAccess().lookupOrThrow(CultivarRegistries.PLANT)
                .getOrThrow(ResourceKey.create(CultivarRegistries.PLANT, Identifier.withDefaultNamespace(id)));
    }

    /** Identical seeds count up in one entry; the best assayed seed comes out first, then the largest unassayed pile. */
    @CultivarTest
    public static void storageCountsAndRanks(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat"), carrots = plant(h, "carrot");
        Genome plain = Genome.base(wheat);
        Genome good = plain.with(CoreModule.GAIN.getKey(), AllelePair.of(8, 8)).with(CoreModule.GROWTH.getKey(), AllelePair.of(7, 7));
        VaultStorage s = new VaultStorage(() -> {});

        h.assertTrue(s.insert(CultivarSeedItem.of(plain).copyWithCount(64), false).isEmpty(), "unassayed wheat goes in");
        h.assertTrue(s.insert(CultivarSeedItem.of(plain).copyWithCount(64), false).isEmpty(), "and stacks with itself");
        h.assertTrue(s.insert(CultivarSeedItem.of(plain, true).copyWithCount(5), false).isEmpty(), "assayed wheat goes in");
        h.assertTrue(s.insert(CultivarSeedItem.of(good, true).copyWithCount(3), false).isEmpty(), "good wheat goes in");
        h.assertTrue(s.insert(CultivarSeedItem.of(Genome.base(carrots)).copyWithCount(2), false).isEmpty(), "carrots go in");
        h.assertTrue(!s.insert(new ItemStack(Items.WHEAT_SEEDS), false).isEmpty(), "vanilla seeds are not Cultivar seeds");
        ItemStack renamed = CultivarSeedItem.of(plain);
        renamed.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("x"));
        h.assertTrue(VaultStorage.keyOf(renamed) == null, "seeds carrying other data are refused rather than losing it");

        h.assertTrue(s.distinct() == 4 && s.total() == 138, "four kinds, 138 seeds: " + s.distinct() + " / " + s.total());
        h.assertTrue(s.species().getFirst().species().equals(wheat.unwrapKey().orElseThrow()), "most-stocked species first");

        VaultStorage.Key best = s.best(wheat.unwrapKey().orElseThrow());
        h.assertTrue(best != null && best.assayed() && best.genome().equals(good), "the best wheat is the good assayed one");
        ItemStack out = s.extract(best, 64, false);
        h.assertTrue(out.getCount() == 3 && out.has(CoreModule.ASSAYED.get()), "it comes out with its assay, all three");
        best = s.best(wheat.unwrapKey().orElseThrow());
        h.assertTrue(best != null && best.assayed() && best.genome().equals(plain), "then the plain assayed wheat");
        s.extract(best, 64, false);
        best = s.best(wheat.unwrapKey().orElseThrow());
        h.assertTrue(best != null && !best.assayed() && s.count(best) == 128, "then the unassayed pile");
        h.assertTrue(s.extract(best, 64, false).getCount() == 64, "a stack at most per take");
        h.succeed();
    }

    /** The cap is on distinct seeds, never on count; saving and loading keeps every count. */
    @CultivarTest
    public static void storageCapsKindsAndRoundTrips(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat");
        VaultStorage s = new VaultStorage(() -> {});
        int kinds = 0;
        outer:
        for (int a = 1; a <= 10; a++) {
            for (int b = 1; b <= 10; b++) {
                for (int c = 1; c <= 10; c++) {
                    for (int d = 1; d <= 10; d++) {
                        Genome g = Genome.base(wheat).with(CoreModule.GAIN.getKey(), AllelePair.of(a, a))
                                .with(CoreModule.GROWTH.getKey(), AllelePair.of(b, b))
                                .with(CoreModule.STRENGTH.getKey(), AllelePair.of(c, c))
                                .with(CoreModule.VIGOUR.getKey(), AllelePair.of(d, d));
                        if (!s.insert(CultivarSeedItem.of(g, true), false).isEmpty()) {
                            break outer;
                        }
                        kinds++;
                    }
                }
            }
        }
        h.assertTrue(kinds == VaultStorage.maxGenomes(), "stops at the cap: " + kinds);
        VaultStorage.Key first = s.best(wheat.unwrapKey().orElseThrow());
        for (int i = 0; i < 100; i++) {
            h.assertTrue(s.insert(first.stack(64), false).isEmpty(), "a kind already held always fits");
        }
        long held = s.count(first);
        VaultStorage copy = new VaultStorage(() -> {});
        copy.loadRaw(s.saveRaw(h.getLevel().registryAccess()), h.getLevel().registryAccess());
        h.assertTrue(copy.distinct() == s.distinct() && copy.total() == s.total() && copy.count(first) == held,
                "the save keeps every kind and count");
        h.succeed();
    }

    /** Placing from one item makes both halves; hoppers and pipes reach the store from either. */
    @CultivarTest
    public static void vaultBlockStoresAndServesAutomation(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat");
        BlockPos lower = new BlockPos(1, 1, 1), upper = lower.above();
        h.setBlock(lower, VaultModule.VAULT.get().defaultBlockState());
        h.setBlock(upper, VaultModule.VAULT.get().defaultBlockState().setValue(SeedVaultBlock.HALF, DoubleBlockHalf.UPPER));
        SeedVaultBlockEntity be = h.getBlockEntity(lower, SeedVaultBlockEntity.class);
        var top = TestItems.at(h.getLevel(), h.absolutePos(upper), null);
        h.assertTrue(top != null, "the upper half exposes the store too");
        h.assertTrue(top.insertItem(top.getSlots() - 1, CultivarSeedItem.of(Genome.base(wheat)).copyWithCount(40), false).isEmpty(),
                "seeds go in through the insert slot");
        var bottom = TestItems.at(h.getLevel(), h.absolutePos(lower), null);
        Genome good = Genome.base(wheat).with(CoreModule.GAIN.getKey(), AllelePair.of(9, 9));
        bottom.insertItem(0, CultivarSeedItem.of(good, true).copyWithCount(3), false);
        h.assertTrue(bottom.getSlots() == 3, "one slot per kind of seed plus the insert slot: " + bottom.getSlots());
        h.assertTrue(bottom.getStackInSlot(0).has(CoreModule.ASSAYED.get()) && bottom.getStackInSlot(0).getCount() == 3,
                "the best seed comes first, with its real count");
        h.assertTrue(bottom.getStackInSlot(1).getCount() == 40, "then the unassayed pile, its full count");
        var left = SeedVaultBlock.isUnassayedFace(h.getBlockState(lower), net.minecraft.core.Direction.EAST) // facing north
                ? TestItems.at(h.getLevel(), h.absolutePos(lower), net.minecraft.core.Direction.EAST) : null;
        h.assertTrue(left != null && left.getSlots() == 2 && !left.getStackInSlot(0).has(CoreModule.ASSAYED.get())
                && left.getStackInSlot(0).getCount() == 40, "the marked side shows only the unassayed pile");
        var right = TestItems.at(h.getLevel(), h.absolutePos(lower), net.minecraft.core.Direction.WEST);
        h.assertTrue(SeedVaultBlock.isAssayedFace(h.getBlockState(lower), net.minecraft.core.Direction.WEST) && right != null
                && right.getSlots() == 2 && right.getStackInSlot(0).getCount() == 3, "the ! side shows only the assayed seed");
        h.assertTrue(bottom.extractItem(0, 64, false).getCount() == 3, "pulling slot 0 takes the best seed");
        h.assertTrue(bottom.extractItem(0, 64, false).getCount() == 40 && be.storage.isEmpty(), "then the rest");
        h.succeed();
    }

    /** Broken, the vault drops itself with its seeds filed away (no loose seeds); placing it again restores them. */
    @CultivarTest
    public static void brokenVaultKeepsItsSeeds(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat");
        BlockPos lower = new BlockPos(1, 1, 1);
        var state = VaultModule.VAULT.get().defaultBlockState();
        h.setBlock(lower, state);
        h.setBlock(lower.above(), state.setValue(SeedVaultBlock.HALF, DoubleBlockHalf.UPPER));
        SeedVaultBlockEntity be = h.getBlockEntity(lower, SeedVaultBlockEntity.class);
        for (int i = 0; i < 50; i++) {
            be.storage.insert(CultivarSeedItem.of(Genome.base(wheat)).copyWithCount(64), false);
        }
        h.getLevel().destroyBlock(h.absolutePos(lower.above()), true); // break the top: the whole cabinet goes
        h.assertBlockNotPresent(VaultModule.VAULT.get(), lower);
        var drops = h.getEntities(net.minecraft.world.entity.EntityType.ITEM, lower, 3);
        h.assertTrue(drops.size() == 1, "one item, no loose seeds: " + drops.size());
        ItemStack item = drops.getFirst().getItem();
        var contents = item.get(VaultModule.CONTENTS.get());
        h.assertTrue(item.is(VaultModule.VAULT_ITEM.get()) && contents != null && contents.total() == 3200,
                "the vault item carries its 3,200 seeds");

        BlockPos again = new BlockPos(3, 1, 1);
        h.setBlock(again, state);
        VaultModule.VAULT.get().setPlacedBy(h.getLevel(), h.absolutePos(again), state, null, item);
        SeedVaultBlockEntity placed = h.getBlockEntity(again, SeedVaultBlockEntity.class);
        h.assertTrue(placed.storage.total() == 3200, "placing it restores them");
        BlockPos copy = new BlockPos(5, 1, 1);
        h.setBlock(copy, state);
        VaultModule.VAULT.get().setPlacedBy(h.getLevel(), h.absolutePos(copy), state, null, item.copy());
        h.assertTrue(h.getBlockEntity(copy, SeedVaultBlockEntity.class).storage.isEmpty(), "a copy of the item restores nothing");
        h.succeed();
    }

    /** A structure, schematic or contraption that turns the vault turns its front and its pipe sides with it. */
    @CultivarTest
    public static void turnsWithItsStructure(GameTestHelper h) {
        var north = VaultModule.VAULT.get().defaultBlockState().setValue(SeedVaultBlock.FACING, net.minecraft.core.Direction.NORTH);
        var turned = north.rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
        h.assertTrue(turned.getValue(SeedVaultBlock.FACING) == net.minecraft.core.Direction.EAST, "a quarter turn faces it east: " + turned);
        h.assertTrue(SeedVaultBlock.isUnassayedFace(north, net.minecraft.core.Direction.EAST)
                && SeedVaultBlock.isUnassayedFace(turned, net.minecraft.core.Direction.SOUTH), "its ? side turns too");
        var mirrored = north.mirror(net.minecraft.world.level.block.Mirror.LEFT_RIGHT);
        h.assertTrue(mirrored.getValue(SeedVaultBlock.FACING) == net.minecraft.core.Direction.SOUTH, "mirrored front to back: " + mirrored);
        h.succeed();
    }

    /** A new kind of seed put into a full vault's input slot stays in the slot (it used to loop until the server crashed). */
    @CultivarTest
    public static void fullVaultRefusesQuietly(GameTestHelper h) {
        Holder<Plant> wheat = plant(h, "wheat");
        BlockPos at = new BlockPos(1, 1, 1);
        h.setBlock(at, VaultModule.VAULT.get().defaultBlockState());
        h.setBlock(at.above(), VaultModule.VAULT.get().defaultBlockState().setValue(SeedVaultBlock.HALF, DoubleBlockHalf.UPPER));
        SeedVaultBlockEntity vault = h.getBlockEntity(at, SeedVaultBlockEntity.class);
        for (int i = 0; vault.storage.distinct() < VaultStorage.maxGenomes(); i++) {
            vault.storage.insert(CultivarSeedItem.of(genome(wheat, i), true), false);
        }
        var player = h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var menu = new VaultMenu(1, player.getInventory(), h.absolutePos(at));
        ItemStack extra = CultivarSeedItem.of(genome(plant(h, "carrot"), 0), true);
        boolean looped = false;
        try {
            menu.getSlot(0).set(extra);
        } catch (StackOverflowError e) {
            looped = true;
        }
        h.assertTrue(!looped, "putting a seed in a full vault must not loop");
        h.assertTrue(menu.getSlot(0).getItem().getCount() == 1, "the seed stays in the slot");
        menu.getSlot(0).set(CultivarSeedItem.of(genome(wheat, 0), true));
        h.assertTrue(menu.getSlot(0).getItem().isEmpty(), "a kind it already holds still goes in");
        h.succeed();
    }

    private static Genome genome(Holder<Plant> plant, int i) {
        return Genome.base(plant).with(CoreModule.GAIN.getKey(), AllelePair.of(1 + i % 10, 1 + i % 10))
                .with(CoreModule.GROWTH.getKey(), AllelePair.of(1 + i / 10 % 10, 1 + i / 10 % 10))
                .with(CoreModule.STRENGTH.getKey(), AllelePair.of(1 + i / 100 % 10, 1 + i / 100 % 10))
                .with(CoreModule.VIGOUR.getKey(), AllelePair.of(1 + i / 1000 % 10, 1 + i / 1000 % 10));
    }

    /** Contraptions must not carry a vault (Create would lose half of it, seeds and all), and one click stores one stack. */
    @CultivarTest
    public static void vaultStaysPutAndTakesOneStack(GameTestHelper h) {
        BlockPos at = new BlockPos(1, 1, 1);
        var state = VaultModule.VAULT.get().defaultBlockState();
        h.assertTrue(!com.simibubi.create.api.contraption.BlockMovementChecks.isMovementAllowed(state, h.getLevel(), h.absolutePos(at)),
                "Create leaves the vault where it is");
        h.setBlock(at, state);
        h.setBlock(at.above(), state.setValue(SeedVaultBlock.HALF, DoubleBlockHalf.UPPER));
        SeedVaultBlockEntity vault = h.getBlockEntity(at, SeedVaultBlockEntity.class);
        var player = h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        ItemStack seeds = CultivarSeedItem.of(genome(plant(h, "wheat"), 0), true).copyWithCount(10);
        player.getInventory().setItem(20, seeds.copy());
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, seeds.copy());
        h.useBlock(at, player);
        h.assertTrue(vault.storage.total() == 10, "only the held stack goes in: " + vault.storage.total());
        h.succeed();
    }
}
