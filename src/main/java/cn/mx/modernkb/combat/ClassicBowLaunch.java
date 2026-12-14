package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.config.PlayerStore;
import cn.mx.modernkb.config.Settings;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.util.Vector;

/** Only correct the first ordinary arrow of a player's actual bow release, before spawning. */
public final class ClassicBowLaunch implements Listener {
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final ThrowableMotion motion;
    // A stopped use may produce no shot. Never keep a disconnected shooter alive.
    private final Map<Player, Integer> releases = Collections.synchronizedMap(new WeakHashMap<>());

    public ClassicBowLaunch(Supplier<Settings> settings, PlayerStore players, ThrowableMotion motion) {
        this.settings = settings;
        this.players = players;
        this.motion = motion;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void release(PlayerStopUsingItemEvent event) {
        Player shooter = event.getPlayer();
        if (event.getItem().getType() == Material.BOW && settings.get().classicEnabled()
                && CombatTracker.owns(shooter) && event.getTicksHeldFor() >= 3) {
            releases.put(shooter, shooter.getTicksLived());
        }
    }

    // Consume even a cancelled release. Replacement shots and later volleys must keep their own aim.
    @EventHandler(priority = EventPriority.LOWEST)
    public void shoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player shooter) || !CombatTracker.owns(shooter)) return;
        Integer tick = releases.remove(shooter);
        if (tick == null || tick != shooter.getTicksLived() || event.isCancelled()) return;
        Settings config = settings.get();
        if (!config.classicEnabled() || config.modernItem("BOW") || players.get(shooter.getUniqueId()).excluded()
                || event.getBow() == null || event.getBow().getType() != Material.BOW
                || !(event.getProjectile() instanceof Arrow arrow) || !CombatTracker.owns(arrow)
                || arrow.isInWorld() || !arrow.hasGravity() || arrow.hasNoPhysics() || arrow.getShooter() != shooter
                || arrow.getItemStack().getType() != Material.ARROW) return;
        float force = event.getForce();
        if (!(force >= .1F && force <= 1F)) return;

        var shot = ClassicProjectileLaunch.arrow(ClassicProjectileLaunch.eye(shooter), force, ThreadLocalRandom.current());
        if (!shot.canPlace()) return;
        // Arrows already move before drag and gravity. No per-tick velocity correction is required.
        Vector step = shot.firstStep();
        motion.launch(arrow, shot.origin(), step);
        arrow.setRotation((float)Math.toDegrees(Math.atan2(step.getX(), step.getZ())),
                (float)Math.toDegrees(Math.atan2(step.getY(), Math.hypot(step.getX(), step.getZ()))));
    }
}
