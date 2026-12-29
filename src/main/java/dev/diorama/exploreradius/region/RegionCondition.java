package dev.diorama.exploreradius.region;

import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Executable trigger condition contract for region unlocks.
 * Implementations can be registered dynamically via {@link RegionTriggerRegistry}.
 */
@FunctionalInterface
public interface RegionCondition {
    boolean evaluate(TriggerContext context);

    /** Runtime evaluation context passed to trigger conditions on either client or server side. */
    record TriggerContext(
        MinecraftServer server,
        Level level,
        Player player,
        RegionDefinition region,
        boolean serverSide
    ) {}

    /** Factory building a {@link RegionCondition} from static JSON params and region metadata. */
    @FunctionalInterface
    interface Factory {
        RegionCondition create(RegionDefinition region, JsonObject params);
    }
}
