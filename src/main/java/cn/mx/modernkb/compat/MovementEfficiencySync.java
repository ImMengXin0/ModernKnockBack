package cn.mx.modernkb.compat;

import java.util.Collection;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Flush just the victim's real movement efficiency before an immediate motion packet. */
@FunctionalInterface
public interface MovementEfficiencySync {
    void send(Player player);

    static MovementEfficiencySync forServer(Plugin plugin) {
        try {
            var handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
            var player = Class.forName("net.minecraft.server.level.ServerPlayer");
            var connection = player.getField("connection");
            var send = connection.getType().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
            var attribute = Class.forName("net.minecraft.world.entity.ai.attributes.Attributes")
                    .getField("MOVEMENT_EFFICIENCY").get(null);
            var instance = player.getMethod("getAttribute", Class.forName("net.minecraft.core.Holder"));
            var update = Class.forName("net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket")
                    .getConstructor(int.class, Collection.class);
            return victim -> {
                try {
                    var entity = handle.invoke(victim);
                    var movement = instance.invoke(entity, attribute);
                    if (movement != null) send.invoke(connection.get(entity),
                            update.newInstance(victim.getEntityId(), List.of(movement)));
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    // The regular tracker still syncs the transient modifier and its removal.
                    plugin.getLogger().log(Level.FINE, "Using tracker movement efficiency sync", ex);
                }
            };
        } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
            plugin.getLogger().log(Level.FINE, "Using tracker movement efficiency sync", unavailable);
            return player -> {};
        }
    }
}
