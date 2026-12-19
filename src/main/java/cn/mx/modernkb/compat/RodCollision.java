package cn.mx.modernkb.compat;

import java.lang.reflect.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Uses the core's block-clipped projectile sweep with the constant 1.8 fishing-hook margin. */
@FunctionalInterface
public interface RodCollision {
    float LEGACY_MARGIN = 0.3F;

    LivingEntity trace(FishHook hook);

    /** A custom bridge may opt to support only the original native sweep. */
    default LivingEntity trace(FishHook hook, Vector step, Function<List<Player>, Player> onMiss) {
        return trace(hook);
    }

    static RodCollision nativeOnly() { return hook -> null; }

    static RodCollision forServer() {
        try {
            Bridge bridge = new Bridge();
            return new RodCollision() {
                @Override public LivingEntity trace(FishHook hook) { return trace(hook, null, null); }
                @Override public LivingEntity trace(FishHook hook, Vector step, Function<List<Player>, Player> onMiss) {
                    List<Player> players = onMiss == null ? null : new ArrayList<>(2);
                    Object hit = bridge.sweep(bridge.handle(hook), step, players);
                    if (bridge.entityHit.isInstance(hit)) {
                        Object target = bridge.bukkit(bridge.hitEntity(hit));
                        return target instanceof LivingEntity living ? living : null;
                    }
                    // A nearer entity (including an item), solid block or world border always wins.
                    if (players == null || players.isEmpty() || !bridge.missed(hit)) return null;
                    return onMiss.apply(players);
                }
            };
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot initialize classic rod collision bridge", ex);
        }
    }

    /** Package visible so the offline probe executes this exact path against all supported cores. */
    final class Bridge {
        private final Method handle, position, movement, level, canHit, sweep, hitEntity, bukkit;
        private final Class<?> entityHit, serverPlayer;
        private final Method hitType;
        private final Constructor<?> vector;
        private final Object collider;

        Bridge() throws ReflectiveOperationException {
            Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
            Class<?> projectile = Class.forName("net.minecraft.world.entity.projectile.Projectile");
            Class<?> vec = Class.forName("net.minecraft.world.phys.Vec3");
            Class<?> world = Class.forName("net.minecraft.world.level.Level");
            Class<?> block = Class.forName("net.minecraft.world.level.ClipContext$Block");
            entityHit = Class.forName("net.minecraft.world.phys.EntityHitResult");
            hitType = Class.forName("net.minecraft.world.phys.HitResult").getMethod("getType");
            serverPlayer = Class.forName("net.minecraft.server.level.ServerPlayer");
            vector = vec.getConstructor(double.class, double.class, double.class);
            handle = Class.forName("org.bukkit.craftbukkit.entity.CraftFishHook").getMethod("getHandle");
            position = entity.getMethod("position"); movement = entity.getMethod("getDeltaMovement");
            level = entity.getMethod("level"); bukkit = entity.getMethod("getBukkitEntity");
            canHit = projectile.getMethod("canHitEntityPublic", entity);
            hitEntity = entityHit.getMethod("getEntity");
            collider = block.getField("COLLIDER").get(null);
            sweep = Class.forName("net.minecraft.world.entity.projectile.ProjectileUtil").getDeclaredMethod(
                    "getHitResult", vec, entity, Predicate.class, vec, world, float.class, block);
            sweep.setAccessible(true);
        }

        Object handle(FishHook hook) { return invoke(handle, hook); }
        Object bukkit(Object entity) { return invoke(bukkit, entity); }

        Object trace(Object hook) {
            Object hit = sweep(hook, null, null);
            return entityHit.isInstance(hit) ? hitEntity(hit) : null;
        }
        private Object hitEntity(Object hit) { return invoke(hitEntity, hit); }
        private boolean missed(Object hit) { return hit != null && ((Enum<?>)invoke(hitType, hit)).name().equals("MISS"); }

        private Object sweep(Object hook, Vector step, List<Player> players) {
            Predicate<Object> allowed = target -> {
                if (!(Boolean) invoke(canHit, hook, target)) return false;
                // Reuse the core's own nearby, pickable candidates; no global player scan.
                if (players != null && serverPlayer.isInstance(target) && bukkit(target) instanceof Player p) players.add(p);
                return true;
            };
            try {
                Object delta = step == null ? invoke(movement, hook) : vector.newInstance(step.getX(), step.getY(), step.getZ());
                return invoke(sweep, null, invoke(position, hook), hook, allowed, delta, invoke(level, hook), LEGACY_MARGIN, collider);
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Cannot create rod displacement", ex); }
        }

        private static Object invoke(Method method, Object receiver, Object... arguments) {
            try { return method.invoke(receiver, arguments); }
            catch (ReflectiveOperationException ex) {
                Throwable cause = ex instanceof InvocationTargetException invocation ? invocation.getCause() : ex;
                throw new IllegalStateException("Classic rod collision bridge failed", cause);
            }
        }
    }
}
