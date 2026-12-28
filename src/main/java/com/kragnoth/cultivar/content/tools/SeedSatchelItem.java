package com.kragnoth.cultivar.content.tools;

import java.util.function.Consumer;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.BlockPos;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.genetics.Stat;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ComposterBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Holds up to {@link #CAPACITY} seeds of one species, bundle-style: right-click seeds onto it (or it onto
 * seeds) to store, right-click an empty slot or with an empty cursor to take one out. Used on a trellis it
 * plants a stored seed, and picked-up seeds of its species are collected automatically. With a Brass Dial fitted it picks the best seed for the dial's stat; sneak-use in
 * the air cycles the stat.
 */
public class SeedSatchelItem extends Item {
    public static final int CAPACITY = 64;

    /** One stored genome; {@code assayed} and {@code seen} keep what is known of it, so it comes back out the same. */
    public record Entry(Genome genome, int count, boolean assayed, boolean seen) {
        public Entry(Genome genome, int count, boolean assayed) {
            this(genome, count, assayed, false);
        }

        /** Its visible stats are known. */
        public boolean known() {
            return assayed || seen;
        }

        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Genome.CODEC.fieldOf("genome").forGetter(Entry::genome),
                Codec.intRange(1, CAPACITY).fieldOf("count").forGetter(Entry::count),
                Codec.BOOL.optionalFieldOf("assayed", false).forGetter(Entry::assayed),
                Codec.BOOL.optionalFieldOf("seen", false).forGetter(Entry::seen)
        ).apply(i, Entry::new));
        public static final StreamCodec<RegistryFriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                Genome.STREAM_CODEC, Entry::genome, ByteBufCodecs.VAR_INT, Entry::count, ByteBufCodecs.BOOL, Entry::assayed,
                ByteBufCodecs.BOOL, Entry::seen, Entry::new);

        public ItemStack toStack() {
            return CultivarSeedItem.of(genome, assayed, seen);
        }
    }

    public record Contents(List<Entry> entries) {
        public static final Contents EMPTY = new Contents(List.of());
        public static final Codec<Contents> CODEC = Entry.CODEC.listOf().xmap(Contents::new, Contents::entries);
        public static final StreamCodec<RegistryFriendlyByteBuf, Contents> STREAM_CODEC =
                Entry.STREAM_CODEC.apply(ByteBufCodecs.list()).map(Contents::new, Contents::entries);

        public Contents {
            entries = List.copyOf(entries);
        }

        public int total() {
            return entries.stream().mapToInt(Entry::count).sum();
        }

        public Optional<Genome> species() {
            return entries.isEmpty() ? Optional.empty() : Optional.of(entries.getFirst().genome());
        }
    }

    /** Fitted Brass Dial: which stat to sort by. */
    public record Dial(ResourceKey<Stat> stat) {
        public static final Codec<Dial> CODEC = ResourceKey.codec(CultivarRegistries.STAT_KEY).xmap(Dial::new, Dial::stat);
        public static final StreamCodec<RegistryFriendlyByteBuf, Dial> STREAM_CODEC =
                ResourceKey.streamCodec(CultivarRegistries.STAT_KEY).map(Dial::new, Dial::stat).cast();
    }

    public SeedSatchelItem(Properties properties) {
        super(properties);
    }

    private static Contents contents(ItemStack satchel) {
        return satchel.getOrDefault(ToolsModule.SATCHEL_CONTENTS.get(), Contents.EMPTY);
    }

    // ---------------------------------------------------------------- store / take

    /** The Strength at which seeds drop as often as from vanilla wheat. */
    private static final int AVERAGE_STRENGTH = 3;

    /** Chance that one seed roll gives a seed: vanilla's at Strength 3, a little less below, certain at 10. */
    public static double seedChance(Genome genome) {
        double vanilla = CultivarServerConfig.SPEC.isLoaded() ? CultivarServerConfig.SEED_CHANCE.get() : 0.5714;
        int max = Genetics.max(CoreModule.STRENGTH.getKey());
        int strength = Genetics.expressed(genome, CoreModule.STRENGTH.getKey(), Genetics.current());
        if (strength >= max) {
            return 1;
        }
        return Math.clamp(vanilla + (1 - vanilla) * (strength - AVERAGE_STRENGTH) / Math.max(1, max - AVERAGE_STRENGTH), 0.0, 1.0);
    }

    /** Spare seeds from one harvest of a ripe plant, by hand or by a machine. */
    public static int rollSeeds(Genome genome, boolean byHand, net.minecraft.util.RandomSource random) {
        int rolls = byHand ? CultivarServerConfig.HAND_SEED_ROLLS.get() : CultivarServerConfig.MACHINE_SEED_ROLLS.get();
        double chance = seedChance(genome);
        int seeds = 0;
        for (int i = 0; i < rolls; i++) {
            if (random.nextDouble() < chance) {
                seeds++;
            }
        }
        return seeds;
    }

    /**
     * Harvests a mature crop for the satchel: produce goes to {@code drops}; its spare seeds
     * ({@link #rollSeeds}, with the plant's exact genome) go through {@code bag}, which returns whatever didn't fit (dropped too).
     * Returns whether a seed was produced.
     */
    public static boolean gatherSeeds(CropBlockEntity crop, net.minecraft.util.RandomSource random,
                                      java.util.function.Consumer<ItemStack> drops,
                                      java.util.function.UnaryOperator<ItemStack> bag) {
        return gatherSeeds(crop.plant(), random, drops, bag);
    }

    /** As above for any plant (trellis or field crop). */
    public static boolean gatherSeeds(com.kragnoth.cultivar.content.crop.plant.PlantCore crop, net.minecraft.util.RandomSource random,
                                      java.util.function.Consumer<ItemStack> drops,
                                      java.util.function.UnaryOperator<ItemStack> bag) {
        Genome genome = crop.genome();
        if (genome == null || !crop.harvest(drops)) {
            return false;
        }
        int count = rollSeeds(genome, false, random);
        if (count == 0) {
            return false;
        }
        ItemStack rest = bag.apply(CultivarSeedItem.of(genome, crop.isAssayed(), crop.isSeen()).copyWithCount(count));
        if (!rest.isEmpty()) {
            drops.accept(rest);
        }
        return true;
    }

    /**
     * The seeds a hand harvest gives ({@code handHarvestSeeds}): into a Seed Satchel in either hand as far as they fit,
     * the rest into {@code drops}. Call with the genome the plant had when it was picked.
     */
    public static void handSeeds(Player player, Genome genome, boolean assayed, boolean seen, java.util.function.Consumer<ItemStack> drops) {
        int count = CultivarServerConfig.HAND_HARVEST_SEEDS.get() ? rollSeeds(genome, true, player.getRandom()) : 0;
        if (count == 0) {
            return;
        }
        bag(player, CultivarSeedItem.of(genome, assayed, seen).copyWithCount(count), drops);
    }

    /** Puts seeds into a Seed Satchel in either hand as far as they fit, the rest into {@code drops}. */
    private static void bag(Player player, ItemStack seeds, java.util.function.Consumer<ItemStack> drops) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack satchel = player.getItemInHand(hand);
            int stored = !seeds.isEmpty() && satchel.getItem() instanceof SeedSatchelItem ? insert(satchel, seeds) : 0;
            if (stored > 0) {
                seeds.shrink(stored);
                player.level().playSound(null, player.blockPosition(), SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.5f, 1.2f);
            }
        }
        if (!seeds.isEmpty()) {
            drops.accept(seeds);
        }
    }

    /** A player's click on a seedling: its seed goes to them and the grafting frame is set again. Both sides. */
    public static boolean takeSeedling(Level level, CropBlockEntity crop, Player player) {
        if (level.isClientSide()) {
            return true;
        }
        BlockPos at = crop.getBlockPos();
        List<ItemStack> picked = new ArrayList<>();
        Genome genome = crop.genome();
        boolean ripe = crop.isMature(), assayed = crop.isAssayed(), seen = crop.plant().isSeen();
        Optional<ItemStack> seed = crop.takeSeedling(picked::add);
        seed.ifPresent(s -> {
            if (ripe) { // left to ripen: it is harvested too
                handSeeds(player, genome, assayed, seen, picked::add);
                com.kragnoth.cultivar.api.event.CropEvent.Harvested.post(player, at, genome, picked).forEach(drop -> Block.popResource(level, at, drop));
            }
            if (player instanceof net.neoforged.neoforge.common.util.FakePlayer) { // Deployers drop it for funnels
                Block.popResource(level, at, s);
            } else {
                bag(player, s, drop -> Block.popResource(level, at, drop));
            }
            level.playSound(null, at, SoundEvents.CROP_BREAK, SoundSource.BLOCKS, 1f, 1.3f);
        });
        return seed.isPresent();
    }

    /** Inserts as many of {@code seeds} as fit; returns how many were taken. */
    public static int insert(ItemStack satchel, ItemStack seeds) {
        Genome genome = seeds.get(CoreModule.GENOME.get());
        if (genome == null || !(seeds.getItem() instanceof CultivarSeedItem)) {
            return 0; // seeds only: cuttings must not turn into reliable seeds
        }
        boolean assayed = seeds.has(CoreModule.ASSAYED.get()), seen = !assayed && seeds.has(CoreModule.SEEN.get());
        Contents c = contents(satchel);
        if (c.species().isPresent() && !c.species().get().species().is(genome.species())) {
            return 0;
        }
        int moved = Math.min(CAPACITY - c.total(), seeds.getCount());
        if (moved <= 0) {
            return 0;
        }
        List<Entry> list = new ArrayList<>(c.entries());
        boolean merged = false;
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.genome().equals(genome) && e.assayed() == assayed && e.seen() == seen) {
                list.set(i, new Entry(genome, e.count() + moved, assayed, seen));
                merged = true;
                break;
            }
        }
        if (!merged) {
            list.add(new Entry(genome, moved, assayed, seen));
        }
        satchel.set(ToolsModule.SATCHEL_CONTENTS.get(), new Contents(list));
        return moved;
    }

    /** Dial value of an entry; seeds with unknown stats rank below the rest (their stats are unknown). */
    private static int rank(Entry e, Dial dial, Genetics.Expression expr) {
        return e.known() ? Genetics.expressed(e.genome(), dial.stat(), expr) : Integer.MIN_VALUE;
    }

    /** Removes one seed, chosen by the dial (best assayed seed for its stat) or oldest first without one. */
    public static Optional<ItemStack> takeOne(ItemStack satchel) {
        Contents c = contents(satchel);
        if (c.entries().isEmpty()) {
            return Optional.empty();
        }
        Dial dial = satchel.get(ToolsModule.SATCHEL_DIAL.get());
        int index = 0;
        if (dial != null) {
            Genetics.Expression expr = Genetics.current();
            List<Entry> entries = c.entries();
            index = entries.indexOf(entries.stream().max(Comparator.comparingInt(e -> rank(e, dial, expr))).orElseThrow());
        }
        return Optional.of(removeOne(satchel, c, index).toStack());
    }

    /** Seeds within this many points of the best (on the dial's stat) are keepers and never culled. */
    public static final int KEEP_WITHIN = 2;

    /**
     * Removes the single worst assayed seed that is not a keeper, or empty if none qualifies or there is no dial.
     * Keepers are within {@link #KEEP_WITHIN} of the best assayed seed. Unassayed seeds are never culled.
     */
    public static Optional<ItemStack> cullOne(ItemStack satchel) {
        Dial dial = satchel.get(ToolsModule.SATCHEL_DIAL.get());
        Contents c = contents(satchel);
        if (dial == null || c.entries().isEmpty()) {
            return Optional.empty();
        }
        Genetics.Expression expr = Genetics.current();
        List<Entry> assayed = c.entries().stream().filter(Entry::known).toList();
        int best = assayed.stream().mapToInt(e -> rank(e, dial, expr)).max().orElse(Integer.MIN_VALUE);
        Optional<Entry> worst = assayed.stream()
                .filter(e -> rank(e, dial, expr) < best - KEEP_WITHIN)
                .min(Comparator.comparingInt(e -> rank(e, dial, expr)));
        return worst.map(w -> removeOne(satchel, c, c.entries().indexOf(w)).toStack());
    }

    /**
     * The entries worth keeping: a seed goes if another is at least as good in every visible stat and better in one, or shows
     * the same and hides better ones (both assayed). Seeds with unknown stats stay.
     */
    public static List<Entry> keepBest(List<Entry> all) {
        return new ArrayList<>(all.stream().filter(e -> !e.known() || all.stream().noneMatch(o -> o.known() && beats(o, e))).toList());
    }

    private static boolean beats(Entry o, Entry e) {
        int shown = compare(o, e, g -> k -> Genetics.expressed(g, k, Genetics.current()));
        return shown > 0 || shown == 0 && o.assayed() && e.assayed()
                && compare(o, e, g -> k -> g.get(k).dominant() + g.get(k).recessive()) > 0;
    }

    /** 1: {@code o} is never worse and somewhere better; 0: the same throughout; -1: worse somewhere. */
    private static int compare(Entry o, Entry e, java.util.function.Function<Genome, java.util.function.ToIntFunction<ResourceKey<Stat>>> value) {
        boolean better = false;
        for (var stat : CoreModule.STATS.getEntries()) {
            int a = value.apply(o.genome()).applyAsInt(stat.getKey()), b = value.apply(e.genome()).applyAsInt(stat.getKey());
            if (a < b) {
                return -1;
            }
            better |= a > b;
        }
        return better ? 1 : 0;
    }

    private static Entry removeOne(ItemStack satchel, Contents c, int index) {
        List<Entry> list = new ArrayList<>(c.entries());
        Entry e = list.get(index);
        if (e.count() > 1) {
            list.set(index, new Entry(e.genome(), e.count() - 1, e.assayed(), e.seen()));
        } else {
            list.remove(index);
        }
        satchel.set(ToolsModule.SATCHEL_CONTENTS.get(), new Contents(list));
        return e;
    }

    /** Satchel on the cursor, clicked onto a slot: right-click stores that slot's seeds, or drops one into an empty slot. */
    @Override
    public boolean overrideStackedOnOther(ItemStack satchel, Slot slot, ClickAction action, Player player) {
        if (action != ClickAction.SECONDARY) {
            return false;
        }
        ItemStack other = slot.getItem();
        if (other.isEmpty()) {
            takeOne(satchel).ifPresent(seed -> {
                ItemStack rest = slot.safeInsert(seed);
                if (!rest.isEmpty()) {
                    insert(satchel, rest); // the slot takes no seeds
                }
            });
            return true;
        }
        if (other.has(CoreModule.GENOME.get())) {
            int fits = insert(satchel.copy(), other);
            ItemStack taken = fits > 0 ? slot.safeTake(fits, fits, player) : ItemStack.EMPTY; // some slots don't let go
            if (!taken.isEmpty()) {
                insert(satchel, taken);
                player.playSound(SoundEvents.BUNDLE_INSERT, 0.8f, 1f);
            }
            return true;
        }
        return false;
    }

    /** Something on the cursor, right-clicked onto the satchel: store seeds, fit a dial, or take a seed out. */
    @Override
    public boolean overrideOtherStackedOnMe(ItemStack satchel, ItemStack other, Slot slot, ClickAction action,
                                            Player player, SlotAccess cursor) {
        if (action != ClickAction.SECONDARY || !slot.allowModification(player)) {
            return false;
        }
        if (other.isEmpty()) {
            takeOne(satchel).ifPresent(cursor::set);
            return true;
        }
        if (other.is(ToolsModule.BRASS_DIAL.get()) && !satchel.has(ToolsModule.SATCHEL_DIAL.get())) {
            satchel.set(ToolsModule.SATCHEL_DIAL.get(), new Dial(CoreModule.GROWTH.getKey()));
            other.shrink(1);
            player.playSound(SoundEvents.SMITHING_TABLE_USE, 0.6f, 1.4f);
            return true;
        }
        if (other.has(CoreModule.GENOME.get())) {
            int moved = insert(satchel, other);
            if (moved > 0) {
                other.shrink(moved);
                player.playSound(SoundEvents.BUNDLE_INSERT, 0.8f, 1f);
            }
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- auto-pickup

    /**
     * Picked-up seeds go straight into a satchel already holding that species (first match in the inventory).
     * Empty satchels don't grab seeds, so players choose what each satchel collects.
     */
    public static void onItemPickup(ItemEntityPickupEvent.Pre event) {
        ItemEntity entity = event.getItemEntity();
        ItemStack seeds = entity.getItem();
        Genome genome = seeds.get(CoreModule.GENOME.get());
        Player player = event.getPlayer();
        if (genome == null || player.level().isClientSide() || entity.hasPickUpDelay()) {
            return;
        }
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize() && !seeds.isEmpty(); i++) {
            ItemStack satchel = inv.getItem(i);
            if (satchel.getItem() instanceof SeedSatchelItem && !satchel.has(ToolsModule.SATCHEL_NO_COLLECT.get())
                    && contents(satchel).species()
                    .map(g -> g.species().is(genome.species())).orElse(false)) {
                int moved = insert(satchel, seeds);
                if (moved > 0) {
                    player.take(entity, moved);
                    seeds.shrink(moved);
                    player.level().playSound(null, player.blockPosition(), SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.4f, 1.2f);
                }
            }
        }
        if (seeds.isEmpty()) {
            entity.discard();
        }
    }

    // ---------------------------------------------------------------- world use

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockState clicked = level.getBlockState(ctx.getClickedPos());
        if (clicked.is(Blocks.COMPOSTER) && ctx.isSecondaryUseActive()) {
            return cullIntoComposter(ctx, clicked);
        }
        InteractionResult field = useOnField(ctx);
        if (field != InteractionResult.PASS) {
            return field;
        }
        if (!(CropBlockEntity.resolve(level, ctx.getClickedPos()).orElse(null) instanceof CropBlockEntity crop)) {
            return InteractionResult.PASS;
        }
        if (crop.isSeedling() && ctx.getPlayer() != null) {
            return takeSeedling(level, crop, ctx.getPlayer()) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        // On a mature plant: harvest it and gather seed. Players bag the seed; Deployers drop it for funnels.
        if (crop.isMature()) {
            if (!level.isClientSide()) {
                BlockPos at = crop.getBlockPos();
                boolean deployer = ctx.getPlayer() instanceof net.neoforged.neoforge.common.util.FakePlayer || ctx.getPlayer() == null;
                ItemStack satchel = ctx.getItemInHand();
                Genome genome = crop.genome();
                List<ItemStack> drops = new ArrayList<>();
                gather(ctx.getPlayer(), deployer, satchel, crop.plant(), level, drops);
                com.kragnoth.cultivar.api.event.CropEvent.Harvested.post(ctx.getPlayer(), at, genome, drops).forEach(drop -> Block.popResource(level, at, drop));
                level.playSound(null, at, SoundEvents.CROP_BREAK, SoundSource.BLOCKS, 1f, 1f);
            }
            return InteractionResult.SUCCESS;
        }
        if (crop.hasPlant() || level.getBlockState(ctx.getClickedPos()).getValue(TrellisBlock.CROSS)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        ItemStack satchel = ctx.getItemInHand();
        Optional<ItemStack> seed = takeOne(satchel);
        if (seed.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (crop.plant(seed.get().get(CoreModule.GENOME.get()), seed.get())) {
            crop.plantedBy(ctx.getPlayer());
            com.kragnoth.cultivar.content.crop.CropInfo.warnAfterPlanting(crop, ctx.getPlayer());
        }
        level.playSound(null, ctx.getClickedPos(), SoundEvents.CROP_PLANTED, SoundSource.BLOCKS, 1f, 1f);
        return InteractionResult.CONSUME;
    }

    /** A player gets seeds as if by hand (into the satchel); a Deployer, or anyone with that switched off, rolls as a machine. */
    private static void gather(Player player, boolean deployer, ItemStack satchel, com.kragnoth.cultivar.content.crop.plant.PlantCore plant,
                               Level level, List<ItemStack> drops) {
        if (!deployer && CultivarServerConfig.HAND_HARVEST_SEEDS.get()) {
            Genome genome = plant.genome();
            if (plant.harvest(drops::add)) {
                handSeeds(player, genome, plant.isAssayed(), plant.isSeen(), drops::add);
            }
            return;
        }
        gatherSeeds(plant, level.getRandom(), drops::add,
                seed -> deployer ? seed : seed.copyWithCount(seed.getCount() - insert(satchel, seed)));
    }

    /** Field crops: gather from a ripe one like a trellis crop; plant the next seed onto bare soil. */
    private InteractionResult useOnField(UseOnContext ctx) {
        Level level = ctx.getLevel();
        ItemStack satchel = ctx.getItemInHand();
        var field = com.kragnoth.cultivar.content.field.FieldCropBlock.baseEntity(level, ctx.getClickedPos())
                .filter(f -> level.getBlockState(ctx.getClickedPos()).getBlock() instanceof com.kragnoth.cultivar.content.field.FieldCropBlock);
        if (field.isPresent()) {
            if (!field.get().isMature()) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide()) {
                BlockPos at = field.get().getBlockPos();
                boolean deployer = ctx.getPlayer() instanceof net.neoforged.neoforge.common.util.FakePlayer || ctx.getPlayer() == null;
                Genome genome = field.get().plant().genome();
                List<ItemStack> drops = new ArrayList<>();
                gather(ctx.getPlayer(), deployer, satchel, field.get().plant(), level, drops);
                com.kragnoth.cultivar.api.event.CropEvent.Harvested.post(ctx.getPlayer(), at, genome, drops).forEach(drop -> Block.popResource(level, at, drop));
                level.playSound(null, at, SoundEvents.CROP_BREAK, SoundSource.BLOCKS, 1f, 1f);
            }
            return InteractionResult.SUCCESS;
        }
        if (ctx.getClickedFace() != net.minecraft.core.Direction.UP || contents(satchel).entries().isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return com.kragnoth.cultivar.content.field.FieldPlanting.isFieldSoil(level, ctx.getClickedPos())
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        Optional<ItemStack> seed = takeOne(satchel);
        if (seed.isEmpty()) {
            return InteractionResult.PASS;
        }
        var result = com.kragnoth.cultivar.content.field.FieldPlanting.tryPlant(level, ctx.getClickedPos(), seed.get(), ctx.getPlayer());
        if (result != com.kragnoth.cultivar.content.field.FieldPlanting.Result.PLANTED) {
            insert(satchel, seed.get()); // not planted: back in the bag
        }
        return result == com.kragnoth.cultivar.content.field.FieldPlanting.Result.PASS ? InteractionResult.PASS : InteractionResult.CONSUME;
    }

    /** Sneak-use on a composter: composts the worst non-keeper seeds until the composter is full. */
    private InteractionResult cullIntoComposter(UseOnContext ctx, BlockState composter) {
        if (!ctx.getItemInHand().has(ToolsModule.SATCHEL_DIAL.get())) {
            return InteractionResult.PASS;
        }
        if (!(ctx.getLevel() instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        BlockState state = composter;
        int culled = 0;
        while (state.getValue(ComposterBlock.LEVEL) < ComposterBlock.READY - 1) {
            Optional<ItemStack> worst = cullOne(ctx.getItemInHand());
            if (worst.isEmpty()) {
                break;
            }
            state = ComposterBlock.insertItem(ctx.getPlayer(), state, level, worst.get(), ctx.getClickedPos());
            culled++;
        }
        if (ctx.getPlayer() != null) {
            ctx.getPlayer().sendOverlayMessage(Component.translatable("item.cultivar.seed_satchel.culled", culled));
        }
        return culled > 0 ? InteractionResult.CONSUME : InteractionResult.PASS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack satchel = player.getItemInHand(hand);
        Dial dial = satchel.get(ToolsModule.SATCHEL_DIAL.get());
        if (!player.isShiftKeyDown() || dial == null) {
            if (level.isClientSide()) {
                openScreen.accept(hand); // see what's inside, take or void seeds, toggle auto-collect
            }
            return InteractionResult.SUCCESS;
        }
        if (!level.isClientSide()) {
            List<ResourceKey<Stat>> stats = CoreModule.STATS.getEntries().stream().map(h -> h.getKey()).toList();
            int next = (stats.indexOf(dial.stat()) + 1) % stats.size();
            satchel.set(ToolsModule.SATCHEL_DIAL.get(), new Dial(stats.get(next)));
            player.sendOverlayMessage(Component.translatable("item.cultivar.seed_satchel.sorting",
                    Component.translatable("stat.cultivar." + stats.get(next).identifier().getPath())));
            level.playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.4f, 1.6f);
        }
        return InteractionResult.SUCCESS;
    }

    // ---------------------------------------------------------------- satchel screen

    /** Set by the client module: opens the satchel screen for the satchel in that hand. */
    public static java.util.function.Consumer<InteractionHand> openScreen = hand -> {};

    public static List<Entry> entries(ItemStack satchel) {
        return contents(satchel).entries();
    }

    /** A sound only this player hears (their click in the screen). */
    private static void notify(net.minecraft.server.level.ServerPlayer player, net.minecraft.sounds.SoundEvent sound, float volume, float pitch) {
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), SoundSource.PLAYERS,
                player.getX(), player.getY(), player.getZ(), volume, pitch, player.getRandom().nextLong()));
    }

    /** Applies a screen action server-side, after checking the player really holds a satchel in that hand. */
    public static void apply(net.minecraft.server.level.ServerPlayer player, SatchelActionPayload p) {
        ItemStack satchel = player.getItemInHand(p.hand());
        if (!(satchel.getItem() instanceof SeedSatchelItem)) {
            return;
        }
        List<Entry> list = new ArrayList<>(contents(satchel).entries());
        switch (p.action()) {
            case TOGGLE_COLLECT -> {
                if (satchel.has(ToolsModule.SATCHEL_NO_COLLECT.get())) {
                    satchel.remove(ToolsModule.SATCHEL_NO_COLLECT.get());
                } else {
                    satchel.set(ToolsModule.SATCHEL_NO_COLLECT.get(), net.minecraft.util.Unit.INSTANCE);
                }
                notify(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 1.4f);
                return;
            }
            case VOID_UNASSAYED -> list.removeIf(e -> !e.known());
            case KEEP_BEST -> list = keepBest(list);
            case TAKE, VOID -> {
                if (p.index() < 0 || p.index() >= list.size()) {
                    return;
                }
                Entry e = list.remove(p.index());
                if (p.action() == SatchelActionPayload.Action.TAKE) {
                    player.getInventory().placeItemBackInInventory(e.toStack().copyWithCount(e.count()));
                }
            }
        }
        satchel.set(ToolsModule.SATCHEL_CONTENTS.get(), new Contents(list));
        notify(player, p.action() == SatchelActionPayload.Action.TAKE ? SoundEvents.BUNDLE_REMOVE_ONE : SoundEvents.COMPOSTER_FILL, 0.6f, 1f);
    }

    // ---------------------------------------------------------------- display

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return contents(stack).total() > 0;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13f * contents(stack).total() / CAPACITY);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return 0xD6B055;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        Contents c = contents(stack);
        c.species().ifPresentOrElse(
                g -> tooltip.accept(CultivarSeedItem.plantName(g).copy().append(" " + c.total() + "/" + CAPACITY).withStyle(ChatFormatting.GRAY)),
                () -> tooltip.accept(Component.translatable("item.cultivar.seed_satchel.empty").withStyle(ChatFormatting.DARK_GRAY)));
        Dial dial = stack.get(ToolsModule.SATCHEL_DIAL.get());
        if (dial != null) {
            tooltip.accept(Component.translatable("item.cultivar.seed_satchel.sorting",
                    Component.translatable("stat.cultivar." + dial.stat().identifier().getPath())).withStyle(ChatFormatting.GOLD));
        }
        if (stack.has(ToolsModule.SATCHEL_NO_COLLECT.get())) {
            tooltip.accept(Component.translatable("item.cultivar.seed_satchel.no_collect").withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
