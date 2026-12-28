package com.betterdrehmal.mixin;

import net.minecraft.entity.passive.MerchantEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MerchantEntity.class)
public interface MerchantEntityInvoker {
    @Invoker("fillRecipes")
    void betterdrehmal$invokeFillRecipes();
}
