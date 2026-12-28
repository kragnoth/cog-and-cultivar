package com.kragnoth.cultivar.content.vault;

import net.minecraft.world.level.storage.ValueOutput;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.mojang.serialization.Codec;
import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import com.kragnoth.cultivar.content.bed.SeedQuality;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Seed Vault's contents: one entry per distinct seed (genome + assayed or not) with a count, never one item stack
 * per seed, so a vault holding millions of seeds stays a few hundred entries. Distinct genomes are capped
 * ({@code seed_vault.maxGenomes}); counts are unbounded longs.
 *
 * <p>"Best" means the highest-ranked assayed seed (the Planter Bed's weighted {@link SeedQuality}, ties to the larger
 * pile); a species with no assayed seeds falls back to its largest unassayed pile, unranked (its stats are unknown).
 */
public final class VaultStorage {
    /** A distinct seed: its genome and what is known of it (assayed, or visible stats only). */
    public record Key(Genome genome, boolean assayed, boolean seen) {
        public Key(Genome genome, boolean assayed) {
            this(genome, assayed, false);
        }

        /** Its visible stats are known, so it can be ranked. */
        public boolean known() {
            return assayed || seen;
        }

        public ResourceKey<Plant> species() {
            return genome.species().unwrapKey().orElseThrow();
        }

        public ItemStack stack(int count) {
            return CultivarSeedItem.of(genome, assayed, seen).copyWithCount(count);
        }

        public double score() {
            return SeedQuality.score(genome);
        }
    }

    /** One species: how many assayed and unassayed seeds the vault holds. */
    public record SpeciesTotal(ResourceKey<Plant> species, long assayed, long unassayed) {
        public long total() {
            return assayed + unassayed;
        }
    }

    /** How a species' assayed seeds are ordered in the detail view: overall quality, or one stat. */
    public enum Sort { QUALITY, GROWTH, GAIN, STRENGTH, VIGOUR, COUNT }

    private final Map<Key, Long> counts = new LinkedHashMap<>();
    private final Runnable onChange;
    private long total;
    private int version;
    /** Bumped when a kind of seed appears or runs out (or {@link #reorder} is called): the ranked layout must change. */
    private int layoutVersion;
    private boolean countsMoved;
    private List<Key> ranked = List.of();
    private int rankedVersion = -1;

    public VaultStorage(Runnable onChange) {
        this.onChange = onChange;
    }

    public static int maxGenomes() {
        return CultivarServerConfig.SPEC.isLoaded() ? CultivarServerConfig.VAULT_MAX_GENOMES.get() : 4096;
    }

    /** A key for {@code stack} if the vault takes it: a Cultivar seed with a genome and no other changes (names etc.). */
    public static @Nullable Key keyOf(ItemStack stack) {
        if (!(stack.getItem() instanceof CultivarSeedItem)) {
            return null;
        }
        Genome genome = stack.get(CoreModule.GENOME.get());
        if (genome == null || genome.species().unwrapKey().isEmpty()) {
            return null;
        }
        Key key = new Key(genome, stack.has(CoreModule.ASSAYED.get()), stack.has(CoreModule.SEEN.get()));
        return ItemStack.isSameItemSameComponents(stack, key.stack(1)) ? key : null;
    }

    /** Stores what it can; returns the remainder. */
    public ItemStack insert(ItemStack stack, boolean simulate) {
        Key key = keyOf(stack);
        if (key == null || stack.isEmpty() || (!counts.containsKey(key) && counts.size() >= maxGenomes())) {
            return stack;
        }
        if (!simulate) {
            if (!counts.containsKey(key)) {
                layoutVersion++;
            }
            counts.merge(key, (long) stack.getCount(), Long::sum);
            total += stack.getCount();
            changed();
        }
        return ItemStack.EMPTY;
    }

    /** Takes up to {@code max} of exactly {@code key}. */
    public ItemStack extract(Key key, int max, boolean simulate) {
        long have = counts.getOrDefault(key, 0L);
        int n = (int) Math.min(have, Math.min(max, 64));
        if (n <= 0) {
            return ItemStack.EMPTY;
        }
        if (!simulate) {
            if (have == n) {
                counts.remove(key);
                layoutVersion++;
            } else {
                counts.put(key, have - n);
            }
            total -= n;
            changed();
        }
        return key.stack(n);
    }

    public long count(Key key) {
        return counts.getOrDefault(key, 0L);
    }

    /**
     * Seed order within a species, best first: assayed seeds by quality score (ties: the larger pile), then unassayed
     * seeds by pile size. Everything that hands out "the best seed" (hands, the screen, automation) ranks by this.
     */
    private Comparator<Key> rank() {
        return Comparator.<Key>comparingInt(k -> k.known() ? 0 : 1)
                .thenComparing(Comparator.<Key>comparingDouble(k -> k.known() ? k.score() : 0).reversed())
                .thenComparing(Comparator.<Key>comparingLong(this::count).reversed());
    }

    /** The best seed of {@code species} (see {@link #rank}), or null if there is none. */
    public @Nullable Key best(ResourceKey<Plant> species) {
        Key best = null;
        Comparator<Key> rank = rank();
        for (Key k : counts.keySet()) {
            if (k.species().equals(species) && (best == null || rank.compare(k, best) < 0)) {
                best = k;
            }
        }
        return best;
    }

    /**
     * Every kind of seed held: species most-stocked first, each species' seeds best first ({@link #rank}). Cached; the
     * order is rebuilt when a kind appears or runs out, and by {@link #reorder} (counts alone shifting doesn't move
     * slots under a pipe or storage bus mid-scan).
     */
    public List<Key> ranked() {
        if (rankedVersion != layoutVersion) {
            rankedVersion = layoutVersion;
            countsMoved = false;
            Map<ResourceKey<Plant>, List<Key>> by = new java.util.HashMap<>();
            counts.keySet().forEach(k -> by.computeIfAbsent(k.species(), x -> new ArrayList<>()).add(k));
            List<Key> out = new ArrayList<>(counts.size());
            Comparator<Key> rank = rank();
            for (SpeciesTotal s : species()) {
                List<Key> keys = by.get(s.species());
                keys.sort(rank);
                out.addAll(keys);
            }
            ranked = out;
        }
        return ranked;
    }

    /** Re-sorts {@link #ranked} if counts moved since it was built (called now and then by the block). */
    public void reorder() {
        if (countsMoved) {
            layoutVersion++;
        }
    }

    /** The largest unassayed pile of {@code species}, or null. */
    public @Nullable Key unassayed(ResourceKey<Plant> species) {
        Key out = null;
        for (var e : counts.entrySet()) {
            if (!e.getKey().known() && e.getKey().species().equals(species) && (out == null || e.getValue() > counts.get(out))) {
                out = e.getKey();
            }
        }
        return out;
    }

    /** Every species held, most seeds first. */
    public List<SpeciesTotal> species() {
        Map<ResourceKey<Plant>, long[]> by = new LinkedHashMap<>();
        counts.forEach((k, n) -> by.computeIfAbsent(k.species(), s -> new long[2])[k.known() ? 0 : 1] += n);
        List<SpeciesTotal> out = new ArrayList<>();
        by.forEach((s, n) -> out.add(new SpeciesTotal(s, n[0], n[1])));
        out.sort(Comparator.comparingLong(SpeciesTotal::total).reversed().thenComparing(t -> t.species().identifier().toString()));
        return out;
    }

    /** A species' assayed seeds, in {@code sort} order (best first). */
    public List<Map.Entry<Key, Long>> assayed(ResourceKey<Plant> species, Sort sort) {
        List<Map.Entry<Key, Long>> out = new ArrayList<>();
        for (var e : counts.entrySet()) {
            if (e.getKey().known() && e.getKey().species().equals(species)) {
                out.add(Map.entry(e.getKey(), e.getValue()));
            }
        }
        Comparator<Map.Entry<Key, Long>> order = switch (sort) {
            case QUALITY -> Comparator.comparingDouble(e -> e.getKey().score());
            case COUNT -> Comparator.comparingLong(Map.Entry::getValue);
            default -> Comparator.comparingInt(e -> stat(e.getKey().genome(), sort.name().toLowerCase(java.util.Locale.ROOT)));
        };
        out.sort(order.reversed().thenComparing(Map.Entry::getValue, Comparator.reverseOrder()));
        return out;
    }

    private static int stat(Genome genome, String path) {
        for (var stat : CoreModule.STATS.getEntries()) {
            if (stat.getId().getPath().equals(path)) {
                return com.kragnoth.cultivar.content.core.genetics.Genetics.expressed(genome, stat.getKey(),
                        com.kragnoth.cultivar.content.core.genetics.Genetics.current());
            }
        }
        return 0;
    }

    public long total() {
        return total;
    }

    public int distinct() {
        return counts.size();
    }

    /** Bumped on every change, so open screens know to refresh. */
    public int version() {
        return version;
    }

    public boolean isEmpty() {
        return counts.isEmpty();
    }

    /** Every stored seed as stacks of up to 64 (for dropping when broken). Large vaults drop a lot. */
    /** Empties the store (its seeds were saved elsewhere first). */
    public void clear() {
        counts.clear();
        total = 0;
        layoutVersion++;
        changed();
    }

    private void changed() {
        version++;
        countsMoved = true;
        onChange.run();
    }

    /** Applies automation's committed moves (counts to add or take) in one go. */
    void apply(Map<Key, Long> moves) {
        boolean any = false;
        for (var e : moves.entrySet()) {
            long have = count(e.getKey());
            long now = Math.max(0, have + e.getValue());
            if (now == have) {
                continue;
            }
            any = true;
            if (now == 0) {
                counts.remove(e.getKey());
            } else {
                counts.put(e.getKey(), now);
            }
            if (now == 0 || have == 0) {
                layoutVersion++;
            }
            total += now - have;
        }
        if (any) {
            changed();
        }
    }

    /** One entry as saved. A genome whose plant was removed by a datapack fails to decode and is dropped, like the Ledger. */
    public record Saved(Genome genome, boolean assayed, boolean seen, long count) {
        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                Genome.CODEC.fieldOf("Genome").forGetter(Saved::genome),
                Codec.BOOL.optionalFieldOf("Assayed", false).forGetter(Saved::assayed),
                Codec.BOOL.optionalFieldOf("Seen", false).forGetter(Saved::seen),
                Codec.LONG.fieldOf("Count").forGetter(Saved::count)
        ).apply(i, Saved::new));
    }

    public void save(ValueOutput.TypedOutputList<Saved> out) {
        counts.forEach((k, n) -> out.add(new Saved(k.genome(), k.assayed(), k.seen(), n)));
    }

    public void load(Iterable<Saved> saved) {
        counts.clear();
        total = 0;
        for (Saved e : saved) {
            if (e.count() > 0 && e.genome().species().unwrapKey().isPresent()) {
                counts.merge(new Key(e.genome(), e.assayed(), e.seen()), e.count(), Long::sum);
                total += e.count();
            }
        }
        layoutVersion++;
        version++;
    }

    /** The contents as raw NBT, for {@link VaultStash}: decoded only when the vault is placed again. */
    public List<Tag> saveRaw(HolderLookup.Provider registries) {
        List<Tag> out = new ArrayList<>();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        counts.forEach((k, n) -> Saved.CODEC.encodeStart(ops, new Saved(k.genome(), k.assayed(), k.seen(), n)).result().ifPresent(out::add));
        return out;
    }

    public void loadRaw(List<Tag> raw, HolderLookup.Provider registries) {
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        load(raw.stream().flatMap(t -> Saved.CODEC.parse(ops, t).result().stream()).toList());
    }
}
