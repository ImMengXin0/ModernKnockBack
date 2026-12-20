package cn.mx.modernkb.compat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.ToIntFunction;
import org.bukkit.Bukkit;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

/** 26.3+ predicts right-click swings locally. Older servers still expect a separate swing packet. */
public final class RodSwing {
    private static final int PROTOCOL_26_3 = 777, PROTOCOL_26_4 = 778;
    public static final RodSwing DISABLED = new RodSwing(id -> -1, (player, hand) -> {});
    private final ToIntFunction<UUID> via;
    private final BiConsumer<Player, EquipmentSlot> broadcast;

    RodSwing(ToIntFunction<UUID> via, BiConsumer<Player, EquipmentSlot> broadcast) {
        this.via = via;
        this.broadcast = broadcast;
    }

    static boolean legacyServer(String version) {
        return switch (version) {
            case "1.21.11", "26.1", "26.1.1", "26.1.2", "26.2" -> true;
            default -> false;
        };
    }

    public static RodSwing forServer(Plugin plugin) {
        if (!legacyServer(Bukkit.getMinecraftVersion())) return DISABLED;
        try {
            var entity = Class.forName("net.minecraft.world.entity.Entity");
            var handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
            var tracked = entity.getMethod("moonrise$getTrackedEntity");
            // Tracking only: never echo the prediction to the caster or reset their attack strength.
            var send = tracked.getReturnType().getMethod("sendToTrackingPlayers", Class.forName("net.minecraft.network.protocol.Packet"));
            var animate = Class.forName("net.minecraft.network.protocol.game.ClientboundAnimatePacket");
            var packet = animate.getConstructor(entity, int.class);
            int main = animate.getField("SWING_MAIN_HAND").getInt(null);
            int off = animate.getField("SWING_OFF_HAND").getInt(null);
            var failed = new AtomicBoolean();
            return new RodSwing(ViaProtocol.discover(), (player, hand) -> {
                if (failed.get()) return;
                try {
                    Object caster = handle.invoke(player);
                    Object tracking = tracked.invoke(caster);
                    if (tracking != null) send.invoke(tracking, packet.newInstance(caster, hand == EquipmentSlot.OFF_HAND ? off : main));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                    if (failed.compareAndSet(false, true)) plugin.getLogger().warning("Rod swing relay disabled: " + ex);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            plugin.getLogger().warning("Rod swing relay unavailable: " + ex);
            return DISABLED;
        }
    }

    public Cast prepare(Player player, FishHook hook, EquipmentSlot hand) {
        if (this == DISABLED || (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND)) return null;
        int protocol = via.applyAsInt(player.getUniqueId());
        if (protocol <= 0) protocol = player.getProtocolVersion();
        return protocol == PROTOCOL_26_3 || protocol == PROTOCOL_26_4 ? new Cast(hook.getEntityId(), hand) : null;
    }

    /** Lives with the angler's existing cast timer; never retain Bukkit entity handles. */
    public final class Cast {
        private final int hookId;
        private final EquipmentSlot castHand;
        private boolean spawned;

        private Cast(int hookId, EquipmentSlot castHand) { this.hookId = hookId; this.castHand = castHand; }

        public boolean matches(FishHook hook) { return hook.getEntityId() == hookId; }

        public void spawned(Player player, FishHook hook) {
            if (spawned || !matches(hook)) return;
            spawned = true;
            broadcast.accept(player, castHand);
        }

        public void reel(Player player, EquipmentSlot hand) {
            if (spawned) broadcast.accept(player, hand == null ? castHand : hand);
        }
    }
}
