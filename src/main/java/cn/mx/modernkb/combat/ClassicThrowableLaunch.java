package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.config.*;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/** Leave flight, ray casts, entity hits and removal to the native projectile. */
public final class ClassicThrowableLaunch implements Listener {
    private record Start(int age, double drag, double firstLegacyDrag) {}
    // A cancelled/unspawned projectile has no scheduler. Values must not retain weak keys.
    private final Map<Projectile, Start> launches = Collections.synchronizedMap(new WeakHashMap<>());
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final ThrowableMotion motion;
    public ClassicThrowableLaunch(Plugin plugin, Supplier<Settings> settings, PlayerStore players, ThrowableMotion motion) {
        this.plugin = plugin; this.settings = settings; this.players = players; this.motion = motion;
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void throwItem(PlayerLaunchProjectileEvent event) {
        Projectile p = event.getProjectile(); Player shooter = event.getPlayer();
        if (!(p instanceof Egg || p instanceof Snowball) || !settings.get().classicEnabled()
                || !CombatTracker.owns(shooter) || players.get(shooter.getUniqueId()).excluded() || !p.hasGravity()) return;
        Location eye = shooter.getEyeLocation();
        if (shooter.getPose() == Pose.SNEAKING) {
            // Modern crouching eyes are at 1.27 instead of 1.54. Preserve modern player scale.
            eye.setY(shooter.getY() + (1.62F - .08F) * (shooter.getEyeHeight() / 1.27F));
        }
        var shot = ClassicThrowableFlight.launch(eye, ThreadLocalRandom.current());
        Location origin = shot.origin(); World world = origin.getWorld();
        if (!Bukkit.isOwnedByCurrentRegion(origin) || !world.isChunkLoaded(origin.getBlockX() >> 4, origin.getBlockZ() >> 4)) return;
        double drag = drag(p);
        var fluid = world.getFluidData(origin);
        boolean submerged = Tag.FLUIDS_WATER.isTagged(fluid.getFluidType()) && origin.getY() - origin.getBlockY() < fluid.computeHeight(origin);
        motion.launch(p, origin, ClassicThrowableFlight.beforeFirst(shot.firstStep(), drag));
        launches.put(p, new Start(p.getTicksLived(), drag, submerged ? ClassicThrowableFlight.WATER : ClassicThrowableFlight.AIR));
    }
    private static double drag(Projectile p) { return p.isInWater() ? ClassicThrowableFlight.WATER : ClassicThrowableFlight.AIR; }
    @EventHandler
    public void spawned(EntityAddToWorldEvent event) {
        if (!(event.getEntity() instanceof Projectile p) || !(p instanceof Egg || p instanceof Snowball)) return;
        Start start = launches.remove(p);
        if (start == null) return;
        p.getScheduler().runAtFixedRate(plugin, new java.util.function.Consumer<>() {
            int lastAge = start.age(); double lastDrag = start.firstLegacyDrag(), launchDrag = start.drag();
            @Override public void accept(io.papermc.paper.threadedregions.scheduler.ScheduledTask task) {
                if (!p.isValid() || !settings.get().classicEnabled() || !p.hasGravity() || p.hasNoPhysics()) { task.cancel(); return; }
                int age = p.getTicksLived(); double nextDrag = drag(p);
                Vector current = p.getVelocity();
                if (!KnockbackMath.finite(current)) { task.cancel(); return; }
                if (age == lastAge) {
                    // The entity scheduler can run before the first movement. Never apply gravity twice.
                    if (age == start.age() && launchDrag != nextDrag) {
                        Vector step = current.clone().setY(current.getY() - .03D).multiply(launchDrag);
                        motion.motion(p, ClassicThrowableFlight.beforeFirst(step, nextDrag)); launchDrag = nextDrag;
                    }
                    return;
                }
                motion.motion(p, ClassicThrowableFlight.beforeNext(current, lastDrag, nextDrag));
                lastAge = age; lastDrag = nextDrag;
            }
        }, null, 1, 1);
    }
}
