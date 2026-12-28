package com.kragnoth.cultivar.content.bed;

import com.kragnoth.cultivar.content.core.genetics.Genetics;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.content.cloche.ClocheType;

import com.kragnoth.cultivar.api.genetics.Genome;
import com.kragnoth.cultivar.api.plant.Fertilizer;
import com.kragnoth.cultivar.content.crop.CropBlockEntity;
import com.kragnoth.cultivar.content.crop.CultivarSeedItem;
import com.kragnoth.cultivar.content.crop.TrellisBlock;
import com.kragnoth.cultivar.core.config.CultivarServerConfig;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.kragnoth.cultivar.core.plot.PlotTracker;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Planter Bed: a self-contained growing station under one trellis. Holds a soil (acts as it), seeds, fertilizer,
 * 9 output slots and 4000 mB of water. Every {@code cycle} ticks it plants an empty trellis above from the plot's
 * seeds, harvests a mature crop into the plot's outputs (produce only; seeds come from the Seed Satchel), and,
 * with water, gives the crop extra growth ticks and +1 humidity; it occasionally spends a fertilizer.
 */
public class PlanterBedBlockEntity extends com.simibubi.create.content.kinetics.base.KineticBlockEntity {
    /** Seed stock (4 slots, best kept), fertilizer, trellis and cloche supply, 9 outputs. */
    public static final int SEEDS = 0, SEED_SLOTS = 4, FERTILIZER = 4, TRELLIS = 5, CLOCHE = 6, OUT_START = 7, SLOTS = 16;
    public static final int CAPACITY = 4000;

    public final ItemStackHandler inventory = new ItemStackHandler(SLOTS) {
        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            if (level == null) {
                return false;
            }
            if (slot < SEED_SLOTS) {
                return TrellisBlock.genomeFor(stack, level).isPresent();
            }
            return switch (slot) {
                case FERTILIZER -> com.kragnoth.cultivar.content.core.lookup.FertilizerLookup.forItem(level, stack).isPresent();
                case TRELLIS -> stack.getItem() instanceof net.minecraft.world.item.BlockItem bi && bi.getBlock() instanceof TrellisBlock;
                case CLOCHE -> stack.getItem() instanceof com.kragnoth.cultivar.content.cloche.BellClocheItem;
                default -> true;
            };
        }

        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
            needsSync = true;
        }
    };

    /**
     * Automation: seeds, fertilizer, trellises and cloches go in. Normally only the crop outputs come out; while the
     * plot is in Dismantle mode every slot can be pulled, so the whole plot empties through its pipes.
     */
    public final IItemHandler automation = new IItemHandler() {
        @Override
        public int getSlots() {
            return SLOTS;
        }

        @Override
        public @NotNull ItemStack getStackInSlot(int slot) {
            return inventory.getStackInSlot(slot);
        }

        @Override
        public @NotNull ItemStack insertItem(int slot, @NotNull ItemStack stack, boolean simulate) {
            return slot < OUT_START ? inventory.insertItem(slot, stack, simulate) : stack;
        }

        @Override
        public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
            return slot >= OUT_START || isPlotDismantling() ? inventory.extractItem(slot, amount, simulate) : ItemStack.EMPTY;
        }

        @Override
        public int getSlotLimit(int slot) {
            return 64;
        }

        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            return slot < OUT_START && inventory.isItemValid(slot, stack);
        }
    };

    public final FluidTank tank = new FluidTank(CAPACITY, fs -> fs.getFluid().is(FluidTags.WATER)) {
        @Override
        protected void onContentsChanged() {
            setChanged();
            needsSync = true;
            syncWaterIfChanged();
        }
    };

    private @Nullable BlockState soil;
    /** Inventory/tank changed: send clients (goggles) an update, at most once a second. */
    private boolean needsSync;
    private boolean syncedWater;
    private int ticksSinceDrain;
    private final PlotTracker<PlanterBedBlockEntity> tracker =
            new PlotTracker<>(this, PlanterBedBlockEntity.class, BedNetwork.MAX_BEDS, b -> b.tracker);
    /** The plot's mode (Create value box, plot-wide; every bed of the plot holds the same value). */
    private com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollOptionBehaviour<BedMode> mode;
    /** This bed's trellis is a grafting frame the bed keeps re-arming (set when it sees a cross above). */
    private boolean breeding;

    public PlanterBedBlockEntity(BlockPos pos, BlockState state) {
        super(PlanterBedModule.BED_BE.get(), pos, state);
    }

    @Override
    public void addBehaviours(List<com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour> behaviours) {
        mode = new com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollOptionBehaviour<>(BedMode.class,
                Component.translatable("cultivar.bed.mode"), this,
                new com.simibubi.create.foundation.blockEntity.behaviour.CenteredSideValueBoxTransform((state, d) -> d.getAxis().isHorizontal()));
        mode.requiresWrench();
        mode.withCallback(i -> setPlotMode(BedMode.values()[Math.clamp(i, 0, BedMode.values().length - 1)]));
        behaviours.add(mode);
    }

    /** Work done toward the next cycle: |RPM| / 32 per tick, so 32 RPM keeps the configured cycle length. */
    private float cycleProgress;

    public @Nullable BlockState soil() {
        return soil;
    }

    public void setSoil(@Nullable BlockState soil) {
        if (level != null && soil != this.soil) {
            // New or emptied soil: conditioners applied to the old fill don't carry over.
            com.kragnoth.cultivar.content.soil.SoilAmendments.clear(level, worldPosition);
        }
        this.soil = soil;
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    public boolean hasWater() {
        return level != null && level.isClientSide() ? syncedWater : !tank.isEmpty();
    }

    private void syncWaterIfChanged() {
        if (level != null && !level.isClientSide() && syncedWater != !tank.isEmpty()) {
            syncedWater = !tank.isEmpty();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** The plot this bed belongs to, recomputed at most once per game tick. */
    public List<PlanterBedBlockEntity> cachedNetwork() {
        return tracker.members();
    }

    /** True if any bed in the plot has a redstone signal: the plot pauses, like every Cultivar machine. */
    public boolean isPlotPowered() {
        return tracker.isPowered();
    }

    /** This bed's own mode setting. */
    public BedMode mode() {
        return mode == null ? BedMode.HARVEST : mode.get();
    }

    /** The plot's mode: its leader's (lowest position), so a bed added to a plot follows the plot. */
    public BedMode plotMode() {
        PlanterBedBlockEntity leader = this;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            if (bed.worldPosition.asLong() < leader.worldPosition.asLong()) {
                leader = bed;
            }
        }
        return leader.mode();
    }

    /** Sets every bed of the plot to {@code next} (from the value panel, or tests). Server side. */
    public void setPlotMode(BedMode next) {
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            if (bed.mode != null && bed.mode.get() != next) {
                bed.mode.setValue(next.ordinal()); // its callback lands here again and finds nothing left to change
            }
            bed.setChanged();
            bed.needsSync = true;
        }
    }

    /** Dismantle mode: the plot strips down and lets pipes empty every slot. */
    public boolean isPlotDismantling() {
        return plotMode() == BedMode.DISMANTLE;
    }

    /** A neighbour changed (maybe redstone): re-check the plot's power on the next query. */
    void invalidatePower() {
        tracker.invalidatePower();
    }

    /** For game tests, which change redstone within one tick. */
    public void invalidatePowerForTests() {
        tracker.invalidatePower();
    }

    public boolean isBreeding() {
        return breeding;
    }

    // ---------------------------------------------------------------- work

    @Override
    public void invalidate() {
        tracker.forget();
        super.invalidate();
    }

    @Override
    public void tick() {
        super.tick();
        serverTick();
    }

    /**
     * Server work, driven by rotation like a Create machine: no rotation (or overstressed), no work and no water use.
     * Speed scales with RPM ({@link #workSpeed}); 32 RPM matches the configured cycle.
     */
    void serverTick() {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        float rpm = Math.abs(getSpeed());
        if (needsSync && server.getGameTime() % 20 == (worldPosition.asLong() & 15)) {
            needsSync = false;
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
        if (rpm <= 0 || isOverStressed()) {
            return;
        }
        boolean watered = !tank.isEmpty();
        if (watered && ++ticksSinceDrain >= CultivarServerConfig.BED_TICKS_PER_MB.get()) {
            ticksSinceDrain = 0;
            tank.drain(1, net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        }
        cycleProgress += (float) workSpeed(rpm, rpm > 32 && plotMode() == BedMode.BREED);
        if (cycleProgress < CultivarServerConfig.BED_CYCLE.get()) {
            return;
        }
        cycleProgress = 0;
        work(server, watered);
    }

    /** Work speed next to 32 RPM. Growing crops gains from RPM in full; breeding above 32 RPM gains less and less. */
    public static double workSpeed(float rpm, boolean breeding) {
        double speed = rpm / 32.0;
        return breeding && speed > 1 ? Math.pow(speed, CultivarServerConfig.BED_BREED_SPEED_CURVE.get()) : speed;
    }

    /**
     * One work cycle; public so game tests can drive it. The plot works as one breeding machine:
     * <ul>
     *   <li><b>Breeder beds</b> (a grafting frame above): extra breeding attempts with water, mutation fertilizer
     *       spent on the frame; a newborn child is taken as a seed into the plot's ranked stock and the frame is
     *       re-armed.</li>
     *   <li><b>Producer beds</b>: plant the best seed in stock; at maturity hold briefly if a breeder is next door
     *       (so it can parent), then harvest into the outputs, keep a seed if the stock has room, and swap the
     *       plant for a better seed of the same species if the stock has one.</li>
     * </ul>
     * Stock ranking uses {@link SeedQuality}; seeds pushed out of a full stock go to the outputs (cull them).
     */
    public void work(ServerLevel server, boolean watered) {
        BlockPos above = worldPosition.above();
        // Dismantle mode (wrench): the plot strips down (cloche and trellis back into stock, plants banked as seeds)
        // and lets its pipes empty everything (see automation). Redstone just pauses it.
        if (isPlotDismantling()) {
            strip(server, above);
            return;
        }
        if (isPlotPowered()) {
            return;
        }
        BedMode plotMode = plotMode();
        boolean frameSpot = isFrameSpot(plotMode);
        // Build: set a stocked trellis on an empty spot (a grafting frame on breeding squares), then cover it with a
        // stocked cloche.
        if (server.getBlockState(above).canBeReplaced() && server.getFluidState(above).isEmpty()) {
            Slot t = equipment(TRELLIS);
            if (t != null) {
                BlockState placed = ((TrellisBlock) ((net.minecraft.world.item.BlockItem) t.stack().getItem()).getBlock()).defaultBlockState();
                t.bed().inventory.extractItem(t.index(), 1, false);
                if (frameSpot) {
                    Slot second = equipment(TRELLIS); // a frame is two trellises crossed
                    if (second != null) {
                        second.bed().inventory.extractItem(second.index(), 1, false);
                        placed = placed.setValue(TrellisBlock.CROSS, true);
                    }
                }
                server.setBlock(above, placed, Block.UPDATE_ALL);
            }
            return;
        }
        if (!(server.getBlockEntity(above) instanceof CropBlockEntity crop) || crop.isSegment()) {
            breeding = false;
            return;
        }
        var random = server.random;
        BlockState trellis = server.getBlockState(above);
        // A child just born on this bed's frame (frame gone, plant there) is handled below, not reshaped.
        boolean childWaiting = breeding && crop.hasPlant() && !trellis.getValue(TrellisBlock.CROSS);
        if (!childWaiting && frameSpot != trellis.getValue(TrellisBlock.CROSS) && !TrellisBlock.hasSegmentAbove(server, above)) {
            if (reshape(server, above, trellis, crop, frameSpot)) {
                return;
            }
        }
        // Cloches go where they help: a Shade Cloche on a plant that needs it darker than here, a Lamp Cloche on one
        // that needs more light, a Bell Cloche on the rest. A cloche that no longer suits the plant (it was replanted
        // or upgraded) goes back into stock, and the right one goes on next cycle.
        if (crop.hasPlant() && !trellis.getValue(TrellisBlock.CROSS) && !TrellisBlock.hasSegmentAbove(server, above)
                && crop.segmentsMissing() == 0) {
            ClocheType want = wantedCloche(server, above, crop.genome().species().value());
            if (trellis.getValue(TrellisBlock.CLOCHE)) {
                if (trellis.getValue(TrellisBlock.CLOCHE_TYPE) != want) {
                    server.setBlock(above, trellis.setValue(TrellisBlock.CLOCHE, false), Block.UPDATE_ALL);
                    restock(server, above, new ItemStack(trellis.getValue(TrellisBlock.CLOCHE_TYPE).item()), CLOCHE);
                    return;
                }
            } else if (want != null) {
                Slot c = cloche(want);
                if (c != null && c.stack().getItem() instanceof com.kragnoth.cultivar.content.cloche.BellClocheItem cloche) {
                    trellis = cloche.fit(trellis);
                    server.setBlock(above, trellis, Block.UPDATE_ALL);
                    c.bed().inventory.extractItem(c.index(), 1, false);
                }
            }
        }

        if (crop.isCross()) {
            breeding = true;
            if (watered && random.nextInt(Math.max(1, CultivarServerConfig.BED_GROWTH_ODDS.get() / 5)) == 0) {
                BlockState frame = trellis;
                crop.plant().hurry(() -> frame.randomTick(server, above, random)); // breeding attempt
            }
            spendFertilizer(server, crop, random, above);
            return;
        }
        if (breeding) {
            if (crop.hasPlant()) {
                // A child was born on our frame: a new species goes to the outputs (pipes collect it), a child of a
                // species the plot already grows competes for the stock (losers go to the outputs). Then re-arm.
                ItemStack child = crop.seedStack();
                if (stocksSpecies(crop.genome())) {
                    offerSeed(child);
                } else {
                    output(server, above, child);
                }
                int spare = crop.trellises() - 1;
                crop.uproot();
                if (frameSpot) {
                    server.setBlock(above, server.getBlockState(above).setValue(TrellisBlock.CROSS, true), Block.UPDATE_ALL);
                } else {
                    breeding = false; // not a breeding square (any more): leave a plain trellis to grow on
                    if (spare > 0) {
                        restock(server, above, new ItemStack(trellis.getBlock(), spare), TRELLIS);
                    }
                }
                return;
            }
            breeding = false; // the frame was taken down by hand
        }
        if (!crop.hasPlant()) {
            (plotMode == BedMode.BREED ? rarestSeed() : bestSeed(null)).ifPresent(slot -> plantFrom(crop, slot));
            return;
        }
        if (crop.segmentsMissing() > 0 && trellis.getValue(TrellisBlock.CLOCHE)) {
            // A tall plant can't grow under a cloche: put the cloche back in stock so trellises can stack.
            server.setBlock(above, trellis.setValue(TrellisBlock.CLOCHE, false), Block.UPDATE_ALL);
            restock(server, above, new ItemStack(trellis.getValue(TrellisBlock.CLOCHE_TYPE).item()), CLOCHE);
            return;
        }
        BlockPos segment = crop.nextSegmentPos();
        if (segment != null) { // a tall plant: stack a stocked trellis on top so it can reach full height
            Slot t = equipment(TRELLIS);
            if (t != null) {
                server.setBlock(segment, ((TrellisBlock) ((net.minecraft.world.item.BlockItem) t.stack().getItem()).getBlock()).defaultBlockState(), Block.UPDATE_ALL);
                t.bed().inventory.extractItem(t.index(), 1, false);
                return;
            }
        }
        if (plotMode == BedMode.BREED) {
            // Breeding works on parents, not crops: never harvest (a ripe plant stays a parent for the frames beside
            // it), and as soon as the stock holds a better seed of this species, replant with it. The old plant goes
            // back to stock as a seed (or out, if the stock has better ones).
            Genome current = crop.genome();
            Optional<Slot> better = current == null ? Optional.empty() : bestSeed(current);
            if (better.isPresent()) {
                ItemStack old = crop.seedStack();
                crop.uproot();
                plantFrom(crop, better.get());
                offerSeed(old);
                return;
            }
            if (!crop.isMature()) {
                if (watered && random.nextInt(CultivarServerConfig.BED_GROWTH_ODDS.get()) == 0) {
                    trellis.randomTick(server, above, random);
                }
                spendFertilizer(server, crop, random, above);
            }
            return;
        }
        if (crop.isMature()) {
            if (!hasOutputRoom()) {
                return;
            }
            Genome before = crop.genome();
            ItemStack beforeSeed = crop.seedStack();
            List<ItemStack> drops = new ArrayList<>();
            crop.harvest(drops::add);
            drops.forEach(d -> output(server, above, d));
            int seeds = com.kragnoth.cultivar.content.tools.SeedSatchelItem.rollSeeds(before, false, random);
            for (int i = 0; i < seeds && stockHasRoom(); i++) {
                offerSeed(beforeSeed.copy());
            }
            // Upgrade: a better seed of the same species replaces this plant.
            bestSeed(before).ifPresent(slot -> {
                crop.uproot();
                plantFrom(crop, slot);
            });
            return;
        }
        if (watered && random.nextInt(CultivarServerConfig.BED_GROWTH_ODDS.get()) == 0) {
            trellis.randomTick(server, above, random);
        }
        spendFertilizer(server, crop, random, above);
    }

    /**
     * Breeding squares: in Breed mode, beds on one colour of a checkerboard (by position) carry grafting frames, so
     * every frame touches producers on its sides. A bed with no plot neighbour beside it stays a producer.
     */
    private boolean isFrameSpot(BedMode plotMode) {
        if (plotMode != BedMode.BREED || ((worldPosition.getX() + worldPosition.getZ()) & 1) == 0) {
            return false;
        }
        for (var d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            if (level != null && level.getBlockEntity(worldPosition.relative(d)) instanceof PlanterBedBlockEntity n
                    && cachedNetwork().contains(n)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Turns the trellis above into a grafting frame ({@code toFrame}) or back into a plain trellis, one step a cycle:
     * a cloche comes off first, a plant is banked as a seed (or harvested if ripe), then the frame is crossed with a
     * stocked trellis, or uncrossed with its spare trellis going back to stock. Returns true if it did something.
     */
    private boolean reshape(ServerLevel server, BlockPos above, BlockState trellis, CropBlockEntity crop, boolean toFrame) {
        if (trellis.getValue(TrellisBlock.CLOCHE)) {
            server.setBlock(above, trellis.setValue(TrellisBlock.CLOCHE, false), Block.UPDATE_ALL);
            restock(server, above, new ItemStack(trellis.getValue(TrellisBlock.CLOCHE_TYPE).item()), CLOCHE);
            return true;
        }
        if (crop.hasPlant()) {
            if (crop.isMature() && hasOutputRoom()) {
                List<ItemStack> drops = new ArrayList<>();
                crop.harvest(drops::add);
                drops.forEach(d -> output(server, above, d));
            }
            if (crop.hasPlant()) {
                offerSeed(crop.seedStack());
                crop.uproot();
            }
            return true;
        }
        if (toFrame) {
            Slot t = equipment(TRELLIS);
            if (t == null) {
                return false; // no trellis to cross with: stay a plain trellis (and a producer) for now
            }
            t.bed().inventory.extractItem(t.index(), 1, false);
            server.setBlock(above, trellis.setValue(TrellisBlock.CROSS, true), Block.UPDATE_ALL);
        } else {
            server.setBlock(above, trellis.setValue(TrellisBlock.CROSS, false), Block.UPDATE_ALL);
            restock(server, above, new ItemStack(trellis.getBlock()), TRELLIS);
            breeding = false;
        }
        return true;
    }

    /** Whether the plot stocks or grows {@code genome}'s species (else a child of it is a new species here). */
    private boolean stocksSpecies(@Nullable Genome genome) {
        if (genome == null || level == null) {
            return false;
        }
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                Optional<Genome> g = TrellisBlock.genomeFor(bed.inventory.getStackInSlot(i), level);
                if (g.isPresent() && g.get().species().is(genome.species())) {
                    return true;
                }
            }
            if (bed != this && level.getBlockEntity(bed.worldPosition.above()) instanceof CropBlockEntity c && !c.isCross() && c.hasPlant()
                    && c.genome() != null && c.genome().species().is(genome.species())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The cloche that suits {@code plant} on the trellis at {@code above}: Shade if only darker light satisfies its
     * light needs, Lamp if only brighter light does, else Bell (growth and humidity, no light change). Judged against
     * the spot's own light, ignoring any cloche already on it.
     */
    public static ClocheType wantedCloche(ServerLevel server, BlockPos above, com.kragnoth.cultivar.api.plant.Plant plant) {
        int here = server.getRawBrightness(above, 0);
        java.util.function.IntPredicate fits = light -> plant.requirements().stream()
                .filter(c -> c instanceof com.kragnoth.cultivar.content.core.condition.LightCondition)
                .map(c -> (com.kragnoth.cultivar.content.core.condition.LightCondition) c)
                .allMatch(l -> light >= l.min() && light <= l.max());
        if (fits.test(here)) {
            return ClocheType.BELL;
        }
        if (fits.test(Math.min(here, CultivarServerConfig.SHADE_MAX_LIGHT.get()))) {
            return ClocheType.SHADE;
        }
        if (fits.test(Math.max(here, CultivarServerConfig.LAMP_MIN_LIGHT.get()))) {
            return ClocheType.LAMP;
        }
        return ClocheType.BELL; // no cloche fixes its light; a Bell still helps growth
    }

    /** A stocked cloche of {@code type} anywhere in the plot. */
    private @Nullable Slot cloche(ClocheType type) {
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            if (bed.inventory.getStackInSlot(CLOCHE).getItem() instanceof com.kragnoth.cultivar.content.cloche.BellClocheItem c
                    && c.type() == type) {
                return new Slot(bed, CLOCHE);
            }
        }
        return null;
    }

    private @Nullable Slot equipment(int slot) {
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            if (!bed.inventory.getStackInSlot(slot).isEmpty()) {
                return new Slot(bed, slot);
            }
        }
        return null;
    }

    /** Puts a trellis or cloche back into the plot's supply, or the outputs if the supply is full. */
    private void restock(ServerLevel server, BlockPos at, ItemStack stack, int slot) {
        ItemStack rest = stack;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            rest = bed.inventory.insertItem(slot, rest, false);
            if (rest.isEmpty()) {
                return;
            }
        }
        output(server, at, rest);
    }

    private void strip(ServerLevel server, BlockPos above) {
        BlockState state = server.getBlockState(above);
        if (!(state.getBlock() instanceof TrellisBlock)) {
            breeding = false;
            return;
        }
        // Top of the stack first: segments come off before the base.
        BlockPos top = above;
        while (TrellisBlock.hasSegmentAbove(server, top) && top.getY() - above.getY() < CropBlockEntity.MAX_STACK - 1) {
            top = top.above();
        }
        BlockState topState = server.getBlockState(top);
        if (!top.equals(above)) {
            restock(server, above, new ItemStack(topState.getBlock()), TRELLIS);
            server.setBlock(top, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            return;
        }
        if (state.getValue(TrellisBlock.CLOCHE)) {
            server.setBlock(above, state.setValue(TrellisBlock.CLOCHE, false), Block.UPDATE_ALL);
            restock(server, above, new ItemStack(state.getValue(TrellisBlock.CLOCHE_TYPE).item()), CLOCHE);
            return;
        }
        int trellises = server.getBlockEntity(above) instanceof CropBlockEntity base ? base.trellises() : state.getValue(TrellisBlock.CROSS) ? 2 : 1;
        if (server.getBlockEntity(above) instanceof CropBlockEntity crop && crop.hasPlant()) {
            offerSeed(crop.seedStack());
            crop.uproot();
        }
        server.setBlock(above, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        restock(server, above, new ItemStack(state.getBlock(), trellises), TRELLIS);
        breeding = false;
    }

    private void spendFertilizer(ServerLevel server, CropBlockEntity crop, net.minecraft.util.RandomSource random, BlockPos above) {
        if (random.nextInt(CultivarServerConfig.BED_FERTILIZER_ODDS.get()) != 0) {
            return;
        }
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            Optional<Fertilizer> fert = com.kragnoth.cultivar.content.core.lookup.FertilizerLookup.forItem(server, bed.inventory.getStackInSlot(FERTILIZER));
            if (fert.isPresent()) {
                if (crop.fertilize(server, random, fert.get())) {
                    bed.inventory.extractItem(FERTILIZER, 1, false);
                    server.levelEvent(1505, above, 0);
                }
                return;
            }
        }
    }

    /** A seed slot in the plot: bed + slot index. */
    private record Slot(PlanterBedBlockEntity bed, int index) {
        ItemStack stack() {
            return bed.inventory.getStackInSlot(index);
        }
    }

    /**
     * Best seed in the plot's stock: overall when {@code than} is null, else of the same species and strictly
     * better than {@code than}.
     */
    private Optional<Slot> bestSeed(@Nullable Genome than) {
        Slot best = null;
        double bestScore = than == null ? Double.NEGATIVE_INFINITY : SeedQuality.score(than);
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                ItemStack s = bed.inventory.getStackInSlot(i);
                Optional<Genome> g = TrellisBlock.genomeFor(s, bed.level);
                if (g.isEmpty() || (than != null && !g.get().species().is(than.species()))) {
                    continue;
                }
                double score = SeedQuality.score(g.get());
                if (score > bestScore) {
                    bestScore = score;
                    best = new Slot(bed, i);
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * For an empty bed in Breed mode: the best stocked seed of whichever species grows on the fewest beds, so two
     * stocked species end up side by side and can cross.
     */
    private Optional<Slot> rarestSeed() {
        java.util.Map<net.minecraft.core.Holder<com.kragnoth.cultivar.api.plant.Plant>, Integer> growing = new java.util.HashMap<>();
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            if (level != null && level.getBlockEntity(bed.worldPosition.above()) instanceof CropBlockEntity crop && crop.hasPlant()) {
                growing.merge(crop.genome().species(), 1, Integer::sum);
            }
        }
        Slot best = null;
        int fewest = Integer.MAX_VALUE;
        double bestScore = 0;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                Optional<Genome> g = TrellisBlock.genomeFor(bed.inventory.getStackInSlot(i), bed.level);
                if (g.isEmpty()) {
                    continue;
                }
                int count = growing.getOrDefault(g.get().species(), 0);
                double score = SeedQuality.score(g.get());
                if (count < fewest || count == fewest && score > bestScore) {
                    fewest = count;
                    bestScore = score;
                    best = new Slot(bed, i);
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private void plantFrom(CropBlockEntity crop, Slot slot) {
        TrellisBlock.genomeFor(slot.stack(), slot.bed().level).ifPresent(g -> {
            if (crop.plant(g, slot.stack())) {
                slot.bed().inventory.extractItem(slot.index(), 1, false);
            }
        });
    }

    private boolean stockHasRoom() {
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                if (bed.inventory.getStackInSlot(i).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Adds a seed to the plot's stock: stacks with an identical genome, else takes a free slot, else replaces the
     * worst stocked seed if it's better (the loser goes to the outputs).
     */
    void offerSeed(ItemStack seed) {
        ItemStack rest = seed;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS && !rest.isEmpty(); i++) {
                if (!bed.inventory.getStackInSlot(i).isEmpty()) {
                    rest = bed.inventory.insertItem(i, rest, false);
                }
            }
        }
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS && !rest.isEmpty(); i++) {
                rest = bed.inventory.insertItem(i, rest, false);
            }
        }
        if (rest.isEmpty() || level == null) {
            return;
        }
        Genome incoming = TrellisBlock.genomeFor(rest, level).orElse(null);
        Slot worst = null;
        double worstScore = incoming == null ? Double.NEGATIVE_INFINITY : SeedQuality.score(incoming);
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                Optional<Genome> g = TrellisBlock.genomeFor(bed.inventory.getStackInSlot(i), level);
                if (g.isPresent() && SeedQuality.score(g.get()) < worstScore) {
                    worstScore = SeedQuality.score(g.get());
                    worst = new Slot(bed, i);
                }
            }
        }
        if (worst != null) {
            ItemStack loser = worst.stack().copy();
            worst.bed().inventory.setStackInSlot(worst.index(), rest);
            rest = loser;
        }
        if (level instanceof ServerLevel server) {
            output(server, worldPosition.above(), rest);
        }
    }

    private void output(ServerLevel server, BlockPos at, ItemStack stack) {
        ItemStack rest = insertOutput(stack);
        if (!rest.isEmpty()) {
            Block.popResource(server, at, rest);
        }
    }

    private boolean hasOutputRoom() {
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = OUT_START; i < SLOTS; i++) {
                if (bed.inventory.getStackInSlot(i).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private ItemStack insertOutput(ItemStack stack) {
        ItemStack rest = stack;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = OUT_START; i < SLOTS && !rest.isEmpty(); i++) {
                rest = bed.inventory.insertItem(i, rest, false);
            }
        }
        return rest;
    }

    public void dropContents() {
        if (level == null) {
            return;
        }
        for (int i = 0; i < SLOTS; i++) {
            Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY() + 0.5, worldPosition.getZ(), inventory.getStackInSlot(i));
            inventory.setStackInSlot(i, ItemStack.EMPTY);
        }
        if (soil != null) {
            Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY() + 0.5, worldPosition.getZ(), new ItemStack(soil.getBlock()));
        }
    }

    // ---------------------------------------------------------------- persistence / sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put("Inventory", inventory.serializeNBT(registries));
        tag.put("Tank", tank.writeToNBT(registries, new CompoundTag()));
        tag.putBoolean("Breeding", breeding);
        if (soil != null) {
            tag.put("Soil", NbtUtils.writeBlockState(soil));
        }
        if (clientPacket) {
            tag.putBoolean("Water", !tank.isEmpty());
        } else {
            tag.putFloat("CycleProgress", cycleProgress);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (clientPacket) {
            if (readClientState(tag, registries)) {
                rerender(); // only soil/water change the look; stock updates don't rebuild the chunk
            }
            return;
        }
        inventory.deserializeNBT(registries, tag.getCompound("Inventory"));
        tank.readFromNBT(registries, tag.getCompound("Tank"));
        breeding = tag.getBoolean("Breeding");
        if (tag.getBoolean("Dismantling") && mode != null) { // saves from before modes: the wrench toggle
            mode.value = BedMode.DISMANTLE.ordinal();
        }
        cycleProgress = tag.getFloat("CycleProgress");
        readClientState(tag, registries);
    }

    /** Returns whether anything that affects rendering (soil, water presence) changed. */
    private boolean readClientState(CompoundTag tag, HolderLookup.Provider registries) {
        BlockState oldSoil = soil;
        boolean oldWater = syncedWater;
        soil = tag.contains("Soil") ? NbtUtils.readBlockState(registries.lookupOrThrow(Registries.BLOCK), tag.getCompound("Soil")) : null;
        if (tag.contains("Water")) {
            syncedWater = tag.getBoolean("Water");
        }
        if (level != null && level.isClientSide()) {
            if (tag.contains("Inventory")) {
                inventory.deserializeNBT(registries, tag.getCompound("Inventory"));
            }
            if (tag.contains("Tank")) {
                tank.readFromNBT(registries, tag.getCompound("Tank"));
            }
            breeding = tag.getBoolean("Breeding");
        }
        return !java.util.Objects.equals(oldSoil, soil) || oldWater != syncedWater;
    }

    private void rerender() {
        if (level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
            // The crop above reads this bed's soil and water.
            level.sendBlockUpdated(worldPosition.above(), level.getBlockState(worldPosition.above()), level.getBlockState(worldPosition.above()), Block.UPDATE_IMMEDIATE);
        }
    }

    /** One line for Display Links: best stocked seed and output fullness. */
    public Component statusLine() {
        Genome best = null;
        int used = 0, outs = 0;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                Genome g = level == null ? null : TrellisBlock.genomeFor(bed.inventory.getStackInSlot(i), level).orElse(null);
                if (g != null && (best == null || SeedQuality.score(g) > SeedQuality.score(best))) {
                    best = g;
                }
            }
            for (int i = OUT_START; i < SLOTS; i++) {
                outs++;
                used += bed.inventory.getStackInSlot(i).isEmpty() ? 0 : 1;
            }
        }
        return best == null ? Component.translatable("cultivar.display.plot.empty", used, outs)
                : Component.translatable("cultivar.display.plot", CultivarSeedItem.plantName(best),
                String.format("%.0f", SeedQuality.score(best)), used, outs);
    }

    /** Plot-wide comparator: how full the plot's outputs are. */
    public int plotComparator() {
        int used = 0, total = 0;
        for (PlanterBedBlockEntity bed : cachedNetwork()) {
            for (int i = OUT_START; i < SLOTS; i++) {
                ItemStack s = bed.inventory.getStackInSlot(i);
                total++;
                if (!s.isEmpty()) {
                    used++;
                }
            }
        }
        return total == 0 ? 0 : (int) Math.ceil(used * 15.0 / total);
    }

    /** Whether the best plant or seed here is as good as beds can breed ({@code breedMaxStat}), but not yet perfect. */
    private boolean atLimit(List<PlanterBedBlockEntity> plot, @Nullable Genome stocked) {
        int limit = CultivarServerConfig.BED_BREED_MAX_STAT.get();
        java.util.stream.Stream<Genome> planted = level == null ? java.util.stream.Stream.empty() : plot.stream()
                .map(bed -> level.getBlockEntity(bed.getBlockPos().above()) instanceof CropBlockEntity crop ? crop.genome() : null);
        return java.util.stream.Stream.concat(planted, java.util.stream.Stream.of(java.util.Optional.ofNullable(stocked)).flatMap(java.util.Optional::stream))
                .filter(java.util.Objects::nonNull).anyMatch(g -> CoreModule.STATS.getEntries().stream()
                        .allMatch(s -> Genetics.expressed(g, s.getKey()) >= Math.min(limit, Genetics.max(s.getKey())))
                        && CoreModule.STATS.getEntries().stream().anyMatch(s -> Genetics.expressed(g, s.getKey()) < Genetics.max(s.getKey())));
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        super.addToGoggleTooltip(tooltip, isPlayerSneaking); // stress, like every Create machine
        List<PlanterBedBlockEntity> plot = cachedNetwork();
        int water = 0, seeds = 0, fert = 0, used = 0, outs = 0, breeders = 0;
        Genome best = null;
        for (PlanterBedBlockEntity bed : plot) {
            water += bed.tank.getFluidAmount();
            breeders += bed.breeding ? 1 : 0;
            fert += bed.inventory.getStackInSlot(FERTILIZER).getCount();
            for (int i = SEEDS; i < SEEDS + SEED_SLOTS; i++) {
                ItemStack s = bed.inventory.getStackInSlot(i);
                seeds += s.getCount();
                Genome g = level == null ? null : TrellisBlock.genomeFor(s, level).orElse(null);
                if (g != null && (best == null || SeedQuality.score(g) > SeedQuality.score(best))) {
                    best = g;
                }
            }
            for (int i = OUT_START; i < SLOTS; i++) {
                outs++;
                used += bed.inventory.getStackInSlot(i).isEmpty() ? 0 : 1;
            }
        }
        tooltip.add(Component.translatable("cultivar.bed.plot", plot.size(), breeders).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("cultivar.bed.mode.line", Component.translatable(plotMode().getTranslationKey()))
                .withStyle(plotMode() == BedMode.DISMANTLE ? ChatFormatting.RED : ChatFormatting.AQUA));
        if (isPlotPowered()) {
            tooltip.add(Component.translatable("cultivar.bed.paused").withStyle(ChatFormatting.YELLOW));
        }
        tooltip.add(Component.translatable("cultivar.bed.soil", soil == null
                ? Component.translatable("cultivar.bed.no_soil") : soil.getBlock().getName()).withStyle(ChatFormatting.GRAY));
        // Water is synced per bed only as "has water"; the exact plot total is server-side, shown via Jade.
        tooltip.add(Component.translatable("cultivar.bed.water_total", water, plot.size() * CAPACITY).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("cultivar.bed.stock", seeds, fert).withStyle(ChatFormatting.GRAY));
        if (best != null) {
            tooltip.add(Component.translatable("cultivar.bed.best", CultivarSeedItem.plantName(best),
                    String.format("%.0f", SeedQuality.score(best))).withStyle(ChatFormatting.GREEN));
        }
        if (plotMode() == BedMode.BREED && atLimit(plot, best)) {
            tooltip.add(Component.translatable("cultivar.bed.limit", CultivarServerConfig.BED_BREED_MAX_STAT.get()).withStyle(ChatFormatting.AQUA));
        }
        tooltip.add(Component.translatable("cultivar.bed.outputs", used, outs).withStyle(ChatFormatting.GRAY));
        return true;
    }

}
