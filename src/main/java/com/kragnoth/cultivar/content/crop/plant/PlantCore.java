package com.kragnoth.cultivar.content.crop.plant;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.condition.GrowthCondition;
import com.kragnoth.cultivar.api.condition.GrowthContext;
import com.kragnoth.cultivar.api.condition.GrowthResponse;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.genetics.Stat;
import com.kragnoth.cultivar.api.influence.InfluenceEffects;
import com.kragnoth.cultivar.api.plant.Fertilizer;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.api.plant.Product;
import com.kragnoth.cultivar.api.plant.Weed;
import com.kragnoth.cultivar.api.soil.Soil;
import com.kragnoth.cultivar.api.soil.SoilHost;
import com.kragnoth.cultivar.api.soil.SoilLevels;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.core.condition.Hydration;
import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.core.growth.GrowthMath;
import com.kragnoth.cultivar.content.core.lookup.SoilLookup;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.soil.SoilAmendments;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryFixedCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * One planted Cultivar plant: genome, growth stage and assay flag, plus everything a plant does on its own (grow on
 * random ticks, read its soil and environment, harvest by Gain, take cuttings, fertilize, save/load).
 *
 * <p>Holder-agnostic: the trellis ({@code CropBlockEntity}) adds breeding and stacked segments on top; a field
 * crop (planned: decorative planting straight on soil, no mutation or spread) needs only this plus a {@link Host}.
 * Anything both should share goes here, not in a holder.
 */
public final class PlantCore {
    /** What a holder supplies to its plant. */
    public interface Host {
        @Nullable
        Level level();

        /** Where the plant is rooted. */
        BlockPos rootPos();

        /** The soil block feeding it. */
        default BlockPos soilPos() {
            return rootPos().below();
        }

        /** Blocks of room the plant has to grow into (trellis stacks; 1 for single-block holders). */
        default int blocksAvailable() {
            return 1;
        }

        /** Extra Strength the holder grants (trellis tier). */
        default int strengthBonus() {
            return 0;
        }

        /** Combined crop influence here (server only; NONE elsewhere). */
        default InfluenceEffects influence() {
            return InfluenceEffects.NONE;
        }

        /** Persist and sync after any change. */
        void changed();
    }

    private final Host host;
    @Nullable
    private Genome genome;
    private int stage;
    private boolean assayed;
    /** Visible stats known from the plant's family; only an Assayer reads the hidden ones. */
    private boolean seen;
    /** Stages of this growth that came from fertilizer or a Trial Bed: they add no metals or gems (see {@link #naturalShare}). */
    private int forced;
    /** Ticking on borrowed time (see {@link #hurry}). */
    private boolean hurried;
    /** The sprinkler whose water counts as this plant's own growth, and when it last did. Not saved. */
    @Nullable
    private BlockPos waterer;
    private long wateredAt;
    @Nullable
    private Holder<Weed> weed;
    private int weedStage;
    private boolean warded;

    public PlantCore(Host host) {
        this.host = host;
    }

    // ---------------------------------------------------------------- state

    @Nullable
    public Genome genome() {
        return genome;
    }

    public boolean hasPlant() {
        return genome != null;
    }

    public int stage() {
        return stage;
    }

    @Nullable
    public Plant species() {
        return genome == null ? null : genome.species().value();
    }

    public boolean isMature() {
        return genome != null && stage >= species().matureStage();
    }

    public boolean isAssayed() {
        return assayed;
    }

    public void setAssayed(boolean known) {
        if (assayed != known) {
            assayed = known;
            host.changed();
        }
    }

    public boolean isSeen() {
        return seen && !assayed;
    }

    public void setSeen(boolean known) {
        if (seen != known) {
            seen = known;
            host.changed();
        }
    }

    /** Stats may be shown: the genome is assayed or known from its family, or the server doesn't require assaying. */
    public boolean statsKnown() {
        return assayed || seen || CultivarServerConfig.SPEC.isLoaded() && !CultivarServerConfig.REQUIRE_ASSAY.get();
    }

    public int stat(ResourceKey<Stat> stat) {
        return genome == null ? Genetics.min(stat) : Genetics.expressed(genome, stat);
    }

    /** Strength as growth checks use it: the genome's plus the holder's bonus. */
    public int strength() {
        return stat(CoreModule.STRENGTH.getKey()) + host.strengthBonus();
    }

    /** Sets genome, stage and assay flag in one go (planting, breeding, display). No planting rules. */
    public void set(@Nullable Genome newGenome, int atStage, boolean known) {
        genome = newGenome;
        assayed = newGenome != null && known;
        seen = false;
        forced = 0;
        stage = newGenome == null ? 0 : Math.max(0, Math.min(atStage, newGenome.species().value().matureStage()));
        host.changed();
    }

    public void setStage(int newStage) {
        if (genome != null && newStage != stage) {
            stage = Math.max(0, Math.min(newStage, species().matureStage()));
            forced = Math.min(forced, stage);
            host.changed();
        }
    }

    /** Lifts the living plant out (genome, stage, assay flag), leaving the holder empty. */
    public Optional<Uprooted> uproot() {
        if (genome == null) {
            return Optional.empty();
        }
        Uprooted out = new Uprooted(genome, stage, assayed, isSeen(), forced);
        set(null, 0, false);
        return Optional.of(out);
    }

    public record Uprooted(Genome genome, int stage, boolean assayed, boolean seen, int forced) {}

    /** A seed of this plant: assayed when the plant's genome is known (it's the same genome). */
    public ItemStack seedStack() {
        return CultivarSeedItem.of(genome, assayed, seen);
    }

    // ---------------------------------------------------------------- environment

    public Optional<Soil> soil() {
        Level level = host.level();
        return level == null ? Optional.empty() : SoilLookup.at(level, host.soilPos());
    }

    /** Humidity after water, heat and every registered humidity modifier (see {@link Hydration}). */
    public Optional<SoilLevels.Humidity> humidity() {
        return soil().map(s -> Hydration.effective(host.level(), host.soilPos(), s.humidity()));
    }

    public Optional<SoilLevels.Acidity> acidity() {
        return soil().map(s -> SoilAmendments.acidity(host.level(), host.soilPos(), s.acidity()));
    }

    public Optional<SoilLevels.Nutrients> nutrients() {
        return soil().map(s -> SoilAmendments.nutrients(host.level(), host.soilPos(), s.nutrients()));
    }

    /** The context growth conditions, blight habitats and mutation habitats are tested against. */
    public GrowthContext context(Optional<Soil> soil) {
        Level level = host.level();
        BlockPos soilPos = host.soilPos();
        return new GrowthContext(level, host.rootPos(), soil,
                soil.map(s -> Hydration.effective(level, soilPos, s.humidity())),
                soil.map(s -> SoilAmendments.acidity(level, soilPos, s.acidity())),
                soil.map(s -> SoilAmendments.nutrients(level, soilPos, s.nutrients())));
    }

    /** Maximum Strength makes a plant Hardy: it grows on any Cultivar soil regardless of the soil's properties. */
    public boolean isHardy() {
        return genome != null && stat(CoreModule.STRENGTH.getKey()) >= Genetics.max(CoreModule.STRENGTH.getKey());
    }

    /** The plant's growth requirements as they apply here (soil properties dropped when Hardy). */
    public List<GrowthCondition> requirements() {
        if (genome == null) {
            return List.of();
        }
        List<GrowthCondition> all = species().requirements();
        return isHardy() ? all.stream().filter(c -> !c.isSoilProperty()).toList() : all;
    }

    /** How the plant responds to where it stands right now. {@code ideal} skips requirements (Trial Bed). */
    public GrowthResponse response(boolean ideal) {
        Optional<Soil> soil = soil();
        if (soil.isEmpty()) {
            return GrowthResponse.INFERTILE;
        }
        return ideal ? GrowthResponse.FERTILE : GrowthCondition.testAll(requirements(), context(soil), strength());
    }

    // ---------------------------------------------------------------- growth

    /** One random tick of growth: kill, wither a stage, grow a stage by chance, or nothing. */
    public void tickGrowth(RandomSource random, boolean ideal) {
        if (genome == null) {
            return;
        }
        switch (response(ideal)) {
            case KILL -> {
                puff(12);
                set(null, 0, false);
            }
            case LETHAL -> {
                puff(4); // a visible cue across the field that this plant is in trouble
                setStage(stage - 1);
            }
            case FERTILE -> {
                if (hasRoomToGrow() && random.nextDouble() < growthChance()) {
                    forced += ideal || hurried ? 1 : 0;
                    setStage(stage + 1);
                }
            }
            case INFERTILE -> { }
        }
    }

    /** Grey smoke at the plant (server side): it is withering or dying. */
    private void puff(int count) {
        if (host.level() instanceof net.minecraft.server.level.ServerLevel server) {
            BlockPos p = host.rootPos();
            server.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE, p.getX() + 0.5, p.getY() + 0.4, p.getZ() + 0.5,
                    count, 0.25, 0.25, 0.25, 0.01);
        }
    }

    /** Not yet ripe and the holder has room for the next stage (tall plants need trellis segments or air above). */
    public boolean hasRoomToGrow() {
        return genome != null && stage < species().matureStage() && species().blocksAt(stage + 1) <= host.blocksAvailable();
    }

    /** Chance one random tick advances a stage when conditions are met (soil, Growth stat, config, influences). */
    public double growthChance() {
        if (genome == null) {
            return 0;
        }
        double multiplier = CultivarServerConfig.SPEC.isLoaded() ? CultivarServerConfig.GROWTH_MULTIPLIER.get() : 1.0;
        return GrowthMath.growthChance(species(), stat(CoreModule.GROWTH.getKey()), soil().map(Soil::growthModifier).orElse(1f),
                multiplier, host.influence()) * soilSpeed();
    }

    /** How much soil preferences slow this plant: {@code wrongSoilSpeed} for each one missed, 1 when all are met. */
    public double soilSpeed() {
        Optional<Soil> soil = soil();
        if (genome == null || soil.isEmpty() || SoilLookup.isIdealHost(host.level(), host.soilPos())) {
            return 1;
        }
        double each = CultivarServerConfig.SPEC.isLoaded() ? CultivarServerConfig.WRONG_SOIL_SPEED.get() : 0.5;
        double speed = 1;
        GrowthContext context = context(soil);
        for (GrowthCondition c : requirements()) {
            if (c.onlySlows() && c.test(context, strength()) == GrowthResponse.INFERTILE) {
                speed *= each;
            }
        }
        return speed;
    }

    // ---------------------------------------------------------------- lucky weeds

    /** A lucky weed growing here, beside the plant or on its own. */
    @Nullable
    public Holder<Weed> weed() {
        return weed;
    }

    public int weedStage() {
        return weedStage;
    }

    public boolean hasRipeWeed() {
        return weed != null && weedStage >= weed.value().stages() - 1;
    }

    /** Weedbane was used here: no new weed takes root. */
    public boolean isWarded() {
        return warded;
    }

    public void setWarded(boolean ward) {
        if (warded != ward) {
            warded = ward;
            host.changed();
        }
    }

    public void setWeed(@Nullable Holder<Weed> newWeed, int newStage) {
        weed = newWeed;
        weedStage = newWeed == null ? 0 : Math.max(0, Math.min(newStage, newWeed.value().stages() - 1));
        host.changed();
    }

    /** Picks a ripe weed. Alone on its trellis it grows again from the start (slowly: {@code weedTrellisSpeed}); beside a plant it is gone. */
    public boolean pickWeed(Consumer<ItemStack> drops) {
        if (!hasRipeWeed() || host.level() == null) {
            return false;
        }
        roll(weed.value().rakeProducts(), drops, host.level().getRandom());
        setWeed(hasPlant() ? null : weed, 0);
        return true;
    }

    /** A player's click at {@code pos}: picks a ripe weed there, if any. Both sides. */
    public boolean clickWeed(Level level, BlockPos pos) {
        if (!hasRipeWeed()) {
            return false;
        }
        if (!level.isClientSide()) {
            pickWeed(drop -> Block.popResource(level, pos, drop));
            level.playSound(null, pos, SoundEvents.CROP_BREAK, SoundSource.BLOCKS, 1f, 1f);
            level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1f, 1.2f);
        }
        return true;
    }

    /** Weeds whose habitat this spot meets: the soil (with its water/cloche/heat shifts) and the light here. */
    public List<Holder<Weed>> eligibleWeeds() {
        Optional<Soil> soil = soil();
        if (soil.isEmpty()) {
            return List.of();
        }
        GrowthContext context = context(soil);
        List<Holder<Weed>> out = new java.util.ArrayList<>();
        host.level().registryAccess().registryOrThrow(CultivarRegistries.WEED).holders().forEach(w -> {
            if (GrowthCondition.testAll(w.value().habitat(), context, 1) == GrowthResponse.FERTILE) {
                out.add(w);
            }
        });
        return out;
    }

    /** One random tick of weeds: rarely a new one takes root; one already here grows, and sparkles once ripe. */
    public void tickWeeds(ServerLevel level, RandomSource random, InfluenceEffects influence) {
        if (hurried || !CultivarServerConfig.WEEDS_ENABLED.get()) {
            return;
        }
        BlockPos root = host.rootPos();
        if (weed == null) {
            double odds = CultivarServerConfig.WEED_CHANCE.get() * influence.weedMultiplier();
            if (level.getBlockState(host.soilPos()).getBlock() instanceof SoilHost soilHost) {
                odds *= soilHost.weedMultiplier(level, host.soilPos());
            }
            double roll = random.nextDouble();
            double best = level.registryAccess().registryOrThrow(CultivarRegistries.WEED).stream().mapToDouble(Weed::spawnChance).max().orElse(0);
            if (warded || roll >= best * odds) {
                return;
            }
            List<Holder<Weed>> weeds = eligibleWeeds();
            if (!weeds.isEmpty()) {
                Holder<Weed> found = weeds.get(random.nextInt(weeds.size()));
                if (roll < found.value().spawnChance() * odds) {
                    setWeed(found, 0);
                    sparkle(level, root, 12);
                    level.playSound(null, root, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1f, 0.8f);
                }
            }
            return;
        }
        Weed w = weed.value();
        if (hasRipeWeed()) {
            sparkle(level, root, 4);
            if (w.lethal() && stage > 0 && random.nextInt(4) == 0) {
                setStage(stage - 1);
            }
        } else if (random.nextDouble() < w.growthChance() * soil().map(Soil::growthModifier).orElse(0f)
                * (hasPlant() ? 1 : CultivarServerConfig.WEED_TRELLIS_SPEED.get())) {
            setWeed(weed, weedStage + 1);
        }
    }

    private static void sparkle(ServerLevel level, BlockPos p, int count) {
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, count, 0.3, 0.3, 0.3, 0);
    }

    /**
     * Advances a growing plant {@code fertilizer.potency()} stages, only where it could grow and only as far as the
     * holder has room. Returns whether anything happened (so the item is only spent when it does).
     */
    public boolean fertilize(Fertilizer fertilizer, boolean ideal) {
        if (genome == null || isMature() || response(ideal) != GrowthResponse.FERTILE) {
            return false;
        }
        Plant plant = species();
        int target = Math.min(plant.matureStage(), stage + fertilizer.potency());
        while (target > stage && plant.blocksAt(target) > host.blocksAvailable()) {
            target--;
        }
        if (target == stage) {
            return false;
        }
        forced += target - stage;
        setStage(target);
        return true;
    }

    /** Shrinks the plant to fit when its holder loses room (a trellis segment removed). */
    public void clampToSpace() {
        if (genome == null) {
            return;
        }
        int s = stage;
        while (s > 0 && species().blocksAt(s) > host.blocksAvailable()) {
            s--;
        }
        setStage(s);
    }

    // ---------------------------------------------------------------- harvest & drops

    /** Picks a ripe weed, and harvests a mature plant: product rolls by Gain, then back to the after-harvest stage. */
    public boolean harvest(Consumer<ItemStack> drops) {
        Level level = host.level();
        boolean picked = pickWeed(drops);
        if (!isMature() || level == null) {
            return picked;
        }
        Plant plant = species();
        int after = Math.min(plant.afterHarvestStage(), plant.matureStage());
        // Tall plants yield per segment cut (3-tall cane back to 1 = 2 harvests), like cutting vanilla cane.
        int segmentsCut = Math.max(1, plant.blocksAt(stage) - plant.blocksAt(after));
        for (int i = 0; i < segmentsCut; i++) {
            rollProducts(drops, level.random);
        }
        setStage(after);
        return true;
    }

    /** One harvest's products: one roll of the product list per Gain-derived roll. */
    public void rollProducts(Consumer<ItemStack> drops, RandomSource random) {
        if (genome == null) {
            return;
        }
        int rolls = GrowthMath.harvestRolls(stat(CoreModule.GAIN.getKey()));
        for (int i = 0; i < rolls; i++) {
            roll(species().products(), drops, random, naturalShare());
        }
    }

    /** Products that only natural growth yields: metals and gems. */
    public static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> NATURAL_ONLY = net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM, com.kragnoth.cultivar.Cultivar.id("natural_growth_only"));

    /**
     * How much of its metals and gems the next harvest gives: the share of this growth that was the plant's own. Fertilizer
     * hurries breeding, seeds and every other crop, but would otherwise turn a maxed ore bloom into diamonds by the click.
     */
    public double naturalShare() {
        if (genome == null || forced <= 0 || CultivarServerConfig.SPEC.isLoaded() && CultivarServerConfig.FERTILIZED_ORES.get()) {
            return 1;
        }
        return 1 - Math.min(1.0, forced / (double) Math.max(1, species().matureStage()));
    }

    /** Runs {@code tick} as extra growth: it counts like fertilizer for metals and gems, and lucky weeds sit it out. */
    public void hurry(Runnable tick) {
        hurried = true;
        try {
            tick.run();
        } finally {
            hurried = false;
        }
    }

    /** True for the first sprinkler to water this plant, for as long as it keeps coming; any others only {@link #hurry} it. */
    public boolean isMainSprinkler(BlockPos sprinkler, long now) {
        if (waterer != null && !waterer.equals(sprinkler) && now - wateredAt < 2400) {
            return false;
        }
        waterer = sprinkler.immutable();
        wateredAt = now;
        return true;
    }

    /** Carries {@link #naturalShare}'s count over when a plant is moved. */
    public void setForced(int stages) {
        int next = genome == null ? 0 : Math.max(0, Math.min(stages, stage));
        if (forced != next) {
            forced = next;
            host.changed();
        }
    }

    public int forced() {
        return forced;
    }

    /** Rolls a product list once (clip and rake products use this too). */
    public static void roll(List<Product> products, Consumer<ItemStack> drops, RandomSource random) {
        roll(products, drops, random, 1);
    }

    private static void roll(List<Product> products, Consumer<ItemStack> drops, RandomSource random, double natural) {
        for (Product product : products) {
            if (random.nextFloat() < product.chance() * (natural < 1 && product.item().is(NATURAL_ONLY) ? natural : 1)) {
                int count = product.min() + random.nextInt(Math.max(1, product.max() - product.min() + 1));
                if (count > 0) {
                    drops.accept(new ItemStack(product.item(), count));
                }
            }
        }
    }

    /** What breaking the holder gives back: the seed, plus a harvest and spare seeds if mature (like breaking ripe wheat). */
    public void collectBreakDrops(Consumer<ItemStack> drops) {
        Level level = host.level();
        if (hasRipeWeed() && level != null) {
            roll(weed.value().rakeProducts(), drops, level.getRandom());
        }
        if (genome != null && level != null) {
            drops.accept(seedStack());
            if (isMature()) {
                rollProducts(drops, level.random);
                int spare = CultivarServerConfig.HAND_HARVEST_SEEDS.get()
                        ? com.kragnoth.cultivar.content.tools.SeedSatchelItem.rollSeeds(genome, true, level.random) : 0;
                if (spare > 0) {
                    drops.accept(seedStack().copyWithCount(spare));
                }
            }
        }
    }

    /** Snipping needs a plant past its second stage. */
    public boolean canTakeCutting() {
        return genome != null && stage >= 2;
    }

    /**
     * Snips the plant: it drops back one stage and gives a Cutting with its exact genome. A mature plant also yields
     * its clip products. Returns false if the plant is too young.
     */
    public boolean clip(Consumer<ItemStack> drops) {
        Level level = host.level();
        if (!canTakeCutting() || level == null) {
            return false;
        }
        if (isMature()) {
            roll(species().clipProducts(), drops, level.random);
        }
        ItemStack cutting = com.kragnoth.cultivar.content.tools.CuttingItem.of(genome);
        if (assayed) {
            cutting.set(CoreModule.ASSAYED.get(), Unit.INSTANCE);
        }
        CultivarSeedItem.markSeen(cutting, isSeen());
        drops.accept(cutting);
        setStage(stage - 1);
        return true;
    }

    /** For comparators: 0 empty, 1–14 growth progress, 15 mature. */
    public int comparatorSignal() {
        if (genome == null) {
            return 0;
        }
        if (isMature()) {
            return 15;
        }
        return 1 + (13 * stage) / Math.max(1, species().matureStage());
    }

    // ---------------------------------------------------------------- persistence

    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        // Always write stage: an empty tag is skipped by the client, which would leave a ghost plant after uprooting.
        tag.putInt("stage", stage);
        if (assayed) {
            tag.putBoolean("assayed", true);
        }
        if (isSeen()) {
            tag.putBoolean("seen", true);
        }
        if (forced > 0) {
            tag.putInt("forced", forced);
        }
        if (genome != null) {
            Genome.CODEC.encodeStart(ops, genome).resultOrPartial(Cultivar.LOGGER::error).ifPresent(t -> tag.put("genome", t));
        }
        if (weed != null) {
            RegistryFixedCodec.create(CultivarRegistries.WEED).encodeStart(ops, weed)
                    .resultOrPartial(Cultivar.LOGGER::error).ifPresent(t -> tag.put("weed", t));
            tag.putInt("weed_stage", weedStage);
        }
        if (warded) {
            tag.putBoolean("weedbane", true);
        }
    }

    /** Entries removed from datapacks fail to decode: the plant or weed is dropped instead of crashing. */
    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        genome = tag.contains("genome", Tag.TAG_COMPOUND)
                ? Genome.CODEC.parse(ops, tag.get("genome")).resultOrPartial(Cultivar.LOGGER::warn).orElse(null)
                : null;
        stage = genome == null ? 0 : Math.min(tag.getInt("stage"), genome.species().value().matureStage());
        assayed = genome != null && tag.getBoolean("assayed");
        seen = genome != null && tag.getBoolean("seen");
        forced = genome == null ? 0 : tag.getInt("forced");
        weed = tag.contains("weed")
                ? RegistryFixedCodec.create(CultivarRegistries.WEED).parse(ops, tag.get("weed")).resultOrPartial(Cultivar.LOGGER::warn).orElse(null)
                : null;
        weedStage = weed == null ? 0 : tag.getInt("weed_stage");
        warded = tag.getBoolean("weedbane");
    }
}
