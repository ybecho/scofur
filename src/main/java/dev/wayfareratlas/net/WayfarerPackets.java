package dev.wayfareratlas.net;

import net.minecraft.resources.ResourceLocation;

/**
 * Unified Fabric Networking v1 channel identifiers for Wayfarer Atlas:
 * both region/tile synchronization and chronicle codex / villager reroll synchronization.
 */
public final class WayfarerPackets {
    public static final String MOD_ID = "wayfarer_atlas";
    public static final int ATLAS_PROTOCOL_VERSION = 1;
    public static final int CODEX_PROTOCOL_VERSION = 5;

    /** Max raw tile bytes per fragment packet (24 KB keeps packets well below Minecraft's 1 MB S2C limit). */
    public static final int MAX_FRAGMENT_BYTES = 24 * 1024;
    /** Max total compressed `.omt` file size accepted over the network (512 KB). */
    public static final int MAX_TILE_BYTES = 512 * 1024;

    // --- Atlas Region & Tile Channels ---
    public static final ResourceLocation ATLAS_HANDSHAKE = new ResourceLocation(MOD_ID, "atlas_handshake");
    public static final ResourceLocation REGION_SYNC = new ResourceLocation(MOD_ID, "region_sync");
    public static final ResourceLocation REGION_UNLOCK = new ResourceLocation(MOD_ID, "region_unlock");
    public static final ResourceLocation TILE_REQUEST = new ResourceLocation(MOD_ID, "tile_request");
    public static final ResourceLocation TILE_FRAGMENT = new ResourceLocation(MOD_ID, "tile_fragment");
    public static final ResourceLocation C2S_ABSORB_LIGHT_ORB = new ResourceLocation(MOD_ID, "c2s_absorb_light_orb");

    // --- Chronicle Codex & Utility Channels (S2C) ---
    public static final ResourceLocation S2C_CODEX_HANDSHAKE = new ResourceLocation(MOD_ID, "s2c_codex_handshake");
    public static final ResourceLocation S2C_SYNC_CATALOGS = new ResourceLocation(MOD_ID, "s2c_sync_catalogs");
    public static final ResourceLocation S2C_SYNC_SUMMARY = new ResourceLocation(MOD_ID, "s2c_sync_summary");
    public static final ResourceLocation S2C_ENTRY_BODY = new ResourceLocation(MOD_ID, "s2c_entry_body");
    public static final ResourceLocation S2C_RADAR_PULSE = new ResourceLocation(MOD_ID, "s2c_radar_pulse");
    public static final ResourceLocation S2C_TOAST = new ResourceLocation(MOD_ID, "s2c_toast");
    public static final ResourceLocation S2C_REROLL_RESULT = new ResourceLocation(MOD_ID, "s2c_reroll_result");

    // --- Chronicle Codex & Utility Channels (C2S) ---
    public static final ResourceLocation C2S_OPEN_CODEX = new ResourceLocation(MOD_ID, "c2s_open_codex");
    public static final ResourceLocation C2S_REQ_ENTRY_BODY = new ResourceLocation(MOD_ID, "c2s_req_entry_body");
    public static final ResourceLocation C2S_TOGGLE_ENTRY_FLAG = new ResourceLocation(MOD_ID, "c2s_toggle_entry_flag");
    public static final ResourceLocation C2S_DELETE_ENTRY = new ResourceLocation(MOD_ID, "c2s_delete_entry");
    public static final ResourceLocation C2S_SCAN_INVENTORY = new ResourceLocation(MOD_ID, "c2s_scan_inventory");
    public static final ResourceLocation C2S_UPDATE_SERVER_CONFIG = new ResourceLocation(MOD_ID, "c2s_update_server_config");
    public static final ResourceLocation C2S_REROLL_TRADES = new ResourceLocation(MOD_ID, "c2s_reroll_trades");

    private WayfarerPackets() {}
}
