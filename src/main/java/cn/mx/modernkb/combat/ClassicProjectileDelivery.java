package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.api.HitType;
import cn.mx.modernkb.config.Settings;
import cn.mx.modernkb.config.PlayerStore;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.Vector;

/** Use the existing tracker dispatch. Older cores can simulate one step before sending ranged KB. */
final class ClassicProjectileDelivery {
    private record Sample(Settings config, int tick, EntityDamageEvent damage, EntityKnockbackEvent event,
                          Vector before, double drag, double gravity) {}
    private final ConcurrentHashMap<UUID, Sample> samples = new ConcurrentHashMap<>();

    void begin(Player player, EntityKnockbackEvent event) {
        var id = player.getUniqueId();
        Sample sample = samples.get(id);
        if (sample == null) return;
        // Classic already folds Punch into the first push. Its suppressed second component
        // must not invalidate that same arrow's still-undelivered tracker sample.
        if (sample.config.classicEnabled() && event.getCause() == EntityKnockbackEvent.Cause.PUSH
                && event instanceof EntityPushedByEntityAttackEvent by
                && sample.event instanceof EntityPushedByEntityAttackEvent original
                && original.getPushedBy() == by.getPushedBy() && sample.damage == player.getLastDamageCause()
                && sample.tick == player.getTicksLived()) return;
        samples.remove(id, sample);
    }

    void record(EntityKnockbackEvent event, HitType type, Settings config) {
        // A scoped Modern hook contact uses LivingEntity.knockback without damaging the player.
        // The last damage may be null. Keep its identity solely to invalidate the sample on a new hit.
        boolean hook = type == HitType.FISHING_ROD && config.mode() == CombatMode.MODERN
                && event.getCause() == EntityKnockbackEvent.Cause.UNKNOWN;
        if (!hook && type != HitType.ARROW && type != HitType.CROSSBOW && type != HitType.TRIDENT) return;
        if (!(event.getEntity() instanceof Player p) || !ClassicTerrain.ordinaryMovement(p)) return;
        var damage = p.getLastDamageCause();
        if (!hook && (!(event instanceof EntityPushedByEntityAttackEvent by)
                || !(by.getPushedBy() instanceof AbstractArrow arrow) || damage == null || damage.isCancelled()
                || damage.getDamageSource().getDirectEntity() != arrow)) return;
        var gravity = p.getAttribute(Attribute.GRAVITY);
        if (gravity == null) return;
        double drag = .91F;
        if (p.isOnGround()) {
            // Same X/Z as the region-owned player; no neighbor region or chunk load.
            var under = p.getLocation().subtract(0, config.classicEnabled() ? ClassicTerrain.BELOW : .5, 0);
            drag = .91F * under.getBlock().getType().getSlipperiness();
        }
        samples.put(p.getUniqueId(), new Sample(config, p.getTicksLived(), damage, event, p.getVelocity().clone(), drag, gravity.getValue()));
    }
    Vector consume(PlayerVelocityEvent event, Settings config, PlayerStore players) {
        var player = event.getPlayer();
        var s = samples.remove(player.getUniqueId());
        if (s == null || s.config != config || players.get(player.getUniqueId()).excluded() || event.isCancelled() || s.event.isCancelled()
                || (s.damage != null && s.damage.isCancelled())
                || player.getLastDamageCause() != s.damage || Integer.compareUnsigned(player.getTicksLived() - s.tick, 1) > 0) return null;
        Vector target = s.before.clone().add(s.event.getKnockback());
        Vector current = player.getVelocity();
        if (!current.equals(event.getVelocity())) return null;
        if (!oneOrdinaryStep(target, current, s.drag, s.gravity)) {
            // Older trackers can also have sampled soul sand/honey at the end of that very step.
            if (!config.classicEnabled() || !KnockbackMath.finite(target) || target.equals(current)
                    || !ClassicTerrain.ordinaryMovement(player)) return null;
            double factor = ClassicTerrain.speedFactor(player, target);
            if (factor >= 1 || !oneOrdinaryStep(target, current, s.drag * factor, s.gravity)) return null;
        }
        event.setVelocity(target.clone());
        return target;
    }
    static boolean oneOrdinaryStep(Vector target, Vector actual, double drag, double gravity) {
        if (!KnockbackMath.finite(target) || !KnockbackMath.finite(actual) || target.equals(actual)) return false;
        // Only the unmodified one-step signature. Collisions, extra impulses and custom drag keep their own motion.
        return close(target.getX() * drag, actual.getX()) && close(target.getZ() * drag, actual.getZ())
                && close((target.getY() - gravity) * .98F, actual.getY());
    }
    private static boolean close(double a, double b) { return Math.abs(a-b) <= 1e-7 * Math.max(1,Math.abs(a)); }
    void clear(UUID id) { samples.remove(id); }
    void clear() { samples.clear(); }
}
