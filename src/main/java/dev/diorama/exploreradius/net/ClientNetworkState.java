package dev.diorama.exploreradius.net;

import dev.diorama.MapSession;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.region.PrebakedTileMerger;
import dev.diorama.exploreradius.region.RegionGridIndex;
import dev.diorama.exploreradius.region.RegionRegistry;
import dev.diorama.exploreradius.region.RegionUnlockApi;
import dev.diorama.render.MapLevel;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client-side multiplayer detector, region-unlock receiver, and fragmented LOD tile reassembler.
 */
public final class ClientNetworkState {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    private static volatile boolean moddedServer;
    private static volatile String serverShareMode = "GLOBAL";
    private static volatile int serverSyncMinLod = -1;
    private static volatile boolean serverAllowsUpload;

    private static final Map<Integer, PartialTile> PARTIALS = new ConcurrentHashMap<>();

    private static final class PartialTile {
        final String dimension;
        final TileKey key;
        final byte[][] parts;
        int received;

        PartialTile(String dimension, TileKey key, int totalParts) {
            this.dimension = dimension;
            this.key = key;
            this.parts = new byte[totalParts][];
        }
    }

    private ClientNetworkState() {}

    public static boolean isConnectedToModdedServer() {
        return moddedServer;
    }

    public static int serverSyncMinLod() {
        return serverSyncMinLod;
    }

    public static String serverShareMode() {
        return serverShareMode;
    }

    public static boolean serverAllowsUpload() {
        return serverAllowsUpload;
    }

    /** Registers all client-side Fabric networking receivers and disconnect cleanup. */
    public static void registerClientReceivers() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());

        ClientPlayNetworking.registerGlobalReceiver(ExploreNetworkProtocol.HANDSHAKE, (client, handler, buf, responseSender) -> {
            int proto = buf.readInt();
            String mode = buf.readUtf();
            int minLod = buf.readInt();
            boolean allowUpload = buf.readBoolean();
            client.execute(() -> {
                if (proto == ExploreNetworkProtocol.PROTOCOL_VERSION) {
                    moddedServer = true;
                    serverShareMode = mode;
                    serverSyncMinLod = minLod;
                    serverAllowsUpload = allowUpload;
                    LOGGER.info(
                        "[Diorama Explore] Connected to modded server (shareMode={}, syncMinLod={}, upload={})",
                        mode, minLod, allowUpload
                    );
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ExploreNetworkProtocol.REGION_SYNC, (client, handler, buf, responseSender) -> {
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
                ExploredChunkStore store = ExploredChunkStore.active();
                for (var entry : synced.entrySet()) {
                    String dim = entry.getKey();
                    RegionGridIndex idx = RegionRegistry.indexFor(dim);
                    for (String regionId : entry.getValue()) {
                        RegionGridIndex.CompiledRegion cr = idx.get(regionId);
                        if (store != null) {
                            store.markRegionUnlocked(regionId);
                            if (cr != null) {
                                store.markExploredBatch(cr.coveredChunks());
                            }
                        }
                        if (serverSyncMinLod >= 0) {
                            requestRegionTiles(dim, regionId);
                        }
                    }
                }
                if (store != null) {
                    store.saveIfDirty();
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ExploreNetworkProtocol.REGION_UNLOCK, (client, handler, buf, responseSender) -> {
            String dim = buf.readUtf();
            String regionId = buf.readUtf();
            boolean hasAnchor = buf.readBoolean();
            BlockPos anchor = hasAnchor ? buf.readBlockPos() : null;
            boolean playCinematic = buf.readBoolean();

            client.execute(() -> RegionUnlockApi.unlockRegionClient(dim, regionId, anchor, playCinematic));
        });

        ClientPlayNetworking.registerGlobalReceiver(ExploreNetworkProtocol.TILE_FRAGMENT, (client, handler, buf, responseSender) -> {
            int transferId = buf.readInt();
            String dim = buf.readUtf();
            int lod = buf.readByte() & 0xFF;
            int tu = buf.readInt();
            int tv = buf.readInt();
            int fragIndex = buf.readShort() & 0xFFFF;
            int fragCount = buf.readShort() & 0xFFFF;
            byte[] payload = buf.readByteArray(ExploreNetworkProtocol.MAX_FRAGMENT_BYTES + 64);

            if (fragCount <= 0 || fragIndex >= fragCount || fragCount > 64) {
                return;
            }
            if (PARTIALS.size() > 256) {
                PARTIALS.clear();
            }

            TileKey key = new TileKey(TileKey.SURFACE, tu, tv, lod);
            PartialTile partial = PARTIALS.computeIfAbsent(transferId, id -> new PartialTile(dim, key, fragCount));
            synchronized (partial) {
                if (partial.parts[fragIndex] == null) {
                    partial.parts[fragIndex] = payload;
                    partial.received++;
                }
                if (partial.received < partial.parts.length) {
                    return;
                }
            }
            PARTIALS.remove(transferId);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (byte[] part : partial.parts) {
                if (part != null) {
                    out.writeBytes(part);
                }
            }
            byte[] fullOmt = out.toByteArray();

            client.execute(() -> {
                if (client.level == null) {
                    return;
                }
                String currentDim = client.level.dimension().location().toString();
                if (!currentDim.equals(partial.dimension)) {
                    return;
                }
                MapSession session = MapSession.get();
                if (session == null || session.map() == null) {
                    return;
                }
                MapLevel map = session.map();
                TileStore liveStore = map.savedMap();
                if (liveStore != null) {
                    PrebakedTileMerger.installSyncedTileBytes(map, liveStore, partial.key, fullOmt);
                }
            });
        });
    }

    /** Sends a C2S request asking the modded server for rate-limited LOD tiles of an unlocked region. */
    public static void requestRegionTiles(String dimension, String regionId) {
        if (!moddedServer || serverSyncMinLod < 0 || !ClientPlayNetworking.canSend(ExploreNetworkProtocol.TILE_REQUEST)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(dimension);
        buf.writeUtf(regionId);
        ClientPlayNetworking.send(ExploreNetworkProtocol.TILE_REQUEST, buf);
    }

    public static void reset() {
        moddedServer = false;
        serverShareMode = "GLOBAL";
        serverSyncMinLod = -1;
        serverAllowsUpload = false;
        PARTIALS.clear();
    }
}
