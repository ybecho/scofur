package dev.wayfareratlas.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 * Strictly server-safe with dedicated async disk I/O worker.
 */
public final class ServerRegionManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type SAVE_TYPE = new TypeToken<Map<String, Map<String, Set<String>>>>() {}.getType();

    private static volatile ServerRegionManager instance;

    private final MinecraftServer server;
    private final Path stateFile;
    private final Map<String, Map<String, Set<String>>> unlockedByGroup = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerTransferQueue> queues = new ConcurrentHashMap<>();
    private final AtomicInteger transferIds = new AtomicInteger(1);
    private final ExecutorService ioPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "wayfarer-server-tile-io");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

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
        Path dir = server.getWorldPath(LevelResource.ROOT).resolve("wayfarer_atlas");
        this.stateFile = dir.resolve("server_unlocked_regions.json");
        this.load();
    }

    public static void start(MinecraftServer server) {
        WayfarerServerConfig.load();
        RegionRegistry.reload(server.getWorldPath(LevelResource.ROOT));
        instance = new ServerRegionManager(server);
        LOGGER.info(
            "[Wayfarer Atlas Server] Started (shareMode={}, syncMinLod={}, cap={} KB/s/player)",
            WayfarerServerConfig.get().shareMode,
            WayfarerServerConfig.get().serverSyncMinLod,
            WayfarerServerConfig.get().maxKilobytesPerSecondPerPlayer
        );
    }

    public static void stop() {
        ServerRegionManager cur = instance;
        instance = null;
        if (cur != null) {
            cur.ioPool.shutdownNow();
            cur.saveIfDirty();
            cur.queues.clear();
        }
    }

    public static ServerRegionManager get() {
        return instance;
    }

    public void onPlayerJoin(ServerPlayer player) {
        WayfarerServerConfig cfg = WayfarerServerConfig.get();
        FriendlyByteBuf hs = PacketByteBufs.create();
        hs.writeInt(WayfarerPackets.ATLAS_PROTOCOL_VERSION);
        hs.writeUtf(cfg.shareMode.name());
        hs.writeInt(cfg.serverSyncMinLod);
        hs.writeBoolean(cfg.allowClientTileUpload);
        ServerPlayNetworking.send(player, WayfarerPackets.ATLAS_HANDSHAKE, hs);
        this.sendFullRegionSync(player);
    }

    public void onPlayerDisconnect(ServerPlayer player) {
        this.queues.remove(player.getUUID());
    }

    public String groupKeyFor(ServerPlayer player) {
        WayfarerServerConfig.ShareMode mode = WayfarerServerConfig.get().shareMode;
        if (mode == WayfarerServerConfig.ShareMode.GLOBAL) {
            return "global";
        }
        if (mode == WayfarerServerConfig.ShareMode.TEAM) {
            Team team = player.getTeam();
            if (team != null) {
                return "team:" + team.getName();
            }
        }
        return "player:" + player.getUUID();
    }

    public boolean isUnlockedFor(ServerPlayer player, String dimension, String regionId) {
        Map<String, Set<String>> dims = this.unlockedByGroup.get(this.groupKeyFor(player));
        if (dims == null) return false;
        Set<String> set = dims.get(dimension);
        return set != null && set.contains(regionId);
    }

    public Set<String> unlockedFor(ServerPlayer player, String dimension) {
        Map<String, Set<String>> dims = this.unlockedByGroup.get(this.groupKeyFor(player));
        if (dims == null) return Set.of();
        Set<String> set = dims.get(dimension);
        return set == null ? Set.of() : Set.copyOf(set);
    }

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
            LOGGER.warn("[Wayfarer Atlas Server] Cannot unlock unknown region '{}' in '{}'", regionId, dimension);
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

        BlockPos anchor = customAnchor != null ? customAnchor : region.effectiveCinematicAnchor();
        String triggererName = triggeringPlayer != null ? triggeringPlayer.getName().getString() : "旅者";
        String regionDisplay = region.definition().name != null && !region.definition().name.isBlank()
            ? region.definition().name : regionId;
        for (ServerPlayer online : srv.getPlayerList().getPlayers()) {
            if ("global".equals(group) || this.groupKeyFor(online).equals(group)) {
                boolean isTriggerer = triggeringPlayer != null && online.getUUID().equals(triggeringPlayer.getUUID());
                // Only play the 3D camera cinematic for the player who triggered the unlock;
                // teammates silently sync the unlocked region + receive a non-intrusive toast/message.
                boolean playForThisPlayer = playCinematic && (isTriggerer || triggeringPlayer == null);
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeUtf(dimension);
                buf.writeUtf(regionId);
                buf.writeBoolean(anchor != null);
                if (anchor != null) {
                    buf.writeBlockPos(anchor);
                }
                buf.writeBoolean(playForThisPlayer);
                ServerPlayNetworking.send(online, WayfarerPackets.REGION_UNLOCK, buf);

                if (newlyAdded && !isTriggerer && triggeringPlayer != null) {
                    online.displayClientMessage(
                        net.minecraft.network.chat.Component.literal(
                            "§b✦ §f" + triggererName + " §7已解锁区域 §e「" + regionDisplay + "」§7，地图迷雾已同步散开"
                        ),
                        false
                    );
                }
            }
        }
        ExploreEvents.fireServerRegionUnlocked(srv, triggeringPlayer, dimension, region, anchor, newlyAdded);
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
        ServerPlayNetworking.send(player, WayfarerPackets.REGION_SYNC, buf);
    }

    /** Clears unlocked regions for the player's share group in the given dimension (non-destructive). */
    public void resetUnlockedForPlayer(ServerPlayer player, String dimension) {
        if (player == null) return;
        String group = this.groupKeyFor(player);
        Map<String, Set<String>> dims = this.unlockedByGroup.get(group);
        if (dims != null) {
            if (dimension == null || dimension.isBlank()) {
                dims.clear();
            } else {
                dims.remove(dimension);
            }
            this.dirty = true;
            this.saveIfDirty();
        }
    }

    public void handleTileRequest(ServerPlayer player, String dimension, String regionId) {
        WayfarerServerConfig cfg = WayfarerServerConfig.get();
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

        UUID playerId = player.getUUID();
        PlayerTransferQueue q = this.queues.computeIfAbsent(playerId, k -> new PlayerTransferQueue());

        this.ioPool.execute(() -> {
            if (!this.queues.containsKey(playerId)) return;
            double minU = region.minBlockX() - 128.0;
            double maxU = region.maxBlockX() + 128.0;
            double sin50 = Math.sin(Math.toRadians(50.0));
            double cos50 = Math.cos(Math.toRadians(50.0));
            double minV = region.minBlockZ() * sin50 - 320.0 * cos50 - 128.0;
            double maxV = region.maxBlockZ() * sin50 - (-64.0) * cos50 + 128.0;

            for (int lod = 11; lod >= minLod; lod--) {
                Path dir = lod == 0 ? tileRoot : tileRoot.resolve("lod" + lod);
                if (!Files.isDirectory(dir)) continue;
                double units = 128.0 * (1 << lod);
                int tu0 = (int) Math.floor(minU / units);
                int tu1 = (int) Math.floor(maxU / units);
                int tv0 = (int) Math.floor(minV / units);
                int tv1 = (int) Math.floor(maxV / units);

                for (int tu = tu0; tu <= tu1; tu++) {
                    for (int tv = tv0; tv <= tv1; tv++) {
                        if (!this.queues.containsKey(playerId)) return;
                        String dedupKey = dimension + "|" + lod + "|" + tu + "|" + tv;
                        synchronized (q) {
                            if (!q.alreadyQueuedTiles.add(dedupKey)) continue;
                        }
                        Path tileFile = dir.resolve(tu + "_" + tv + ".omt");
                        if (!Files.isRegularFile(tileFile)) continue;
                        this.enqueueTileFile(q, dimension, lod, tu, tv, tileFile);
                    }
                }
            }
        });
    }

    private void enqueueTileFile(PlayerTransferQueue q, String dimension, int lod, int tu, int tv, Path tileFile) {
        try {
            long size = Files.size(tileFile);
            if (size < 8 || size > WayfarerPackets.MAX_TILE_BYTES) return;
            byte[] all = Files.readAllBytes(tileFile);
            int transferId = this.transferIds.getAndIncrement();
            int chunkSize = WayfarerPackets.MAX_FRAGMENT_BYTES;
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

    public void tickTransfers() {
        if (this.queues.isEmpty()) return;
        long now = System.currentTimeMillis();
        double bytesPerMs = (WayfarerServerConfig.get().maxKilobytesPerSecondPerPlayer * 1024.0) / 1000.0;
        double maxBurst = Math.max(WayfarerPackets.MAX_FRAGMENT_BYTES * 2.0, bytesPerMs * 250.0);

        for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
            PlayerTransferQueue q = this.queues.get(player.getUUID());
            if (q == null) continue;
            synchronized (q) {
                long elapsed = Math.max(1L, Math.min(500L, now - q.lastTickMs));
                q.lastTickMs = now;
                q.byteBudget = Math.min(maxBurst, q.byteBudget + elapsed * bytesPerMs);

                int sentThisTick = 0;
                while (!q.fragments.isEmpty() && sentThisTick < 4) {
                    QueuedFragment head = q.fragments.peekFirst();
                    if (head.data().length > q.byteBudget) break;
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
                    ServerPlayNetworking.send(player, WayfarerPackets.TILE_FRAGMENT, buf);
                    sentThisTick++;
                }
            }
        }
    }

    private Path resolveServerTileDir(String dimension) {
        String raw = WayfarerServerConfig.get().serverPrebakedTilesDir;
        Path base = Path.of(raw);
        if (!base.isAbsolute()) {
            base = FabricLoader.getInstance().getGameDir().resolve(base);
        }
        String safeDim = dimension.replace(':', '_').replace('/', '_');
        Path dimDir = base.resolve(safeDim);
        if (!Files.isDirectory(dimDir)) return null;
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
        if (!Files.isRegularFile(this.stateFile)) return;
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
        if (!this.dirty) return;
        this.dirty = false;
        try {
            Map<String, Map<String, List<String>>> snap = new HashMap<>();
            for (var g : this.unlockedByGroup.entrySet()) {
                Map<String, List<String>> dims = new HashMap<>();
                for (var d : g.getValue().entrySet()) {
                    dims.put(d.getKey(), new ArrayList<>(d.getValue()));
                }
                snap.put(g.getKey(), dims);
            }
            SafeFiles.atomicWriteString(this.stateFile, GSON.toJson(snap));
        } catch (IOException e) {
            this.dirty = true;
            LOGGER.warn("Failed to save server region unlocks to {}", this.stateFile, e);
        }
    }
}
