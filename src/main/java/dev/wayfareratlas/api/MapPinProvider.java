package dev.wayfareratlas.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Client-side Service Provider Interface (SPI) for modular custom map legend pins.
 */
public interface MapPinProvider {
    record MapPin(
        String id,
        String layerId,
        String title,
        String subtitle,
        String statusText,
        int statusColorRgb,
        int accentColorRgb,
        int x,
        int y,
        int z,
        String iconKind,
        boolean unlocked
    ) {}

    String id();

    List<MapPin> pinsFor(String dimension, String layerId);

    final class Registry {
        private static final List<MapPinProvider> PROVIDERS = new CopyOnWriteArrayList<>();

        private Registry() {}

        public static void register(MapPinProvider provider) {
            if (provider != null && PROVIDERS.stream().noneMatch(p -> p.id().equals(provider.id()))) {
                PROVIDERS.add(provider);
            }
        }

        public static List<MapPinProvider> all() {
            return PROVIDERS;
        }
    }
}
