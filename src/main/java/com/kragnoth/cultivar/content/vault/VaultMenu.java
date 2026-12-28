package com.kragnoth.cultivar.content.vault;

import com.kragnoth.cultivar.api.CultivarRegistries;
import com.kragnoth.cultivar.api.plant.Plant;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The Seed Vault's screen: an input slot and the player's inventory as real slots; everything else (the species list,
 * a species' ranked seeds) travels as {@link VaultPayloads}, only while the screen is open and only a page at a time.
 * Server side, the menu re-sends whatever the screen shows whenever the vault changes.
 */
public class VaultMenu extends AbstractContainerMenu {
    /** Rows in a species' detail page. */
    public static final int PAGE_ROWS = 5;
    public static final int INPUT_X = 152, INPUT_Y = 112;

    private final BlockPos pos;
    /** Server: seeds dropped in go straight into the vault. Client: a plain holder for the slot. */
    private final SimpleContainer input = new SimpleContainer(1) {
        @Override
        public void setChanged() {
            super.setChanged();
            ItemStack s = getItem(0);
            SeedVaultBlockEntity v = player == null || player.level().isClientSide() ? null : vault();
            if (!s.isEmpty() && v != null) {
                ItemStack rest = v.storage.insert(s, false);
                if (rest != s) { // a full vault hands the stack straight back: setting it again would never end
                    setItem(0, rest);
                }
            }
        }

        @Override
        public boolean canPlaceItem(int slot, ItemStack stack) {
            return VaultStorage.keyOf(stack) != null;
        }
    };
    private final Player player;
    private int sentVersion = -1;
    /** Server: the species page the screen is showing, if any. */
    private @Nullable VaultPayloads.Page open;

    // Client copies of what the server sent.
    public List<VaultPayloads.SpeciesList.Species> species = List.of();
    public @Nullable VaultPayloads.Detail detail;

    public VaultMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public VaultMenu(int id, Inventory inv, BlockPos pos) {
        super(VaultModule.VAULT_MENU.get(), id);
        this.pos = pos;
        this.player = inv.player;
        addSlot(new Slot(input, 0, INPUT_X, INPUT_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return VaultStorage.keyOf(stack) != null;
            }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inv, col + row * 9 + 9, 8 + col * 18, 140 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inv, col, 8 + col * 18, 198));
        }
    }

    public BlockPos pos() {
        return pos;
    }

    private @Nullable SeedVaultBlockEntity vault() {
        return player.level().getBlockEntity(pos) instanceof SeedVaultBlockEntity v ? v : null;
    }

    @Override
    public boolean stillValid(Player player) {
        return vault() != null && player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5) <= 64;
    }

    /** Shift-click from the inventory: seeds into the vault. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (index == 0 || !slot.hasItem() || VaultStorage.keyOf(slot.getItem()) == null) {
            return ItemStack.EMPTY;
        }
        SeedVaultBlockEntity v = vault();
        if (v != null && !player.level().isClientSide()) {
            slot.set(v.storage.insert(slot.getItem(), false));
        }
        return ItemStack.EMPTY;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        clearContainer(player, input);
    }

    /** Server, every tick the menu is open: re-send what the screen shows if the vault changed. */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        SeedVaultBlockEntity v = vault();
        if (v == null || !(player instanceof ServerPlayer sp) || v.storage.version() == sentVersion) {
            return;
        }
        sentVersion = v.storage.version();
        List<VaultPayloads.SpeciesList.Species> rows = new ArrayList<>();
        for (var t : v.storage.species()) {
            rows.add(new VaultPayloads.SpeciesList.Species(t.species().location(), t.assayed(), t.unassayed()));
        }
        PacketDistributor.sendToPlayer(sp, new VaultPayloads.SpeciesList(containerId, rows));
        if (open != null) {
            sendDetail(sp, v, open);
        }
    }

    private void sendDetail(ServerPlayer sp, SeedVaultBlockEntity v, VaultPayloads.Page want) {
        ResourceKey<Plant> species = ResourceKey.create(CultivarRegistries.PLANT, want.species());
        VaultStorage.Sort sort = VaultStorage.Sort.values()[Math.floorMod(want.sort(), VaultStorage.Sort.values().length)];
        var all = v.storage.assayed(species, sort);
        int pages = Math.max(1, (all.size() + PAGE_ROWS - 1) / PAGE_ROWS);
        int page = Math.clamp(want.page(), 0, pages - 1);
        List<VaultPayloads.Detail.Row> rows = new ArrayList<>();
        for (int i = page * PAGE_ROWS; i < Math.min(all.size(), (page + 1) * PAGE_ROWS); i++) {
            rows.add(new VaultPayloads.Detail.Row(all.get(i).getKey().genome(), all.get(i).getValue()));
        }
        long raw = v.storage.species().stream().filter(t -> t.species().equals(species)).mapToLong(VaultStorage.SpeciesTotal::unassayed)
                .findFirst().orElse(0);
        open = new VaultPayloads.Page(want.species(), sort.ordinal(), page, pages);
        PacketDistributor.sendToPlayer(sp, new VaultPayloads.Detail(containerId, open, rows, raw));
    }

    /** Server: a click from the screen. */
    public void handle(ServerPlayer sp, VaultPayloads.Action action) {
        SeedVaultBlockEntity v = vault();
        if (v == null) {
            return;
        }
        ResourceKey<Plant> species = ResourceKey.create(CultivarRegistries.PLANT, action.target().species());
        ItemStack out = ItemStack.EMPTY;
        switch (action.kind()) {
            case TAKE_BEST -> out = v.takeBest(species, action.one());
            case OPEN -> {
                sendDetail(sp, v, action.target());
                return;
            }
            case CLOSE -> {
                open = null;
                return;
            }
            case TAKE_GENOME -> {
                Optional<VaultStorage.Key> key = action.genome().map(g -> new VaultStorage.Key(g, true))
                        .map(k -> v.storage.count(k) > 0 ? k : new VaultStorage.Key(k.genome(), false, true));
                if (key.isPresent() && key.get().genome().species().is(species)) {
                    out = v.storage.extract(key.get(), action.one() ? 1 : 64, false);
                }
            }
            case TAKE_UNASSAYED -> {
                VaultStorage.Key raw = v.storage.unassayed(species);
                if (raw != null) {
                    out = v.storage.extract(raw, action.one() ? 1 : 64, false);
                }
            }
        }
        if (!out.isEmpty()) {
            sp.getInventory().placeItemBackInInventory(out);
            sp.level().playSound(null, pos, net.minecraft.sounds.SoundEvents.ITEM_PICKUP, net.minecraft.sounds.SoundSource.PLAYERS, 0.4f, 1f);
        }
    }

    /** Client: a page of data arrived. */
    public void accept(VaultPayloads.SpeciesList list) {
        species = list.rows();
    }

    public void accept(VaultPayloads.Detail page) {
        detail = page;
    }

    public static ResourceLocation id(ResourceKey<Plant> key) {
        return key.location();
    }
}
