package com.kragnoth.cultivar.gametest;

import com.kragnoth.cultivar.Cultivar;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Registers every {@link CultivarTest} method as a test function, {@code cultivar:<class>/<method>}. The matching
 * {@code data/cultivar/test_instance} entries are generated (see {@link CultivarTest}) and always loaded, so
 * {@code /test cultivar} works in a normal game too, not only in dev runs.
 */
public final class GameTests {
    private static final DeferredRegister<Consumer<GameTestHelper>> FUNCTIONS =
            DeferredRegister.create(Registries.TEST_FUNCTION, Cultivar.MOD_ID);

    private static final List<Class<?>> CLASSES = List.of(
            AssayTests.class,
            BreedingRunTests.class,
            ClocheLightTests.class,
            CompatDataTests.class,
            CreateFarmingTests.class,
            CropTests.class,
            EngineTests.class,
            FieldCropTests.class,
            FrameTests.class,
            HarvestAllCropsTests.class,
            InfluenceTests.class,
            KnowledgeTests.class,
            OllaTests.class,
            OreBloomTests.class,
            PackToolsTests.class,
            PlanterBedTests.class,
            ReadoutTests.class,
            SeedVaultTests.class,
            ServerSmokeTests.class,
            SoilConditionerTests.class,
            SprinklerTests.class,
            ToolTests.class,
            TrialBedTests.class,
            WeedTests.class,
            WorldgenTests.class);

    private GameTests() {}

    public static void register(IEventBus modBus) {
        for (Class<?> c : CLASSES) {
            String folder = snake(c.getSimpleName().replaceFirst("Tests$", ""));
            for (Method m : c.getDeclaredMethods()) {
                if (m.isAnnotationPresent(CultivarTest.class)) {
                    FUNCTIONS.register(folder + "/" + snake(m.getName()), () -> helper -> run(m, helper));
                }
            }
        }
        FUNCTIONS.register(modBus);
    }

    private static void run(Method test, GameTestHelper helper) {
        try {
            test.invoke(null, helper);
        } catch (InvocationTargetException e) { // the framework tells assertion failures from crashes by type
            if (!(e.getCause() instanceof net.minecraft.gametest.framework.GameTestException)) { // the framework hides these
                com.mojang.logging.LogUtils.getLogger().error("{} crashed", test.getName(), e.getCause());
            }
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String snake(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
