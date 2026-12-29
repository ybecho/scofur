package dev.wayfareratlas.net;

import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.region.RegionUnlockApi;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Map-mod-agnostic client networking handler for region unlock sync and fragmented tile delivery.
 */
public final class ClientNetworkState {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    private static volatile boolean moddedServer;
    private static volatile String serverShareMode = "GLOBAL";
    private static volatile int serverSyncMinLod = -1;
    private static volatile boolean serverAllowsUpload;

    private static final Map<Integer, PartialTile> PARTIALS = new ConcurrentHashMap<>();
    private static final Map<String, Set<String>> SYNCED_REGIONS = new ConcurrentHashMap<>();

    private static final class PartialTile {
        final String dimension;
        final int lod, tu, tv;
        final byte[][] parts;
        int received;

        PartialTile(String dimension, int lod, int tu, int tv, int totalParts) {
            this.dimension = dimension;
            this.lod = lod;
            this.tu = tu;
            this.tv = tv;
            this.parts = new byte[totalParts][];
        }
    }

    private ClientNetworkState() {}

    public static boolean isConnectedToModdedServer() { return moddedServer; }
    public static int serverSyncMinLod() { return serverSyncMinLod; }
    public static String serverShareMode() { return serverShareMode; }
    public static boolean serverAllowsUpload() { return serverAllowsUpload; }

    public static void registerClientReceivers() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.ATLAS_HANDSHAKE, (client, handler, buf, responseSender) -> {
            int proto = buf.readInt();
            String mode = buf.readUtf();
            int minLod = buf.readInt();
            boolean allowUpload = buf.readBoolean();
            client.execute(() -> {
                if (proto == WayfarerPackets.ATLAS_PROTOCOL_VERSION) {
                    moddedServer = true;
                    serverShareMode = mode;
                    serverSyncMinLod = minLod;
                    serverAllowsUpload = allowUpload;
                    LOGGER.info("[Wayfarer Atlas] Connected to modded server (shareMode={}, syncMinLod={})", mode, minLod);
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.REGION_SYNC, (client, handler, buf, responseSender) -> {
            int dimCount = buf.readInt();
            Map<String, List<String>> synced = new HashMap<>(dimCount);
            for (int i = 0; i < dimCount; i++) {
                String dim = buf.readUtf();
                int rCount = buf.readInt();
                List<String> ids = new ArrayList<>(rCount);
                for (int j = 0; j < rCount; j++) {
                    ids.add(buf.readUtf());
                }
                synced.put(dim, ids);
            }
            client.execute(() -> {
                for (var entry : synced.entrySet()) {
                    SYNCED_REGIONS.computeIfAbsent(entry.getKey(), k -> ConcurrentHashMap.newKeySet()).addAll(entry.getValue());
                }
                ExploredChunkStore store = ExploredChunkStore.active();
                if (store != null && client.level != null) {
                    applyPendingSyncToStore(client.level.dimension().location().toString(), store);
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.REGION_UNLOCK, (client, handler, buf, responseSender) -> {
            String dim = buf.readUtf();
            String regionId = buf.readUtf();
            boolean hasAnchor = buf.readBoolean();
            BlockPos anchor = hasAnchor ? buf.readBlockPos() : null;
            boolean playCinematic = buf.readBoolean();
            client.execute(() -> RegionUnlockApi.unlockRegionClient(dim, regionId, anchor, playCinematic));
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.TILE_FRAGMENT, (client, handler, buf, responseSender) -> {
            int transferId = buf.readInt();
            String dim = buf.readUtf();
            int lod = buf.readByte() & 0xFF;
            int tu = buf.readInt();
            int tv = buf.readInt();
            int fragIndex = buf.readShort() & 0xFFFF;
            int fragCount = buf.readShort() & 0xFFFF;
            byte[] payload = buf.readByteArray(WayfarerPackets.MAX_FRAGMENT_BYTES + 64);

            if (fragCount <= 0 || fragIndex >= fragCount || fragCount > 64) return;
            if (PARTIALS.size() > 256) PARTIALS.clear();

            PartialTile partial = PARTIALS.computeIfAbsent(transferId, id -> new PartialTile(dim, lod, tu, tv, fragCount));
            synchronized (partial) {
                if (partial.parts[fragIndex] == null) {
                    partial.parts[fragIndex] = payload;
                    partial.received++;
                }
                if (partial.received < partial.parts.length) return;
            }
            PARTIALS.remove(transferId);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (byte[] part : partial.parts) {
                if (part != null) out.writeBytes(part);
            }
            byte[] fullOmt = out.toByteArray();

            client.execute(() -> {
                if (client.level == null) return;
                String currentDim = client.level.dimension().location().toString();
                if (!currentDim.equals(partial.dimension)) return;
                MapBackendRegistry.active().installSyncedTileBytes(partial.dimension, partial.lod, partial.tu, partial.tv, fullOmt);
            });
        });
    }

    public static void requestRegionTiles(String dimension, String regionId) {
        if (!moddedServer || serverSyncMinLod < 0 || !ClientPlayNetworking.canSend(WayfarerPackets.TILE_REQUEST)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(dimension);
        buf.writeUtf(regionId);
        ClientPlayNetworking.send(WayfarerPackets.TILE_REQUEST, buf);
    }

    public static void applyPendingSyncToStore(String dimension, ExploredChunkStore store) {
        if (dimension == null || store == null) return;
        Set<String> ids = SYNCED_REGIONS.get(dimension);
        if (ids == null || ids.isEmpty()) return;
        RegionGridIndex idx = RegionRegistry.indexFor(dimension);
        for (String regionId : ids) {
            RegionGridIndex.CompiledRegion cr = idx.get(regionId);
            store.markRegionUnlocked(regionId);
            if (cr != null) store.markExploredBatch(cr.coveredChunks());
            if (serverSyncMinLod >= 0) requestRegionTiles(dimension, regionId);
        }
        store.saveIfDirty();
    }

    public static void reset() {
        moddedServer = false;
        serverShareMode = "GLOBAL";
        serverSyncMinLod = -1;
        serverAllowsUpload = false;
        PARTIALS.clear();
        SYNCED_REGIONS.clear();
    }
}
