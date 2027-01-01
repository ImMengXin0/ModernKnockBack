package cn.mx.modernkb.compat;

import java.lang.reflect.Method;
import org.bukkit.Location;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Projectile;
import org.bukkit.util.Vector;

/** Position projectiles and adjust native motion without forcing velocity packets. */
public final class ThrowableMotion {
    private final Method handle, position, motion;
    public ThrowableMotion() throws ReflectiveOperationException {
        Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
        handle = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity").getMethod("getHandle");
        position = entity.getMethod("setPos", double.class, double.class, double.class);
        motion = entity.getMethod("setDeltaMovement", double.class, double.class, double.class);
    }
    public void launch(Projectile projectile, Location location, Vector velocity) {
        try {
            Object entity = handle.invoke(projectile);
            position.invoke(entity, location.getX(), location.getY(), location.getZ());
            motion.invoke(entity, velocity.getX(), velocity.getY(), velocity.getZ());
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot place classic throwable", e); }
    }
    /** The hook and target must already be attached in the same owned region. */
    public void anchor(FishHook hook, Location location) {
        try { position.invoke(handle.invoke(hook), location.getX(), location.getY(), location.getZ()); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot position attached classic hook", e); }
    }
    public void motion(Projectile projectile, Vector velocity) {
        try { motion.invoke(handle.invoke(projectile), velocity.getX(), velocity.getY(), velocity.getZ()); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot adjust classic throwable flight", e); }
    }
}
