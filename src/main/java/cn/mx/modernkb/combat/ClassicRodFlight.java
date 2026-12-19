package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.config.KnockbackProfile;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Free flight only. The server still owns movement, collisions, liquids and fishing. */
public final class ClassicRodFlight {
    private static final double NATIVE_GRAVITY = .03D, NATIVE_DRAG = .92D;
    private static final double LEGACY_GRAVITY = .04F, LEGACY_DRAG = .92F;
    private final ThrowableMotion motion;
    private final double gravity;
    private int preparedAge;
    private boolean flying = true;

    private ClassicRodFlight(ThrowableMotion motion, int age, double gravity) {
        this.motion = motion;
        this.preparedAge = age;
        this.gravity = gravity;
    }

    public static ClassicRodFlight launch(FishHook hook, Player player, KnockbackProfile.Rod rod, ThrowableMotion motion) {
        if (hook.isInWorld() || !hook.hasGravity() || hook.hasNoPhysics()) return null;
        // In 1.8 the rod and ordinary throwables share the hand offset, Gaussian spread and 1.5 initial speed.
        var shot = ClassicProjectileLaunch.throwable(ClassicProjectileLaunch.eye(player), ThreadLocalRandom.current());
        if (!shot.canPlace()) return null;
        Vector velocity = first(shot.firstStep(), rod.horizontalSpeed(), rod.verticalSpeed());
        motion.launch(hook, shot.origin(), velocity);
        return new ClassicRodFlight(motion, hook.getTicksLived(), rod.gravityMultiplier());
    }

    static Vector first(Vector aim, double horizontal, double vertical) {
        return new Vector(aim.getX() * horizontal, aim.getY() * vertical + NATIVE_GRAVITY, aim.getZ() * horizontal);
    }

    // Leaf subtracts gravity BEFORE moving and applies drag afterwards. In 1.8 the order was
    // move -> gravity -> drag. Derive from the actual native velocity rather than replaying a cast.
    static Vector next(Vector afterDrag, double multiplier) {
        Vector step = afterDrag.clone().multiply(1 / NATIVE_DRAG);
        step.setY(step.getY() - LEGACY_GRAVITY * multiplier).multiply(LEGACY_DRAG);
        return step.setY(step.getY() + NATIVE_GRAVITY);
    }

    public void prepare(FishHook hook) {
        if (!flying) return;
        if (!hook.hasGravity() || hook.hasNoPhysics() || hook.isOnGround() || hook.isInWater()
                || hook.getState() != FishHook.HookState.UNHOOKED || hook.getHookedEntity() != null) {
            flying = false;
            return;
        }
        int age = hook.getTicksLived();
        if (age == preparedAge) return;
        Vector velocity = hook.getVelocity();
        if (!KnockbackMath.finite(velocity)) { flying = false; return; }
        motion.motion(hook, next(velocity, gravity));
        preparedAge = age;
    }

    public static Vector displacement(Vector beforeMove) {
        return beforeMove.clone().setY(beforeMove.getY() - NATIVE_GRAVITY);
    }
}
