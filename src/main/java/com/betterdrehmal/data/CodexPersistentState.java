package com.betterdrehmal.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class CodexPersistentState extends PersistentState {
    public static final String DATA_ID = "better_drehmal_codex";
    private static final Gson GSON = new GsonBuilder().create();

    private final Map<UUID, PlayerCodexData> players = new HashMap<>();

    public PlayerCodexData getOrCreate(UUID uuid) {
        return players.computeIfAbsent(uuid, k -> {
            markDirty();
            return new PlayerCodexData();
        });
    }

    public static CodexPersistentState get(MinecraftServer server) {
        ServerWorld overworld = server.getWorld(World.OVERWORLD);
        if (overworld == null) {
            return new CodexPersistentState();
        }
        return overworld.getPersistentStateManager().getOrCreate(
                CodexPersistentState::fromNbt,
                CodexPersistentState::new,
                DATA_ID
        );
    }

    public static CodexPersistentState fromNbt(NbtCompound nbt) {
        CodexPersistentState state = new CodexPersistentState();
        NbtCompound playersTag = nbt.getCompound("players");
        for (String key : playersTag.getKeys()) {
            try {
                UUID uuid = UUID.fromString(key);
                String json = playersTag.getString(key);
                PlayerCodexData data = GSON.fromJson(json, PlayerCodexData.class);
                if (data != null) {
                    state.players.put(uuid, data);
                }
            } catch (Exception ignored) {
            }
        }
        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtCompound playersTag = new NbtCompound();
        for (Map.Entry<UUID, PlayerCodexData> entry : players.entrySet()) {
            playersTag.putString(entry.getKey().toString(), GSON.toJson(entry.getValue()));
        }
        nbt.put("players", playersTag);
        return nbt;
    }
}
