package dev.diorama.exploreradius.mixin;

import dev.diorama.SettingsScreen;
import java.lang.reflect.Constructor;
import java.util.List;
import net.minecraft.client.gui.components.tabs.Tab;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Adds a dedicated "探索渲染" (Explore Render) tab into Diorama's {@link SettingsScreen}
 * so all explore-radius, tiered LOD cache, GPU compression, hardware safety, heatmap,
 * and region-reveal settings live in their own clean scrollable tab.
 */
@Mixin(SettingsScreen.class)
public abstract class SettingsScreenMixin {
    @Unique
    private static final Logger DER$LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    @Unique
    private static Constructor<?> der$settingsTabCtor;

    @Redirect(
        method = "init",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/List;of(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/List;"
        ),
        require = 0
    )
    private List<Tab> der$appendExploreRenderTab(Object t1, Object t2, Object t3, Object t4, Object t5) {
        Tab exploreTab = this.der$createExploreRenderTab();
        if (exploreTab != null) {
            return List.of((Tab) t1, (Tab) t2, (Tab) t3, (Tab) t4, (Tab) t5, exploreTab);
        }
        return List.of((Tab) t1, (Tab) t2, (Tab) t3, (Tab) t4, (Tab) t5);
    }

    @Unique
    private Tab der$createExploreRenderTab() {
        try {
            if (der$settingsTabCtor == null) {
                Class<?> cls = Class.forName("dev.diorama.SettingsScreen$SettingsTab");
                Constructor<?> ctor = cls.getDeclaredConstructor(SettingsScreen.class, String.class);
                ctor.setAccessible(true);
                der$settingsTabCtor = ctor;
            }
            return (Tab) der$settingsTabCtor.newInstance(this, "diorama.settings.explore_render");
        } catch (Throwable t) {
            DER$LOGGER.error("Failed to create Explore Render settings tab", t);
            return null;
        }
    }
}
