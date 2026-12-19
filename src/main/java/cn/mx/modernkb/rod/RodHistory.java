package cn.mx.modernkb.rod;

import cn.mx.modernkb.combat.CombatTracker;
import cn.mx.modernkb.compat.RodCollision;
import cn.mx.modernkb.config.PlayerStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Short horizontal history for a missed hook. Samples are never applied to the actual entity. */
final class RodHistory {
    private record Step(int tick, double x, double z) {}
    private record Trail(UUID world, Step last, Step prior, double x, double y, double z) {}
    private final Map<UUID, Trail> moves = new ConcurrentHashMap<>();

    void clear() { moves.clear(); }
    void forget(Player player) { moves.remove(player.getUniqueId()); }

    void move(Player player, Location from, Location to) {
        if (from.getWorld() != to.getWorld() || Math.abs(to.getY() - from.getY()) > .55
                || Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ()) > .65) {
            forget(player);
            return;
        }
        if (from.getX() == to.getX() && from.getZ() == to.getZ()) return;
        UUID id = player.getUniqueId(), world = to.getWorld().getUID();
        int now = player.getTicksLived();
        Trail old = moves.get(id);
        boolean adjacent = old != null && old.world.equals(world) && Integer.toUnsignedLong(now - old.last.tick) <= 1
                && Math.abs(old.x - from.getX()) < .05 && Math.abs(old.z - from.getZ()) < .05;
        boolean same = adjacent && old.last.tick == now;
        Step last = same ? old.last : new Step(now, from.getX(), from.getZ());
        Step prior = same ? old.prior : adjacent ? old.last : null;
        moves.put(id, new Trail(world, last, prior, to.getX(), to.getY(), to.getZ()));
    }

    Player pick(FishHook hook, Player angler, List<Player> candidates, Vector step, int window, PlayerStore players) {
        if (window == 0 || !CombatTracker.owns(angler) || !CombatTracker.owns(hook)) return null;
        Vector start = hook.getLocation().toVector();
        Player best = null;
        double first = Double.POSITIVE_INFINITY;
        for (Player p : candidates) {
            if (p == angler || !CombatTracker.owns(p) || !p.isValid() || p.isDead() || p.isInvulnerable()
                    || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE
                    || p.isInsideVehicle() || p.isFlying() || p.isGliding() || p.getWorld() != hook.getWorld()
                    || players.get(p.getUniqueId()).excluded() || !angler.canSee(p)) continue;
            Trail trail = moves.get(p.getUniqueId());
            if (trail == null || !trail.world.equals(p.getWorld().getUID())) continue;
            int now = p.getTicksLived();
            if (Integer.toUnsignedLong(now - trail.last.tick) > 1) continue;
            Location current = p.getLocation();
            if (Math.abs(trail.x - current.getX()) > .1 || Math.abs(trail.z - current.getZ()) > .1
                    || Math.abs(trail.y - current.getY()) > .55) continue;
            Step past = window > 1 && angler.getPing() > 50 && trail.prior != null
                    && Integer.toUnsignedLong(now - trail.prior.tick) <= 2 ? trail.prior : trail.last;
            double t = crossing(start, step, p.getBoundingBox(), past.x - current.getX(), past.z - current.getZ());
            if (t < first && p.hasLineOfSight(hook) && angler.hasLineOfSight(p)) { first = t; best = p; }
        }
        return best;
    }

    // Intersect the hook with the target in relative coordinates. Project out longitudinal
    // motion: neither retreating nor running towards the caster can lengthen this step.
    static double crossing(Vector start, Vector step, BoundingBox box, double backX, double backZ) {
        double x = step.getX(), z = step.getZ(), horizontal = x*x + z*z;
        if (horizontal < 1e-8 || backX*backX + backZ*backZ > .65*.65) return Double.POSITIVE_INFINITY;
        double along = (backX*x + backZ*z) / horizontal;
        Vector shift = new Vector(backX - along*x, 0, backZ - along*z);
        if (shift.lengthSquared() < 1e-8) return Double.POSITIVE_INFINITY;
        if (shift.lengthSquared() > .25) shift.normalize().multiply(.5);
        Vector relative = step.clone().add(shift);
        Vector origin = start.clone().subtract(shift);
        BoundingBox bounds = box.clone().expand(RodCollision.LEGACY_MARGIN);
        if (bounds.contains(origin)) return 0;
        double length = relative.length();
        var hit = bounds.rayTrace(origin, relative, length);
        return hit == null ? Double.POSITIVE_INFINITY : origin.distance(hit.getHitPosition()) / length;
    }
}
