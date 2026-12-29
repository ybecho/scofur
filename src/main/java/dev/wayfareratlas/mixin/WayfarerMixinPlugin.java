package dev.wayfareratlas.mixin;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Conditional Mixin plugin that isolates optional map-backend mixins (e.g. Diorama) so the core
 * Wayfarer Atlas engine boots cleanly even when no third-party map mod is installed, or when
 * another map backend (Xaero's World Map, JourneyMap, etc.) is plugged in instead.
 */
public final class WayfarerMixinPlugin implements IMixinConfigPlugin {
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
        if (mixinClassName.startsWith("dev.wayfareratlas.backend.diorama.")) {
            return this.dioramaLoaded;
        }
        return true;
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
