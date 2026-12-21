package com.kragnoth.cultivar.client.soil;

import com.kragnoth.cultivar.client.ClientModule;
import com.kragnoth.cultivar.content.soil.Amendment;
import com.kragnoth.cultivar.content.soil.SoilAmendments;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Map;

/**
 * Client side of soil conditioners: drops the amendment copy on logout, and puffs a faint coloured dust off amended
 * soil nearby (white lime, yellow sulfur, dark compost...) so bare soil shows it too, not just soil under a trellis.
 */
public final class SoilClientModule implements ClientModule {
    private static final int RADIUS_CHUNKS = 2;

    @Override
    public String id() {
        return "soil";
    }

    @Override
    public void onConstructClient(IEventBus modBus, ModContainer container) {
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> SoilAmendments.clearClient());
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> ambient());
    }

    private static void ambient() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || mc.isPaused() || level.getGameTime() % 10 != 0) {
            return;
        }
        RandomSource rand = level.getRandom();
        ChunkPos centre = mc.player.chunkPosition();
        for (int dx = -RADIUS_CHUNKS; dx <= RADIUS_CHUNKS; dx++) {
            for (int dz = -RADIUS_CHUNKS; dz <= RADIUS_CHUNKS; dz++) {
                Map<BlockPos, Amendment> chunk = SoilAmendments.clientChunk(level.dimension(), ChunkPos.pack(centre.x() + dx, centre.z() + dz));
                chunk.forEach((pos, a) -> {
                    if (rand.nextInt(4) == 0) {
                        level.addParticle(new DustParticleOptions(colour(a, rand), 0.7f),
                                pos.getX() + 0.15 + rand.nextDouble() * 0.7, pos.getY() + 1.05, pos.getZ() + 0.15 + rand.nextDouble() * 0.7,
                                0, 0.02, 0);
                    }
                });
            }
        }
    }

    /** One of the amended properties, picked at random when several are set. */
    private static int colour(Amendment a, RandomSource rand) {
        int[] steps = {a.acidity(), a.nutrients(), a.humidity()};
        int pick;
        do {
            pick = rand.nextInt(3);
        } while (steps[pick] == 0);
        boolean up = steps[pick] > 0;
        return switch (pick) {
            case 0 -> up ? 0xF2F2E0 : 0xEDD633;
            case 1 -> up ? 0x54331A : 0xB8A880;
            default -> up ? 0x598CF2 : 0xDBAD6B;
        };
    }
}
