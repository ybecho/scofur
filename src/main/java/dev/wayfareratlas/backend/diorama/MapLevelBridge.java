package dev.wayfareratlas.backend.diorama;

import dev.diorama.bake.TileKey;
import java.util.Collection;

/**
 * Bridge interface implemented by {@link dev.diorama.render.MapLevel} via {@code MapLevelMixin}
 * so region unlocks and multiplayer tile sync can immediately refresh newly materialized tiles
 * on the render thread.
 */
public interface MapLevelBridge {
    /** Marks the given surface tiles as updated on disk and queues them for immediate reload. */
    void der$refreshSavedTiles(Collection<TileKey> keys);

    /** Drops cached tile textures and re-prewarms according to current {@link WayfarerClientConfig} settings. */
    void der$applyCacheSettingsNow();
}
