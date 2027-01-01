package dev.wayfareratlas.mixin;

import dev.wayfareratlas.region.FunctionInterceptorRegistry;
import java.util.Optional;
import net.minecraft.commands.CommandFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerFunctionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Thin common (dedicated-server &amp; integrated-server safe) mixin on {@link ServerFunctionManager}
 * delegating to the 100% data-driven {@link FunctionInterceptorRegistry}.
 */
@Mixin(ServerFunctionManager.class)
public abstract class ServerFunctionManagerMixin {
    @Shadow
    @Final
    private MinecraftServer server;

    @Shadow
    public abstract Optional<CommandFunction> get(ResourceLocation id);

    @Shadow
    public abstract int execute(CommandFunction function, CommandSourceStack source);

    @Unique
    private boolean wa$intercepting;

    @Inject(
        method = "execute(Lnet/minecraft/commands/CommandFunction;Lnet/minecraft/commands/CommandSourceStack;)I",
        at = @At("HEAD"),
        cancellable = true
    )
    private void wa$tryInterceptFunction(
        CommandFunction function,
        CommandSourceStack source,
        CallbackInfoReturnable<Integer> cir
    ) {
        // Disabled in v1.9.1: region unlocks are triggered exclusively by Light Orb absorption,
        // no longer by command blocks or datapack function interception.
        /*
        if (this.wa$intercepting) {
            return;
        }
        this.wa$intercepting = true;
        try {
            if (FunctionInterceptorRegistry.tryIntercept(this.server, function, source, this::get, this::execute)) {
                cir.setReturnValue(1);
            }
        } finally {
            this.wa$intercepting = false;
        }
        */
    }
}
