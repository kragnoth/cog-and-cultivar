package com.kragnoth.cultivar.content.vault;

import com.kragnoth.cultivar.Cultivar;
import com.kragnoth.cultivar.content.core.CoreModule;
import com.kragnoth.cultivar.core.module.CultivarModule;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Seed Vault: a two-tall cabinet that holds any number of Cultivar seeds of any species, as counted genomes
 * ({@link VaultStorage}), best seed first. See {@link SeedVaultBlock} for hands, {@link VaultMenu} for the screen.
 */
public final class VaultModule implements CultivarModule {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Cultivar.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Cultivar.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Cultivar.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, Cultivar.MOD_ID);

    public static final DeferredBlock<SeedVaultBlock> VAULT = BLOCKS.registerBlock("seed_vault", SeedVaultBlock::new,
            () -> BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD)
                    .noOcclusion().ignitedByLava());
    public static final DeferredItem<SeedVaultItem> VAULT_ITEM = ITEMS.registerItem("seed_vault",
            props -> new SeedVaultItem(VAULT.get(), props), () -> new Item.Properties().fireResistant().useBlockDescriptionPrefix());

    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Cultivar.MOD_ID);
    /** On a vault item broken with seeds inside: its stash entry and a summary. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<VaultStash.Contents>> CONTENTS =
            COMPONENTS.registerComponentType("vault_contents",
                    b -> b.persistent(VaultStash.Contents.CODEC).networkSynchronized(VaultStash.Contents.STREAM_CODEC));

    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SeedVaultBlockEntity>> VAULT_BE =
            BLOCK_ENTITIES.register("seed_vault", () -> new BlockEntityType<>(SeedVaultBlockEntity::new, VAULT.get()));

    public static final DeferredHolder<MenuType<?>, MenuType<VaultMenu>> VAULT_MENU =
            MENUS.register("seed_vault", () -> IMenuTypeExtension.create(VaultMenu::new));

    @Override
    public String id() {
        return "vault";
    }

    @Override
    public void onConstruct(IEventBus modBus, ModContainer container) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        COMPONENTS.register(modBus);
        modBus.addListener((RegisterCapabilitiesEvent e) -> e.registerBlock(Capabilities.Item.BLOCK,
                (level, pos, state, be, side) -> {
                    SeedVaultBlockEntity v = SeedVaultBlock.vault(level, pos, state);
                    if (v == null) {
                        return null;
                    }
                    if (SeedVaultBlock.isUnassayedFace(state, side)) {
                        return v.unassayedOnly;
                    }
                    return SeedVaultBlock.isAssayedFace(state, side) ? v.assayedOnly : v.automation;
                }, VAULT.get()));
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CoreModule.TAB.getKey()) {
                e.accept(VAULT_ITEM.get());
            }
        });
    }

    @Override
    public void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToServer(VaultPayloads.Action.TYPE, VaultPayloads.Action.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && sp.containerMenu instanceof VaultMenu menu
                    && menu.containerId == payload.containerId()) {
                menu.handle(sp, payload);
            }
        });
        // Server → client: handled by the client module (screen data), registered here so both sides know the type.
        registrar.playToClient(VaultPayloads.SpeciesList.TYPE, VaultPayloads.SpeciesList.STREAM_CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof VaultMenu menu && menu.containerId == payload.containerId()) {
                menu.accept(payload);
            }
        });
        registrar.playToClient(VaultPayloads.Detail.TYPE, VaultPayloads.Detail.STREAM_CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof VaultMenu menu && menu.containerId == payload.containerId()) {
                menu.accept(payload);
            }
        });
    }
}
