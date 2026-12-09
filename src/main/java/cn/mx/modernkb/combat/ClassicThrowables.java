package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.compat.LeafThrowablePush;
import cn.mx.modernkb.config.*;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.Plugin;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;

/** Observe one native hit from collision through discard. Egg hatching and projectile removal stay native. */
public final class ClassicThrowables implements Listener {
    private static final class Contact {
        final Settings config;
        final ProjectileHitEvent collision;
        final Player shooter, victim;
        final UUID projectileId, victimId;
        Contact previous;
        EntityDamageByEntityEvent damage;
        Runnable restoreMark;
        EntityKnockbackEvent nativePush;
        Contact(Settings config, ProjectileHitEvent collision, Player shooter, Player victim) {
            this.config = config; this.collision = collision; this.shooter = shooter; this.victim = victim;
            projectileId = collision.getEntity().getUniqueId(); victimId = victim.getUniqueId();
        }
    }
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final CombatTracker tracker;
    private final ClassicCombat classic;
    private final Map<UUID, Contact> projectiles = new ConcurrentHashMap<>(), victims = new ConcurrentHashMap<>();
    public ClassicThrowables(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, ClassicCombat classic) {
        this.plugin = plugin; this.settings = settings; this.players = players; this.tracker = tracker; this.classic = classic;
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void collision(ProjectileHitEvent event) {
        Settings config = settings.get();
        Projectile direct = event.getEntity();
        if (!config.classicEnabled() || !(direct instanceof Egg || direct instanceof Snowball)
                || !(event.getHitEntity() instanceof Player victim) || !CombatTracker.owns(direct) || !CombatTracker.owns(victim)
                || !(direct.getShooter() instanceof Player shooter) || shooter == victim || !CombatTracker.owns(shooter)
                || players.get(shooter.getUniqueId()).excluded() || victim.isDead() || victim.isInvulnerable()) return;
        var pref = players.get(victim.getUniqueId());
        if (pref.excluded()) return;
        var hit = new HitContext(victim.getUniqueId(), shooter.getUniqueId(), direct.getUniqueId(), HitType.EGG_SNOWBALL,
                tracker.kind(shooter), tracker.kind(victim), "UNKNOWN", victim.isOnGround(), false, false, Double.NaN, false);
        if (!config.profiles().get(config.select(hit, pref.profile())).enabled()) return;
        Contact c = new Contact(config, event, shooter, victim);
        projectiles.put(c.projectileId, c);
        victims.compute(c.victimId, (id, head) -> { c.previous = head; return c; });
        // A deflection or a later cancellation can skip native damage and discard entirely.
        Runnable expire = () -> forget(c);
        victim.getScheduler().run(plugin, task -> expire.run(), expire);
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Egg || event.getDamager() instanceof Snowball)) return;
        Contact c = projectiles.get(event.getDamager().getUniqueId());
        if (c == null || c.victim != event.getEntity() || c.collision.isCancelled() || c.config != settings.get()
                || event.getDamageSource().getDirectEntity() != c.collision.getEntity()) return;
        // Keep the real protection/damage event, including the final decision of later listeners.
        if (event.getDamage() != 0) event.setDamage(0);
        if (classic.contactBlocked(c.victim, c.config)) { event.setCancelled(true); return; }
        c.damage = event;
    }
    // 26.4 can emit an attributed knockback while handling zero damage (including datapack-tagged eggs).
    // Claim the original event even if cancelled: removal must never replace a veto with a second push.
    @EventHandler(priority = EventPriority.LOWEST)
    public void attributed(EntityKnockbackEvent event) {
        if (!(event instanceof EntityPushedByEntityAttackEvent by)
                || event.getCause() != EntityKnockbackEvent.Cause.ENTITY_ATTACK
                || !(by.getPushedBy() instanceof Projectile direct)) return;
        Contact c = projectiles.get(direct.getUniqueId());
        if (c == null || c.victim != event.getEntity() || direct != c.collision.getEntity()
                || c.damage == null || c.collision.isCancelled() || c.config != settings.get()
                || c.victim.getLastDamageCause() != c.damage || c.damage.getFinalDamage() != 0) return;
        if (c.nativePush != null || c.damage.isCancelled()) { event.setCancelled(true); return; }
        c.nativePush = event;
        classic.claimNativeThrowable(event, direct, c.victim, c.config, c.damage);
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void nativeExtra(EntityKnockbackEvent event) {
        if (event.getCause() != EntityKnockbackEvent.Cause.UNKNOWN || !(event.getEntity() instanceof Player victim)) return;
        Contact c = victims.get(victim.getUniqueId());
        if (c == null || c.config != settings.get() || c.collision.isCancelled() || !LeafThrowablePush.directCaller()) return;
        // Leaf calls knockback + markHurt even when the preceding damage failed or was cancelled.
        c.restoreMark = LeafThrowablePush.preserveMark(victim);
        event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void removed(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Egg || event.getEntity() instanceof Snowball)) return;
        Contact c = projectiles.get(event.getEntity().getUniqueId());
        if (c == null) return;
        forget(c);
        if (event.getCause() != EntityRemoveEvent.Cause.HIT || !CombatTracker.owns(c.victim)) return;
        if (c.restoreMark != null) c.restoreMark.run();
        if (c.config != settings.get() || c.collision.isCancelled() || c.damage == null || c.damage.isCancelled()
                || c.damage.getDamage() != 0 || c.damage.getFinalDamage() != 0 || c.victim.getLastDamageCause() != c.damage) return;
        if (c.nativePush != null) {
            classic.finishNativeThrowable(c.victim, c.config, c.damage, c.nativePush);
            return;
        }
        classic.contactImpact(c.collision.getEntity(), c.shooter, c.victim, 0.4, c.damage);
    }
    private void forget(Contact c) {
        projectiles.remove(c.projectileId, c);
        // A listener can finish a nested hit before the outer projectile reaches its Leaf push.
        victims.computeIfPresent(c.victimId, (id, head) -> {
            while (head != null && projectiles.get(head.projectileId) != head) head = head.previous;
            return head;
        });
    }
}
