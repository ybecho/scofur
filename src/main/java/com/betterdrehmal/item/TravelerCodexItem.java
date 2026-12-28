package com.betterdrehmal.item;

import net.minecraft.client.item.TooltipContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 3D handheld celestial pad item for opening the Drehmal Traveler's Codex.
 * Actual client screen opening is triggered via BetterDrehmalClient's UseItemCallback
 * so this class stays 100% dedicated-server-safe (no client class references).
 */
public class TravelerCodexItem extends Item {
    public TravelerCodexItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        return TypedActionResult.success(user.getStackInHand(hand), world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, @Nullable World world, List<Text> tooltip, TooltipContext context) {
        tooltip.add(Text.translatable("item.better_drehmal.traveler_codex.tooltip").formatted(Formatting.AQUA));
    }
}
