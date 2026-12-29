package dev.wayfareratlas.api;

/**
 * Holds the active client {@link MapBackend} with a safe zero-dependency fallback when no map mod
 * is installed.
 */
public final class MapBackendRegistry {
    private static final MapBackend NOOP = new MapBackend() {
        @Override public String id() { return "none"; }
        @Override public String displayName() { return "Standalone (No Map Backend)"; }
        @Override public boolean isAvailable() { return false; }
        @Override public void openMapScreen() {}
        @Override public boolean isMapScreenOpen() { return false; }
        @Override public boolean focusMapOn(String dimension, double x, double y, double z) { return false; }
    };

    private static volatile MapBackend active = NOOP;

    private MapBackendRegistry() {}

    public static void register(MapBackend backend) {
        if (backend != null && backend.isAvailable()) {
            active = backend;
        }
    }

    public static MapBackend active() {
        return active;
    }

    public static boolean hasMapBackend() {
        return active.isAvailable();
    }
}
