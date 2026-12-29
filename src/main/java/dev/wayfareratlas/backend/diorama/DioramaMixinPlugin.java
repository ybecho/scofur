package dev.wayfareratlas.backend.diorama;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Conditional Mixin plugin for the optional Diorama map-backend mixin config.
 * Lives outside {@code dev.wayfareratlas.backend.diorama.mixin} to comply strictly with
 * Sponge Mixin classloading rules, and imports zero Diorama classes.
 */
public final class DioramaMixinPlugin implements IMixinConfigPlugin {
    private boolean dioramaLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        this.dioramaLoaded = FabricLoader.getInstance().isModLoaded("diorama");
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return this.dioramaLoaded;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
