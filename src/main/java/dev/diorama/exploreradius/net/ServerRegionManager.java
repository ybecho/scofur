package dev.diorama.exploreradius.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.diorama.exploreradius.region.RegionGridIndex;
import dev.diorama.exploreradius.region.RegionRegistry;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.scores.Team;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoritative server-side manager for multiplayer region unlocks and bandwidth-throttled LOD tile sync.
 * Strictly server-safe (zero client imports).
 */
public final class ServerRegionManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type SAVE_TYPE = new TypeToken<Map<String, Map<String, Set<String>>>>() {}.getType();

    private static volatile ServerRegionManager instance;

    private final MinecraftServer server;
    private final Path stateFile;
    /** groupKey -> (dimension -> Set<regionId>). */
    private final Map<String, Map<String, Set<String>>> unlockedByGroup = new ConcurrentHashMap<>();
    /** Per-player outbound tile fragment queue with token-bucket byte budgeting. */
    private final Map<UUID, PlayerTransferQueue> queues = new ConcurrentHashMap<>();
    private final AtomicInteger transferIds = new AtomicInteger(1);

    private volatile boolean dirty;

    private record QueuedFragment(
        int transferId,
        String dimension,
        int lod,
        int tileU,
        int tileV,
        int fragIndex,
        int fragCount,
        byte[] data
    ) {}

    private static final class PlayerTransferQueue {
        final Deque<QueuedFragment> fragments = new ArrayDeque<>();
        final Set<String> alreadyQueuedTiles = new HashSet<>();
        double byteBudget;
        long lastTickMs = System.currentTimeMillis();
    }

    private ServerRegionManager(MinecraftServer server) {
        this.server = server;
        Path dir = server.getWorldPath(LevelResource.ROOT).resolve("diorama_explore");
        this.stateFile = dir.resolve("server_unlocked_regions.json");
        this.load();
    }

    public static void start(MinecraftServer server) {
        ServerExploreConfig.load();
        RegionRegistry.reload(server.getWorldPath(LevelResource.ROOT));
        instance = new ServerRegionManager(server);
        LOGGER.info(
            "[Diorama Explore Server] Started (shareMode={}, syncMinLod={}, cap={} KB/s/player, est12k={} MB/player)",
            ServerExploreConfig.get().shareMode,
            ServerExploreConfig.get().serverSyncMinLod,
            ServerExploreConfig.get().maxKilobytesPerSecondPerPlayer,
            String.format("%.1f", ServerExploreConfig.estimateFull12kTrafficMb(ServerExploreConfig.get().serverSyncMinLod))
        );
    }

    public static void stop() {
        ServerRegionManager cur = instance;
        instance = null;
        if (cur != null) {
            cur.saveIfDirty();
            cur.queues.clear();
        }
    }

    public static ServerRegionManager get() {
        return instance;
    }

    /** Sends handshake + full unlocked region list when a player joins. */
    public void onPlayerJoin(ServerPlayer player) {
        ServerExploreConfig cfg = ServerExploreConfig.get();
        FriendlyByteBuf hs = PacketByteBufs.create();
        hs.writeInt(ExploreNetworkProtocol.PROTOCOL_VERSION);
        hs.writeUtf(cfg.shareMode.name());
        hs.writeInt(cfg.serverSyncMinLod);
        hs.writeBoolean(cfg.allowClientTileUpload);
        ServerPlayNetworking.send(player, ExploreNetworkProtocol.HANDSHAKE, hs);

        this.sendFullRegionSync(player);
    }

    public void onPlayerDisconnect(ServerPlayer player) {
        this.queues.remove(player.getUUID());
    }

    public String groupKeyFor(ServerPlayer player) {
        ServerExploreConfig.ShareMode mode = ServerExploreConfig.get().shareMode;
        if (mode == ServerExploreConfig.ShareMode.GLOBAL) {
            return "global";
        }
        if (mode == ServerExploreConfig.ShareMode.TEAM) {
            Team team = player.getTeam();
            if (team != null) {
                return "team:" + team.getName();
            }
        }
        return "player:" + player.getUUID();
    }

    public boolean isUnlockedFor(ServerPlayer player, String dimension, String regionId) {
        Map<String, Set<String>> dims = this.unlockedByGroup.get(this.groupKeyFor(player));
        if (dims == null) {
            return false;
        }
        Set<String> set = dims.get(dimension);
        return set != null && set.contains(regionId);
    }

    public Set<String> unlockedFor(ServerPlayer player, String dimension) {
        Map<String, Set<String>> dims = this.unlockedByGroup.get(this.groupKeyFor(player));
        if (dims == null) {
            return Set.of();
        }
        Set<String> set = dims.get(dimension);
        return set == null ? Set.of() : Set.copyOf(set);
    }

    /**
     * Authoritatively unlocks {@code regionId} for {@code triggeringPlayer}'s share group (or globally if player is null),
     * persists state, and broadcasts the unlock packet to all online players in that group.
     */
    public boolean unlockRegion(
        MinecraftServer srv,
        ServerPlayer triggeringPlayer,
        String dimension,
        String regionId,
        BlockPos customAnchor,
        boolean playCinematic
    ) {
        RegionGridIndex.CompiledRegion region = RegionRegistry.region(dimension, regionId);
        if (region == null) {
            LOGGER.warn("[Diorama Explore Server] Cannot unlock unknown region '{}' in '{}'", regionId, dimension);
            return false;
        }

        String group = triggeringPlayer == null ? "global" : this.groupKeyFor(triggeringPlayer);
        Set<String> set = this.unlockedByGroup
            .computeIfAbsent(group, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet());
        boolean newlyAdded = set.add(regionId);
        if (newlyAdded) {
            this.dirty = true;
            this.saveIfDirty();
        }

        BlockPos anchor = customAnchor != null ? customAnchor : region.effectiveAnchor();
        for (ServerPlayer online : srv.getPlayerList().getPlayers()) {
            if ("global".equals(group) || this.groupKeyFor(online).equals(group)) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeUtf(dimension);
                buf.writeUtf(regionId);
                buf.writeBoolean(anchor != null);
                if (anchor != null) {
                    buf.writeBlockPos(anchor);
                }
                buf.writeBoolean(playCinematic);
                ServerPlayNetworking.send(online, ExploreNetworkProtocol.REGION_UNLOCK, buf);
            }
        }
        return true;
    }

    public void sendFullRegionSync(ServerPlayer player) {
        String group = this.groupKeyFor(player);
        Map<String, Set<String>> dims = this.unlockedByGroup.getOrDefault(group, Map.of());
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeInt(dims.size());
        for (Map.Entry<String, Set<String>> e : dims.entrySet()) {
            buf.writeUtf(e.getKey());
            buf.writeInt(e.getValue().size());
            for (String regionId : e.getValue()) {
                buf.writeUtf(regionId);
            }
        }
        ServerPlayNetworking.send(player, ExploreNetworkProtocol.REGION_SYNC, buf);
    }

    /**
     * Handles a C2S request for pre-baked tiles of an unlocked region at {@code lod >= serverSyncMinLod}.
     */
    public void handleTileRequest(ServerPlayer player, String dimension, String regionId) {
        ServerExploreConfig cfg = ServerExploreConfig.get();
        int minLod = cfg.serverSyncMinLod;
        if (minLod < 0 || !this.isUnlockedFor(player, dimension, regionId)) {
            return;
        }
        RegionGridIndex.CompiledRegion region = RegionRegistry.region(dimension, regionId);
        if (region == null) {
            return;
        }

        Path tileRoot = this.resolveServerTileDir(dimension);
        if (tileRoot == null || !Files.isDirectory(tileRoot)) {
            return;
        }

        // Compute bounding box in map units (standard North-facing 50° projection bounds with generous margin)
        double minU = region.minBlockX() - 128.0;
        double maxU = region.maxBlockX() + 128.0;
        double sin50 = Math.sin(Math.toRadians(50.0));
        double cos50 = Math.cos(Math.toRadians(50.0));
        double minV = region.minBlockZ() * sin50 - 320.0 * cos50 - 128.0;
        double maxV = region.maxBlockZ() * sin50 - (-64.0) * cos50 + 128.0;

        PlayerTransferQueue q = this.queues.computeIfAbsent(player.getUUID(), k -> new PlayerTransferQueue());

        // Enqueue coarsest overview down to serverSyncMinLod so players see the region immediately!
        for (int lod = 11; lod >= minLod; lod--) {
            Path dir = lod == 0 ? tileRoot : tileRoot.resolve("lod" + lod);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            double units = 128.0 * (1 << lod);
            int tu0 = (int) Math.floor(minU / units);
            int tu1 = (int) Math.floor(maxU / units);
            int tv0 = (int) Math.floor(minV / units);
            int tv1 = (int) Math.floor(maxV / units);

            for (int tu = tu0; tu <= tu1; tu++) {
                for (int tv = tv0; tv <= tv1; tv++) {
                    String dedupKey = dimension + "|" + lod + "|" + tu + "|" + tv;
                    synchronized (q) {
                        if (!q.alreadyQueuedTiles.add(dedupKey)) {
                            continue;
                        }
                    }
                    Path tileFile = dir.resolve(tu + "_" + tv + ".omt");
                    if (!Files.isRegularFile(tileFile)) {
                        continue;
                    }
                    this.enqueueTileFile(q, dimension, lod, tu, tv, tileFile);
                }
            }
        }
    }

    private void enqueueTileFile(PlayerTransferQueue q, String dimension, int lod, int tu, int tv, Path tileFile) {
        try {
            long size = Files.size(tileFile);
            if (size < 8 || size > ExploreNetworkProtocol.MAX_TILE_BYTES) {
                return;
            }
            byte[] all = Files.readAllBytes(tileFile);
            int transferId = this.transferIds.getAndIncrement();
            int chunkSize = ExploreNetworkProtocol.MAX_FRAGMENT_BYTES;
            int fragCount = (all.length + chunkSize - 1) / chunkSize;

            List<QueuedFragment> frags = new ArrayList<>(fragCount);
            for (int i = 0; i < fragCount; i++) {
                int start = i * chunkSize;
                int len = Math.min(chunkSize, all.length - start);
                byte[] slice = new byte[len];
                System.arraycopy(all, start, slice, 0, len);
                frags.add(new QueuedFragment(transferId, dimension, lod, tu, tv, i, fragCount, slice));
            }
            synchronized (q) {
                q.fragments.addAll(frags);
            }
        } catch (IOException e) {
            LOGGER.debug("Failed reading server tile {}", tileFile, e);
        }
    }

    /** Called every server tick to drip-feed tile fragments within per-player KB/s bandwidth cap. */
    public void tickTransfers() {
        if (this.queues.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        double bytesPerMs = (ServerExploreConfig.get().maxKilobytesPerSecondPerPlayer * 1024.0) / 1000.0;
        double maxBurst = Math.max(ExploreNetworkProtocol.MAX_FRAGMENT_BYTES * 2.0, bytesPerMs * 250.0);

        for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
            PlayerTransferQueue q = this.queues.get(player.getUUID());
            if (q == null) {
                continue;
            }
            synchronized (q) {
                long elapsed = Math.max(1L, Math.min(500L, now - q.lastTickMs));
                q.lastTickMs = now;
                q.byteBudget = Math.min(maxBurst, q.byteBudget + elapsed * bytesPerMs);

                int sentThisTick = 0;
                while (!q.fragments.isEmpty() && sentThisTick < 4) {
                    QueuedFragment head = q.fragments.peekFirst();
                    if (head.data().length > q.byteBudget && sentThisTick > 0) {
                        break;
                    }
                    if (head.data().length > q.byteBudget) {
                        break;
                    }
                    q.fragments.pollFirst();
                    q.byteBudget -= head.data().length;

                    FriendlyByteBuf buf = PacketByteBufs.create();
                    buf.writeInt(head.transferId());
                    buf.writeUtf(head.dimension());
                    buf.writeByte(head.lod());
                    buf.writeInt(head.tileU());
                    buf.writeInt(head.tileV());
                    buf.writeShort(head.fragIndex());
                    buf.writeShort(head.fragCount());
                    buf.writeByteArray(head.data());
                    ServerPlayNetworking.send(player, ExploreNetworkProtocol.TILE_FRAGMENT, buf);
                    sentThisTick++;
                }
            }
        }
    }

    private Path resolveServerTileDir(String dimension) {
        String raw = ServerExploreConfig.get().serverPrebakedTilesDir;
        Path base = Path.of(raw);
        if (!base.isAbsolute()) {
            base = FabricLoader.getInstance().getGameDir().resolve(base);
        }
        String safeDim = dimension.replace(':', '_').replace('/', '_');
        Path dimDir = base.resolve(safeDim);
        if (!Files.isDirectory(dimDir)) {
            return null;
        }
        // If dimDir directly holds lod* folders, use it; else pick the first style subfolder inside it
        if (Files.isDirectory(dimDir.resolve("lod3")) || Files.isDirectory(dimDir.resolve("lod4"))) {
            return dimDir;
        }
        try (Stream<Path> s = Files.list(dimDir)) {
            return s.filter(Files::isDirectory).findFirst().orElse(dimDir);
        } catch (IOException e) {
            return dimDir;
        }
    }

    private void load() {
        if (!Files.isRegularFile(this.stateFile)) {
            return;
        }
        try {
            String json = Files.readString(this.stateFile);
            Map<String, Map<String, Set<String>>> parsed = GSON.fromJson(json, SAVE_TYPE);
            if (parsed != null) {
                for (var g : parsed.entrySet()) {
                    Map<String, Set<String>> dims = new ConcurrentHashMap<>();
                    for (var d : g.getValue().entrySet()) {
                        Set<String> ids = ConcurrentHashMap.newKeySet();
                        ids.addAll(d.getValue());
                        dims.put(d.getKey(), ids);
                    }
                    this.unlockedByGroup.put(g.getKey(), dims);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read server region unlocks from {}", this.stateFile, e);
        }
    }

    public synchronized void saveIfDirty() {
        if (!this.dirty) {
            return;
        }
        this.dirty = false;
        try {
            Files.createDirectories(this.stateFile.getParent());
            Path tmp = this.stateFile.resolveSibling("server_unlocked_regions.json.tmp");
            Map<String, Map<String, List<String>>> snap = new HashMap<>();
            for (var g : this.unlockedByGroup.entrySet()) {
                Map<String, List<String>> dims = new HashMap<>();
                for (var d : g.getValue().entrySet()) {
                    dims.put(d.getKey(), new ArrayList<>(d.getValue()));
                }
                snap.put(g.getKey(), dims);
            }
            Files.writeString(tmp, GSON.toJson(snap));
            Files.move(tmp, this.stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            this.dirty = true;
            LOGGER.warn("Failed to save server region unlocks to {}", this.stateFile, e);
        }
    }
}
