package com.kragnoth.cultivar.api.event;

import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Plant;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What a player does with Cultivar's crops, on the game event bus, server side. Machines without a player (harvesters,
 * beds) don't fire these; Deployers do, with their fake player. Breaking a field crop is a normal {@code BlockDropsEvent}.
 */
public abstract class CropEvent extends Event {
    private final Player player;

    protected CropEvent(Player player) {
        this.player = player;
    }

    public Player getPlayer() {
        return player;
    }

    /** A seed, cutting or transplanted plant was put in a trellis or field soil. The stage it starts at can be changed. */
    public static class Planted extends CropEvent {
        private final BlockPos pos;
        private final Genome genome;
        private int stage;

        public Planted(Player player, BlockPos pos, Genome genome, int stage) {
            super(player);
            this.pos = pos;
            this.genome = genome;
            this.stage = stage;
        }

        public BlockPos getPos() {
            return pos;
        }

        public Genome getGenome() {
            return genome;
        }

        public int getStage() {
            return stage;
        }

        /** Capped at the mature stage, and at what the plant has room for. */
        public void setStage(int stage) {
            this.stage = stage;
        }

        /** Returns the stage to start at. */
        public static int post(@Nullable Player player, BlockPos pos, Genome genome, int stage) {
            return player == null ? stage : NeoForge.EVENT_BUS.post(new Planted(player, pos, genome, stage)).getStage();
        }
    }

    /** A ripe plant was harvested in place, by hand or with a Seed Satchel. The drops can be changed. */
    public static class Harvested extends CropEvent {
        private final BlockPos pos;
        private final Genome genome;
        private final List<ItemStack> drops;

        public Harvested(Player player, BlockPos pos, Genome genome, List<ItemStack> drops) {
            super(player);
            this.pos = pos;
            this.genome = genome;
            this.drops = drops;
        }

        /** Where the plant is rooted. */
        public BlockPos getPos() {
            return pos;
        }

        public Genome getGenome() {
            return genome;
        }

        /** What will drop; changes count. */
        public List<ItemStack> getDrops() {
            return drops;
        }

        /** Returns what to drop. */
        public static List<ItemStack> post(@Nullable Player player, BlockPos pos, @Nullable Genome genome, List<ItemStack> drops) {
            return player == null || genome == null ? drops
                    : NeoForge.EVENT_BUS.post(new Harvested(player, pos, genome, new ArrayList<>(drops))).getDrops();
        }
    }

    /** A player learned plant species they didn't know. */
    public static class Discovered extends CropEvent {
        private final Set<ResourceKey<Plant>> plants;

        public Discovered(ServerPlayer player, Set<ResourceKey<Plant>> plants) {
            super(player);
            this.plants = Set.copyOf(plants);
        }

        public Set<ResourceKey<Plant>> getPlants() {
            return plants;
        }
    }
}
