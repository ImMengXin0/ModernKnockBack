package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.MovementEfficiencySync;
import cn.mx.modernkb.config.PlayerStore;
import cn.mx.modernkb.config.Settings;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/** Modern movement samples block speed after moving, even on the first airborne tick. */
final class ClassicTerrain {
    static final float BELOW = .500001F;
    private static final NamespacedKey KEY = new NamespacedKey("modernknockback", "classic_takeoff");
    private final Plugin plugin;
    private final MovementEfficiencySync sync;
    private record Launch(Settings settings, int tick, EntityDamageEvent damage, EntityKnockbackEvent hit, Vector before) {}
    private final ConcurrentHashMap<UUID, Launch> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> active = new ConcurrentHashMap<>();

    ClassicTerrain(Plugin plugin, MovementEfficiencySync sync) {
        this.plugin = plugin;
        this.sync = sync;
    }

    static boolean ordinaryMovement(Player p) {
        return p.hasGravity() && !p.isFlying() && !p.isInWater() && !p.isInLava()
                && !p.isClimbing() && !p.isGliding() && !p.isInsideVehicle();
    }

    private static boolean slow(Material type) {
        return type == Material.SOUL_SAND || type == Material.HONEY_BLOCK;
    }

    static boolean slowedAt(Location feet) {
        if (feet == null || !feet.isWorldLoaded() || !Bukkit.isOwnedByCurrentRegion(feet)) return false;
        var world = feet.getWorld();
        int x = feet.getBlockX(), y = feet.getBlockY(), z = feet.getBlockZ();
        if (!world.isChunkLoaded(x >> 4, z >> 4) || y < world.getMinHeight() || y >= world.getMaxHeight()) return false;
        var block = world.getBlockAt(x, y, z).getType();
        if (block == Material.WATER || block == Material.BUBBLE_COLUMN) return false;
        if (slow(block)) return true;
        int below = Location.locToBlock(feet.getY() - BELOW);
        return below < y && below >= world.getMinHeight() && slow(world.getBlockAt(x, below, z).getType());
    }

    static double speedFactor(Player player, Vector target) {
        if (!slowedAt(player.getLocation().add(target))) return 1;
        var efficiency = player.getAttribute(Attribute.MOVEMENT_EFFICIENCY);
        if (efficiency == null) return 1;
        return .4F + (float) efficiency.getValue() * (1F - .4F);
    }

    void track(Player player, EntityKnockbackEvent hit, Settings settings) {
        UUID id = player.getUniqueId();
        pending.remove(id);
        if (hit.isCancelled() || !settings.classicEnabled() || !slowedAt(player.getLocation())
                || !ordinaryMovement(player)) return;
        var launch = new Launch(settings, player.getTicksLived(), player.getLastDamageCause(), hit, player.getVelocity().clone());
        pending.put(id, launch);
        // Leaf can run the victim's next scheduler pass before sending an arrow's velocity.
        var cleanup = new RemoveEntryTask<>(pending, id, launch);
        if (player.getScheduler().runDelayed(plugin, cleanup, cleanup, 2L) == null) cleanup.run();
    }

    void dispatch(PlayerVelocityEvent event, Settings settings, PlayerStore players) {
        if (pending.isEmpty()) return;
        var player = event.getPlayer();
        if (!CombatTracker.owns(player)) return;
        var launch = pending.remove(player.getUniqueId());
        if (launch == null || event.isCancelled() || launch.settings != settings || launch.hit.isCancelled()
                || players.get(player.getUniqueId()).excluded()
                || player.getLastDamageCause() != launch.damage || launch.damage != null && launch.damage.isCancelled()
                || !ClassicCombat.within(launch.tick, player.getTicksLived(), 2)) return;
        Vector target = launch.before.clone().add(launch.hit.getKnockback());
        if (target.equals(launch.before)) return;
        Vector motion = event.getVelocity();
        // Vanilla melee can pass the unchanged pre-hit vector to the velocity event.
        if (motion.equals(launch.before)) motion = player.getVelocity();
        if (motion.equals(target)) launch(player, motion);
    }

    private void launch(Player player, Vector motion) {
        if (!KnockbackMath.finite(motion) || motion.getY() <= 0
                || motion.getX() == 0 && motion.getZ() == 0 || !ordinaryMovement(player)
                || !slowedAt(player.getLocation().add(motion))) return;
        var efficiency = player.getAttribute(Attribute.MOVEMENT_EFFICIENCY);
        if (efficiency == null || efficiency.getValue() >= 1 || efficiency.getModifier(KEY) != null) return;
        UUID id = player.getUniqueId();
        Object token = new Object();
        if (active.putIfAbsent(id, token) != null) return;
        // A .34 rod launch from soul sand still samples it after the second move
        // (.875 + .34 + (.34 - .08) * .98 < 1.500001). Allow one scheduler tick of margin.
        var task = player.getScheduler().runDelayed(plugin, ignored -> {
            if (active.remove(id, token)) removeModifier(player);
        }, () -> active.remove(id, token), 3L);
        if (task == null) {
            active.remove(id, token);
            return;
        }
        efficiency.addTransientModifier(new AttributeModifier(KEY, 1, AttributeModifier.Operation.ADD_NUMBER));
        sync.send(player);
    }

    void clear(Player player) {
        pending.remove(player.getUniqueId());
        if (active.remove(player.getUniqueId()) != null) removeModifier(player);
    }

    private static void removeModifier(Player player) {
        var efficiency = player.getAttribute(Attribute.MOVEMENT_EFFICIENCY);
        if (efficiency != null && efficiency.getModifier(KEY) != null) efficiency.removeModifier(KEY);
    }
}
