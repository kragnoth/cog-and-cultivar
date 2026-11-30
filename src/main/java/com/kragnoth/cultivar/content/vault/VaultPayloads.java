package com.kragnoth.cultivar.content.vault;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.genetics.Genome;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;

/**
 * Seed Vault screen traffic. Only screens that are open get data, and only what they show: the species list (one row
 * per species, a few hundred at most) and one page of one species' seeds at a time. Nothing scales with how many
 * seeds the vault holds.
 */
public final class VaultPayloads {
    private VaultPayloads() {}

    /** Server → client: every species in the vault with its assayed and unassayed counts, most first. */
    public record SpeciesList(int containerId, List<Species> rows) implements CustomPacketPayload {
        public record Species(ResourceLocation species, long assayed, long unassayed) {
            static final StreamCodec<ByteBuf, Species> CODEC = StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, Species::species, ByteBufCodecs.VAR_LONG, Species::assayed,
                    ByteBufCodecs.VAR_LONG, Species::unassayed, Species::new);
        }

        public static final Type<SpeciesList> TYPE = new Type<>(Cultivar.id("vault_species"));
        public static final StreamCodec<ByteBuf, SpeciesList> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SpeciesList::containerId, Species.CODEC.apply(ByteBufCodecs.list()), SpeciesList::rows,
                SpeciesList::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Which page of which species, in which order. */
    public record Page(ResourceLocation species, int sort, int page, int pages) {
        static final StreamCodec<ByteBuf, Page> CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, Page::species, ByteBufCodecs.VAR_INT, Page::sort,
                ByteBufCodecs.VAR_INT, Page::page, ByteBufCodecs.VAR_INT, Page::pages, Page::new);
    }

    /** Server → client: one page of one species' assayed seeds (in sort order), and its unassayed count. */
    public record Detail(int containerId, Page page, List<Row> rows, long unassayed) implements CustomPacketPayload {
        public record Row(Genome genome, long count) {
            static final StreamCodec<RegistryFriendlyByteBuf, Row> CODEC = StreamCodec.composite(
                    Genome.STREAM_CODEC, Row::genome, ByteBufCodecs.VAR_LONG, Row::count, Row::new);
        }

        public static final Type<Detail> TYPE = new Type<>(Cultivar.id("vault_detail"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Detail> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Detail::containerId, Page.CODEC.cast(), Detail::page,
                Row.CODEC.apply(ByteBufCodecs.list()), Detail::rows, ByteBufCodecs.VAR_LONG, Detail::unassayed, Detail::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Client → server, from the vault screen. The server re-checks everything against the open menu.
     * <ul>
     *   <li>TAKE_BEST: the target species' best seed, a stack or ({@code one}) a single seed;</li>
     *   <li>OPEN: show the target species' seeds, at the target page and sort;</li>
     *   <li>CLOSE: back to the species list;</li>
     *   <li>TAKE_GENOME: exactly {@code genome} (assayed);</li>
     *   <li>TAKE_UNASSAYED: {@code species}' unassayed seeds.</li>
     * </ul>
     */
    public record Action(int containerId, Kind kind, Page target, Optional<Genome> genome, boolean one) implements CustomPacketPayload {
        public enum Kind { TAKE_BEST, OPEN, CLOSE, TAKE_GENOME, TAKE_UNASSAYED }

        public static Action of(int containerId, Kind kind, ResourceLocation species, int sort, int page, Optional<Genome> genome, boolean one) {
            return new Action(containerId, kind, new Page(species, sort, page, 0), genome, one);
        }

        public static final Type<Action> TYPE = new Type<>(Cultivar.id("vault_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Action> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Action::containerId,
                ByteBufCodecs.VAR_INT.map(i -> Kind.values()[Math.floorMod(i, Kind.values().length)], Kind::ordinal).cast(), Action::kind,
                Page.CODEC.cast(), Action::target, ByteBufCodecs.optional(Genome.STREAM_CODEC), Action::genome,
                ByteBufCodecs.BOOL.cast(), Action::one, Action::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
