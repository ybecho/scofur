package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.render.MapTile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Exposes package-private MapTile.lastDrawn and MapTile.close() for MapLevelMixin's cache eviction.
 */
@Mixin(MapTile.class)
public interface MapTileAccessor {
    @Accessor(value = "lastDrawn", remap = false)
    long der$getLastDrawn();

    @Invoker(value = "close", remap = false)
    void der$close();
}
