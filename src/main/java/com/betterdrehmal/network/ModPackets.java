package com.betterdrehmal.network;

import net.minecraft.util.Identifier;

public class ModPackets {
    public static final String MOD_ID = "better_drehmal";
    public static final int PROTOCOL_VERSION = 1;

    public static final Identifier S2C_HANDSHAKE = new Identifier(MOD_ID, "handshake");
    public static final Identifier S2C_SYNC_CODEX = new Identifier(MOD_ID, "sync_codex");
    public static final Identifier S2C_UNLOCK_TOAST = new Identifier(MOD_ID, "unlock_toast");
    public static final Identifier S2C_REROLL_RESULT = new Identifier(MOD_ID, "reroll_result");
    public static final Identifier S2C_RADAR_PULSE = new Identifier(MOD_ID, "radar_pulse");

    public static final Identifier C2S_CODEX_OPENED = new Identifier(MOD_ID, "codex_opened");
    public static final Identifier C2S_BOOK_UPDATE = new Identifier(MOD_ID, "book_update");
    public static final Identifier C2S_HOLOTEXT_CAPTURE = new Identifier(MOD_ID, "holotext_capture");
    public static final Identifier C2S_SCAN_BACKFILL = new Identifier(MOD_ID, "scan_backfill");
    public static final Identifier C2S_REROLL_REQUEST = new Identifier(MOD_ID, "reroll_request");
    public static final Identifier C2S_MERCHANT_STATUS_REQ = new Identifier(MOD_ID, "merchant_status_req");
}
