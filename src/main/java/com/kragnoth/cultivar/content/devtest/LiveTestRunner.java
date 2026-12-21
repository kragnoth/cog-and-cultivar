package com.kragnoth.cultivar.content.devtest;

import net.minecraft.gametest.framework.GameTestInstance;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Holder;
import com.kragnoth.cultivar.Cultivar;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestTicker;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.gametest.framework.RetryOptions;
import net.minecraft.gametest.framework.StructureGridSpawner;
import net.minecraft.gametest.framework.StructureUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.gametest.GameTestHooks;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Runs Cultivar's own game tests (the ones CI runs on a dedicated server) inside a live world: the player's modpack,
 * with every other mod loaded, so conflicts show up too. Built on vanilla's game test framework, which a normal
 * (production) game doesn't tick: this class ticks the runner itself. The tests' environment sets noon and puts the time back.
 *
 * <p>Tests build their plots in a grid next to the player and flatten the ground there, so the command asks for
 * confirmation and {@link #clear} removes the plots afterwards.
 */
final class LiveTestRunner {
    @Nullable
    private static GameTestRunner running;
    @Nullable
    private static MultipleTestTracker tracker;
    private static final List<BoundingBox> plots = new ArrayList<>();
    @Nullable
    private static ServerLevel plotLevel;

    private LiveTestRunner() {}

    /** Cultivar's tests, optionally only those whose class or method name contains {@code filter}. */
    static List<Holder.Reference<GameTestInstance>> tests(HolderLookup.Provider registries, @Nullable String filter) {
        String f = filter == null ? "" : filter.toLowerCase(Locale.ROOT);
        return registries.lookupOrThrow(Registries.TEST_INSTANCE).listElements()
                .filter(t -> t.key().identifier().getNamespace().equals(Cultivar.MOD_ID))
                .filter(t -> t.key().identifier().getPath().contains(f))
                .sorted(Comparator.comparing(t -> t.key().identifier().getPath()))
                .toList();
    }

    static boolean isRunning() {
        return tracker != null && !tracker.isDone();
    }

    static int run(CommandSourceStack source, @Nullable String filter) {
        if (isRunning()) {
            source.sendFailure(Component.literal("Tests are already running: wait for the summary, or /test cultivarclear to stop."));
            return 0;
        }
        List<Holder.Reference<GameTestInstance>> functions = tests(source.registryAccess(), filter);
        if (functions.isEmpty()) {
            source.sendFailure(Component.literal("No Cultivar tests match \"" + filter + "\"."));
            return 0;
        }
        ServerLevel level = source.getLevel();
        clear(source, false);
        BlockPos at = BlockPos.containing(source.getPosition());
        BlockPos corner = new BlockPos(at.getX() + 4, level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, at).getY() + 1, at.getZ() + 4);
        List<GameTestInfo> infos = functions.stream()
                .map(f -> new GameTestInfo(f, Rotation.NONE, level, RetryOptions.noRetries()))
                .toList();
        GameTestRunner runner = GameTestRunner.Builder.fromInfo(infos, level)
                .newStructureSpawner(new StructureGridSpawner(corner, 8, false))
                .build();
        MultipleTestTracker t = new MultipleTestTracker(runner.getTestInfos());
        t.addListener(new Reporter(source, t, level));
        running = runner;
        tracker = t;
        plotLevel = level;
        source.sendSuccess(() -> Component.literal("Running " + infos.size() + " Cultivar tests south-east of you...").withStyle(ChatFormatting.AQUA), false);
        runner.start();
        return infos.size();
    }

    /** Production servers don't tick game tests: tick them while a live run is active. */
    static void serverTick() {
        if (running != null && !GameTestHooks.isGametestEnabled()) {
            GameTestTicker.SINGLETON.tick();
        }
    }

    /** Stops a run and removes every test plot it built. */
    static int clear(CommandSourceStack source, boolean say) {
        GameTestTicker.SINGLETON.clear();
        running = null;
        tracker = null;
        int n = plots.size();
        if (plotLevel != null) {
            for (BoundingBox box : plots) {
                StructureUtils.clearSpaceForStructure(box, plotLevel);
            }
        }
        plots.clear();
        if (say) {
            source.sendSuccess(() -> Component.literal(n == 0 ? "No test plots to clear." : "Cleared " + n + " test plots."), false);
        }
        return n;
    }

    /** Per-test chat lines (failures with their message and a click to teleport there) and the final summary. */
    private record Reporter(CommandSourceStack source, MultipleTestTracker tracker, ServerLevel level) implements GameTestListener {
        @Override
        public void testStructureLoaded(GameTestInfo info) {
            plots.add(info.getTestInstanceBlockEntity().getStructureBoundingBox());
        }

        @Override
        public void testPassed(GameTestInfo info, GameTestRunner runner) {
            finishIfDone();
        }

        @Override
        public void testFailed(GameTestInfo info, GameTestRunner runner) {
            BlockPos p = info.getTestBlockPos();
            Throwable error = info.getError();
            MutableComponent line = Component.literal("✗ " + info.id().getPath()).withStyle(ChatFormatting.RED)
                    .append(Component.literal(": " + (error == null ? "failed" : error.getMessage())).withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(" [go]").withStyle(s -> s.withColor(ChatFormatting.YELLOW)
                            .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(
                                    "/tp @s " + p.getX() + " " + (p.getY() + 2) + " " + (p.getZ() - 2)))));
            source.sendSystemMessage(line);
            finishIfDone();
        }

        @Override
        public void testAddedForRerun(GameTestInfo oldTest, GameTestInfo newTest, GameTestRunner runner) {
            tracker.addTestToTrack(newTest);
        }

        private void finishIfDone() {
            if (!tracker.isDone()) {
                return;
            }
            running = null;
            int total = tracker.getTotalCount(), failed = tracker.getFailedRequiredCount() + tracker.getFailedOptionalCount();
            source.sendSystemMessage(failed == 0
                    ? Component.literal("✓ All " + total + " Cultivar tests passed in this world.").withStyle(ChatFormatting.GREEN)
                    : Component.literal(failed + " of " + total + " Cultivar tests failed (listed above). Plots stay for a look;"
                            + " /test cultivarclear removes them.").withStyle(ChatFormatting.RED));
        }
    }
}
