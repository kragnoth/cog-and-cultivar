package com.kragnoth.cultivar.gametest;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.api.CultivarRegistries;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Runs on a real dedicated server in CI ({@code ./gradlew runGameTestServer}). If any common code
 * touches a client-only class, the server crashes before these tests run, and the PR fails.
 * Only active in dev/CI: NeoForge ignores game tests in production.
 */
public final class ServerSmokeTests {
    private ServerSmokeTests() {}

    @CultivarTest
    public static void registriesPresent(GameTestHelper helper) {
        RegistryAccess access = helper.getLevel().registryAccess();
        access.lookupOrThrow(CultivarRegistries.SOIL);
        access.lookupOrThrow(CultivarRegistries.PLANT);
        access.lookupOrThrow(CultivarRegistries.MUTATION);
        access.lookupOrThrow(CultivarRegistries.WEED);
        access.lookupOrThrow(CultivarRegistries.FERTILIZER);
        access.lookupOrThrow(CultivarRegistries.CROP_INFLUENCE);
        helper.assertTrue(CultivarRegistries.STAT.size() >= 4, "Expected the four core stats to be registered");
        helper.succeed();
    }

    @CultivarTest
    public static void modulesLoaded(GameTestHelper helper) {
        helper.assertTrue(Cultivar.modules().stream().anyMatch(m -> m.id().equals("core")), "Core module not loaded");
        helper.succeed();
    }
}
