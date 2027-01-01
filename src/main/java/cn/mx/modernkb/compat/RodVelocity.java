package cn.mx.modernkb.compat;

import cn.mx.modernkb.combat.CombatTracker;
import java.lang.reflect.*;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.Vector;

/** Commit zero-hit feedback and one velocity only after all velocity listeners have accepted the contact. */
@FunctionalInterface
public interface RodVelocity {
    boolean deliver(Player player, Vector before, BooleanSupplier current);

    default boolean deliver(Player player, Vector before, BooleanSupplier current, DamageSource feedback) {
        if (!deliver(player, before, current)) return false;
        if (feedback != null && current.getAsBoolean()) hurt(player, false);
        return true;
    }

    private static void hurt(Player player, boolean flashed) {
        player.playHurtAnimation(-90f); // CraftBukkit adds 90: the victim sees fixed yaw 0.
        var sound = player.getHurtSound();
        if (sound == null) return;
        if (!flashed) {
            // Without a damage packet even the victim needs the explicit sound.
            player.getWorld().playSound(player, sound, SoundCategory.PLAYERS, 1, 1);
            return;
        }
        // Only the local player hears their own damage packet. Mirror a normal player hit for
        // nearby observers, without broadcasting a second sound back to the victim.
        var origin = player.getLocation();
        for (Player viewer : player.getTrackedBy()) {
            if (viewer == player || !CombatTracker.owns(viewer) || viewer.getWorld() != origin.getWorld()
                    || viewer.getLocation().distanceSquared(origin) > 16 * 16) continue;
            viewer.playSound(origin, sound, SoundCategory.PLAYERS, 1, 1);
        }
    }

    /** Compatibility for callers that use ClassicCombat independently of the plugin bootstrap. */
    static RodVelocity deferred() {
        return (player, before, current) -> {
            if (!current.getAsBoolean()) return false;
            player.setVelocity(player.getVelocity());
            return true;
        };
    }

    interface Transport {
        default boolean flash(Player player, DamageSource source) { return false; }
        void send(Player player, Vector velocity);
        default void sendRod(Player player, Vector velocity) { send(player, velocity); }
        void discard(Player player, Vector before);
    }

    static RodVelocity immediate(Transport transport) {
        return new RodVelocity() {
            @Override public boolean deliver(Player player, Vector before, BooleanSupplier current) {
                return deliver(player, before, current, null);
            }
            @Override public boolean deliver(Player player, Vector before, BooleanSupplier current, DamageSource feedback) {
                if (!CombatTracker.owns(player) || !current.getAsBoolean()) return false;
                var event = new PlayerVelocityEvent(player, player.getVelocity().clone());
                Bukkit.getPluginManager().callEvent(event);
                // A nested hit or mode change owns its new velocity. Never overwrite or clear it.
                if (!current.getAsBoolean()) return false;
                if (event.isCancelled()) {
                    transport.discard(player, before);
                    return false;
                }
                event.getVelocity().checkFinite();
                if (feedback != null) {
                    hurt(player, transport.flash(player, feedback));
                    if (!current.getAsBoolean()) return false;
                }
                if (feedback != null) transport.sendRod(player, event.getVelocity());
                else transport.send(player, event.getVelocity());
                return true;
            }
        };
    }

    /** Optional across core mappings. A missing cosmetic packet must never disable combat. */
    record Flash(Method source, Constructor<?> packet) {
        static Flash resolve(Class<?> entity) {
            try {
                Method source = Class.forName("org.bukkit.craftbukkit.damage.CraftDamageSource").getMethod("getHandle");
                return new Flash(source, Class.forName("net.minecraft.network.protocol.game.ClientboundDamageEventPacket")
                        .getConstructor(entity, source.getReturnType()));
            } catch (ReflectiveOperationException | LinkageError unavailable) { return null; }
        }
    }

    /** Mirror the normal tracker bookkeeping only after a successful instant broadcast. */
    record SentMotion(Field serverEntity, Field lastSent, Method movement) {
        static SentMotion resolve(Class<?> tracking, Class<?> packet) {
            try {
                Field server = tracking.getField("serverEntity");
                Field last = server.getType().getDeclaredField("lastSentMovement");
                Method value = ServerSymbols.getter(packet, "getMovement", "movement");
                if (last.getType() != value.getReturnType() || Modifier.isStatic(last.getModifiers())
                        || Modifier.isFinal(last.getModifiers()) || !last.trySetAccessible()) return null;
                return new SentMotion(server, last, value);
            } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
                return null;
            }
        }
        void remember(Object tracking, Object packet) {
            if (tracking == null) return;
            try {
                Object server = serverEntity.get(tracking);
                if (server != null) lastSent.set(server, movement.invoke(packet));
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Optional deduplication only. Never retry an already delivered velocity.
            }
        }
    }

    /** Resolve the tracker and the version-specific dirty flag at enable. */
    static RodVelocity forServer() throws ReflectiveOperationException {
        Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
        Class<?> player = Class.forName("net.minecraft.server.level.ServerPlayer");
        Class<?> packet = Class.forName("net.minecraft.network.protocol.Packet");
        Method handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
        Method tracked = entity.getMethod("moonrise$getTrackedEntity");
        Method broadcast = tracked.getReturnType().getMethod("sendToTrackingPlayersAndSelf", packet);
        Field connection = player.getField("connection");
        Method send = connection.getType().getMethod("send", packet);
        Field dirty = ServerSymbols.velocityDirty(entity);
        Constructor<?> motion = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket")
                .getConstructor(entity);
        Flash flash = Flash.resolve(entity);
        SentMotion sent = SentMotion.resolve(tracked.getReturnType(), motion.getDeclaringClass());
        return immediate(new Transport() {
            private Object publish(Object nativePlayer, Object message) throws ReflectiveOperationException {
                Object tracking = tracked.invoke(nativePlayer);
                if (tracking != null) broadcast.invoke(tracking, message);
                else send.invoke(connection.get(nativePlayer), message);
                return tracking;
            }
            @Override public boolean flash(Player target, DamageSource source) {
                if (flash == null || !flash.source.getDeclaringClass().isInstance(source)) return false;
                try {
                    Object victim = handle.invoke(target);
                    publish(victim, flash.packet.newInstance(victim, flash.source.invoke(source)));
                    return true;
                } catch (ReflectiveOperationException unavailable) { return false; }
            }
            @Override public void send(Player target, Vector velocity) {
                deliverMotion(target, velocity, false);
            }
            @Override public void sendRod(Player target, Vector velocity) {
                deliverMotion(target, velocity, true);
            }
            private void deliverMotion(Player target, Vector velocity, boolean rod) {
                try {
                    Object nativePlayer = handle.invoke(target);
                    target.setVelocity(velocity);
                    Object message = motion.newInstance(nativePlayer);
                    Object tracking = publish(nativePlayer, message);
                    // Dirty controls the victim's velocity event. Tracking clients have a
                    // separate delta comparison: synchronise it to this exact packet, not
                    // to a later velocity set by another listener.
                    if (rod && sent != null) sent.remember(tracking, message);
                    // The tracker must not send this impulse again on its next tick.
                    dirty.setBoolean(nativePlayer, false);
                } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Cannot flush classic rod velocity", ex); }
            }
            @Override public void discard(Player target, Vector before) {
                try {
                    target.setVelocity(before);
                    dirty.setBoolean(handle.invoke(target), false);
                } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Cannot discard cancelled classic rod velocity", ex); }
            }
        });
    }
}
