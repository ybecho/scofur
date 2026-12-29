package dev.wayfareratlas.mixin;

import net.minecraft.world.entity.npc.AbstractVillager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractVillager.class)
public interface MerchantEntityInvoker {
    @Invoker("updateTrades")
    void wa$invokeUpdateTrades();
}
