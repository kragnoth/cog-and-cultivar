package com.kragnoth.cultivar.content.vault;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Where a broken Seed Vault's seeds wait: the world's save data, keyed by an id that the dropped item carries (with a
 * small summary for its tooltip). So a vault item costs the same however many seeds it holds, in player saves and on
 * the network. Placing the item takes the seeds back out; an item that is destroyed leaves its entry behind.
 */
public final class VaultStash extends SavedData {
    private static final String NAME = "cultivar_seed_vaults";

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

    private final Map<UUID, ListTag> entries = new HashMap<>();

    public static VaultStash get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(VaultStash::new, VaultStash::load, null), NAME);
    }

    private static VaultStash load(CompoundTag tag, HolderLookup.Provider registries) {
        VaultStash stash = new VaultStash();
        ListTag list = tag.getList("Vaults", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.getCompound(i);
            stash.entries.put(e.getUUID("Id"), e.getList("Seeds", Tag.TAG_COMPOUND));
        }
        return stash;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        entries.forEach((id, seeds) -> {
            CompoundTag e = new CompoundTag();
            e.putUUID("Id", id);
            e.put("Seeds", seeds);
            list.add(e);
        });
        tag.put("Vaults", list);
        return tag;
    }

    /** Files a vault's saved seeds; returns the new entry's id. */
    public UUID put(ListTag seeds) {
        UUID id = UUID.randomUUID();
        entries.put(id, seeds);
        setDirty();
        return id;
    }

    /** Removes and returns an entry, or null if it was already taken (a creative copy of the item, say). */
    public @Nullable ListTag take(UUID id) {
        ListTag seeds = entries.remove(id);
        if (seeds != null) {
            setDirty();
        }
        return seeds;
    }

    public int size() {
        return entries.size();
    }
}
