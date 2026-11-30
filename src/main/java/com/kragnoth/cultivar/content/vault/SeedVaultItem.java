package com.kragnoth.cultivar.content.vault;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import java.util.List;

/** A Seed Vault item; one that was broken full keeps its seeds (see {@link VaultStash}), survives fire and never despawns. */
public class SeedVaultItem extends DoubleHighBlockItem {
    public SeedVaultItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public int getEntityLifespan(ItemStack stack, Level level) {
        return stack.has(VaultModule.CONTENTS.get()) ? Integer.MAX_VALUE : super.getEntityLifespan(stack, level);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        VaultStash.Contents c = stack.get(VaultModule.CONTENTS.get());
        if (c != null) {
            tooltip.add(Component.translatable("cultivar.vault.summary", String.format("%,d", c.total()), c.species())
                    .withStyle(ChatFormatting.GOLD));
        }
    }
}
