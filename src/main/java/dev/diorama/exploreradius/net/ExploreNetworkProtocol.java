package dev.diorama.exploreradius.net;

import net.minecraft.resources.ResourceLocation;

/**
 * Fabric Networking v1 channel identifiers and constants for client-server detection,
 * shared region unlock synchronization, and bandwidth-throttled LOD tile delivery.
 */
public final class ExploreNetworkProtocol {
    public static final int PROTOCOL_VERSION = 1;

    /** Max raw tile bytes per fragment packet (24 KB keeps packets well below Minecraft's 1 MB S2C limit). */
    public static final int MAX_FRAGMENT_BYTES = 24 * 1024;
    /** Max total compressed `.omt` file size accepted over the network (512 KB). */
    public static final int MAX_TILE_BYTES = 512 * 1024;

    public static final ResourceLocation HANDSHAKE = new ResourceLocation("diorama_explore_radius", "handshake");
    public static final ResourceLocation REGION_SYNC = new ResourceLocation("diorama_explore_radius", "region_sync");
    public static final ResourceLocation REGION_UNLOCK = new ResourceLocation("diorama_explore_radius", "region_unlock");
    public static final ResourceLocation TILE_REQUEST = new ResourceLocation("diorama_explore_radius", "tile_request");
    public static final ResourceLocation TILE_FRAGMENT = new ResourceLocation("diorama_explore_radius", "tile_fragment");

    private ExploreNetworkProtocol() {}
}
