package com.betterdrehmal.network;

import net.minecraft.util.Identifier;

public final class ModPackets {
    public static final String MOD_ID = "better_drehmal";
    public static final int PROTOCOL_VERSION = 5;

    // Server -> Client
    public static final Identifier S2C_HANDSHAKE = new Identifier(MOD_ID, "s2c_handshake");
    public static final Identifier S2C_SYNC_CATALOGS = new Identifier(MOD_ID, "s2c_sync_catalogs");
    public static final Identifier S2C_SYNC_SUMMARY = new Identifier(MOD_ID, "s2c_sync_summary");
    public static final Identifier S2C_ENTRY_BODY = new Identifier(MOD_ID, "s2c_entry_body");
    public static final Identifier S2C_RADAR_PULSE = new Identifier(MOD_ID, "s2c_radar_pulse");
    public static final Identifier S2C_TOAST = new Identifier(MOD_ID, "s2c_toast");
    public static final Identifier S2C_REROLL_RESULT = new Identifier(MOD_ID, "s2c_reroll_result");

    // Client -> Server
    public static final Identifier C2S_OPEN_CODEX = new Identifier(MOD_ID, "c2s_open_codex");
    public static final Identifier C2S_REQ_ENTRY_BODY = new Identifier(MOD_ID, "c2s_req_entry_body");
    public static final Identifier C2S_TOGGLE_ENTRY_FLAG = new Identifier(MOD_ID, "c2s_toggle_entry_flag");
    public static final Identifier C2S_DELETE_ENTRY = new Identifier(MOD_ID, "c2s_delete_entry");
    public static final Identifier C2S_SCAN_INVENTORY = new Identifier(MOD_ID, "c2s_scan_inventory");
    public static final Identifier C2S_UPDATE_SERVER_CONFIG = new Identifier(MOD_ID, "c2s_update_server_config");
    public static final Identifier C2S_REROLL_TRADES = new Identifier(MOD_ID, "c2s_reroll_trades");

    private ModPackets() {}
}
