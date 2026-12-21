package com.kragnoth.cultivar.content.vault;

import java.util.List;
import com.kragnoth.cultivar.Cultivar;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.saveddata.SavedDataType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Where a broken Seed Vault's seeds wait: the world's save data, keyed by an id that the dropped item carries (with a
 * small summary for its tooltip). So a vault item costs the same however many seeds it holds, in player saves and on
 * the network. Placing the item takes the seeds back out; an item that is destroyed leaves its entry behind.
 */
public final class VaultStash extends SavedData {
    /** The item component: which stash entry, and how many seeds / species, for the tooltip. */
    public record Contents(UUID id, long total, int species) {
        public static final Codec<Contents> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("id").forGetter(Contents::id),
                Codec.LONG.fieldOf("total").forGetter(Contents::total),
                Codec.INT.fieldOf("species").forGetter(Contents::species)
        ).apply(i, Contents::new));
        public static final StreamCodec<ByteBuf, Contents> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Contents::id,
                ByteBufCodecs.VAR_LONG, Contents::total,
                ByteBufCodecs.VAR_INT, Contents::species,
                Contents::new);
    }

    /** Seeds stay raw NBT here, so an entry whose plant is missing right now isn't lost. */
    private record Entry(UUID id, List<Tag> seeds) {
        private static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("Id").forGetter(Entry::id),
                ExtraCodecs.NBT.listOf().fieldOf("Seeds").forGetter(Entry::seeds)
        ).apply(i, Entry::new));
    }

    private static final SavedDataType<VaultStash> TYPE = new SavedDataType<>(Cultivar.id("seed_vaults"), VaultStash::new,
            Entry.CODEC.listOf().fieldOf("Vaults").codec().xmap(VaultStash::new,
                    s -> s.entries.entrySet().stream().map(e -> new Entry(e.getKey(), e.getValue())).toList()));

    private final Map<UUID, List<Tag>> entries = new HashMap<>();

    private VaultStash() {}

    private VaultStash(List<Entry> saved) {
        saved.forEach(e -> entries.put(e.id(), e.seeds()));
    }

    public static VaultStash get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** Files a vault's saved seeds; returns the new entry's id. */
    public UUID put(List<Tag> seeds) {
        UUID id = UUID.randomUUID();
        entries.put(id, seeds);
        setDirty();
        return id;
    }

    /** Removes and returns an entry, or null if it was already taken (a creative copy of the item, say). */
    public @Nullable List<Tag> take(UUID id) {
        List<Tag> seeds = entries.remove(id);
        if (seeds != null) {
            setDirty();
        }
        return seeds;
    }

    public int size() {
        return entries.size();
    }
}
