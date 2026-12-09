package cn.mx.modernkb.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.bukkit.entity.Player;

/** The optional Leaf push has no event source. Only intercept a direct NMS egg/snowball call. */
public final class LeafThrowablePush {
    private static final StackWalker STACK = StackWalker.getInstance();
    private static final String THROWABLE = "net.minecraft.world.entity.projectile.throwableitemprojectile.";
    private record Access(Method handle, Field dirty) {}
    private static final Access ACCESS = access();
    private static Access access() {
        try {
            return new Access(Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle"),
                    ServerSymbols.velocityDirty(Class.forName("net.minecraft.world.entity.Entity")));
        } catch (ReflectiveOperationException | LinkageError absent) { return null; }
    }
    private LeafThrowablePush() {}
    public static boolean directCaller() {
        return STACK.walk(frames -> {
            var it = frames.iterator();
            while (it.hasNext()) {
                var frame = it.next();
                if (!frame.getClassName().equals("net.minecraft.world.entity.LivingEntity") || !frame.getMethodName().equals("knockback")) continue;
                while (it.hasNext()) {
                    var caller = it.next();
                    if (caller.getClassName().equals(frame.getClassName()) && caller.getMethodName().equals("knockback")) continue;
                    return caller.getMethodName().equals("onHitEntity") && (caller.getClassName().equals(THROWABLE + "ThrownEgg")
                            || caller.getClassName().equals(THROWABLE + "Snowball"));
                }
            }
            return false;
        });
    }
    public static Runnable preserveMark(Player player) {
        if (ACCESS == null) return null;
        try {
            Object handle = ACCESS.handle.invoke(player);
            if (ACCESS.dirty.getBoolean(handle)) return null;
            var before = player.getVelocity();
            var damage = player.getLastDamageCause();
            return () -> {
                if (damage != player.getLastDamageCause() || !before.equals(player.getVelocity())) return; // Another listener supplied real motion.
                try { ACCESS.dirty.setBoolean(handle, false); }
                catch (IllegalAccessException ex) { throw new IllegalStateException(ex); }
            };
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }
}
