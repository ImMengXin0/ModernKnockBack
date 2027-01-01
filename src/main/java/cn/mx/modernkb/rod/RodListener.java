package cn.mx.modernkb.rod;

import cn.mx.modernkb.combat.CombatTracker;
import cn.mx.modernkb.combat.ClassicCombat;
import cn.mx.modernkb.combat.ClassicRodFlight;
import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.api.HitType;
import cn.mx.modernkb.config.*;
import cn.mx.modernkb.compat.RodCollision;
import cn.mx.modernkb.compat.RodSwing;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.plugin.Plugin;

public final class RodListener implements Listener {
    // FishingHook.tick in 1.21.11 subtracts 0.03 from Y before native movement and drag.
    private static final double NATIVE_GRAVITY = 0.03;
    private record Times(Integer cast, Integer reel, RodSwing.Cast swing) {}
    private record Flight(Location origin, int born, ClassicRodFlight legacy) {
        static final Flight PENDING = new Flight(null, 0, null); // Before the first scheduled flight tick.
        boolean expired(FishHook hook, KnockbackProfile.Rod rod) {
            if (origin == null) return false;
            if (rod.lifetimeTicks() > 0 && Integer.toUnsignedLong(hook.getTicksLived() - born) >= rod.lifetimeTicks()) return true;
            if (rod.maxDistance() == 0) return false;
            var position = hook.getLocation();
            return origin.getWorld() != position.getWorld() || origin.distanceSquared(position) > rod.maxDistance() * rod.maxDistance();
        }
    }
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final CombatTracker tracker;
    private final ClassicCombat classic;
    private final RodCollision collision;
    private final ThrowableMotion motion;
    private final RodSwing swings;
    private final RodHistory history = new RodHistory();
    private final Map<UUID, Times> times = new ConcurrentHashMap<>();
    private final Set<ScheduledTask> tasks = ConcurrentHashMap.newKeySet();
    private final Map<FishHook, Flight> hooks = new ConcurrentHashMap<>();
    private final Map<FishHook, ProjectileHitEvent> sweptEvents = new ConcurrentHashMap<>();
    public RodListener(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker) {
        this(plugin, settings, players, tracker, null);
    }
    public RodListener(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, ClassicCombat classic) {
        this(plugin, settings, players, tracker, classic, RodCollision.nativeOnly());
    }
    public RodListener(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker,
                       ClassicCombat classic, RodCollision collision) {
        this(plugin, settings, players, tracker, classic, collision, null);
    }
    public RodListener(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker,
                       ClassicCombat classic, RodCollision collision, ThrowableMotion motion) {
        this(plugin, settings, players, tracker, classic, collision, motion, RodSwing.DISABLED);
    }
    public RodListener(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker,
                       ClassicCombat classic, RodCollision collision, ThrowableMotion motion, RodSwing swings) {
        this.swings = swings;
        this.motion = motion;
        this.plugin = plugin; this.settings = settings; this.players = players; this.tracker = tracker;
        this.classic = classic; this.collision = collision;
    }
    // A swept immune hook can still cross the native hitbox while travelling onwards.
    // Mark repeats before ordinary listeners see them, not only at our final veto.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void suppressRepeat(ProjectileHitEvent event) {
        if (event.getEntity() instanceof FishHook hook && event.getHitEntity() instanceof LivingEntity
                && CombatTracker.owns(hook) && ClassicRodContact.spent(hook)) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void impact(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof FishHook hook) || !(event.getHitEntity() instanceof LivingEntity victim)
                || !CombatTracker.owns(hook)) return;
        var inFlight = sweptEvents.get(hook);
        if (inFlight != null) {
            // The owner of the sweep reads the final cancellation decision after dispatch.
            if (event != inFlight) event.setCancelled(true);
            return;
        }
        if (!(hook.getShooter() instanceof Player player) || !CombatTracker.owns(player)) return;
        var rod = config(player);
        if (rod == null) return;
        // Own the classic collision: vanilla may attach even after protection rejects the damage.
        boolean legacy = settings.get().classicEnabled();
        boolean cancelled = event.isCancelled();
        if (legacy) event.setCancelled(true);
        try {
            if (!cancelled && (!legacy || !ClassicRodContact.spent(hook))) applyImpact(hook, player, victim, rod);
        } finally {
            if (legacy) {
                ClassicRodContact.finish(hook);
                if (hook.isValid()) hooks.putIfAbsent(hook, Flight.PENDING);
            }
        }
    }
    private void applyImpact(FishHook hook, Player player, LivingEntity victim, KnockbackProfile.Rod rod) {
        if (!CombatTracker.owns(victim) || rod.impactStrength() <= 0 || players.get(victim.getUniqueId()).excluded()) return;
        var kind = tracker.kind(victim);
        if (!settings.get().affectOthers() && kind != cn.mx.modernkb.api.CombatantKind.PLAYER && kind != cn.mx.modernkb.api.CombatantKind.BOT) return;
        if (settings.get().classicEnabled()) {
            if (classic == null) return;
            // One accepted Classic contact owns both feedback and velocity delivery.
            if (classic.rodImpactResult(hook, player, victim, rod.impactStrength()) == ClassicCombat.RodResult.APPLIED
                    && motion != null && CombatTracker.owns(hook) && hook.isValid()
                    && CombatTracker.owns(victim) && victim.isValid() && hook.getWorld() == victim.getWorld()
                    && hook.getHookedEntity() == victim) {
                // The native FLYING -> HOOKED transition spends a tick at the start of the
                // swept segment. Place the bobber at its normal attachment point immediately.
                motion.anchor(hook, victim.getLocation().add(0, .8 * victim.getHeight(), 0));
            }
            return;
        }
        var direction = hook.getVelocity();
        if (direction.getX() * direction.getX() + direction.getZ() * direction.getZ() < 1.0e-12) return;
        var before = victim.getVelocity();
        tracker.withSource(player, victim, hook, HitType.FISHING_ROD,
                () -> victim.knockback(rod.impactStrength(), -direction.getX(), -direction.getZ()));
        // Modern collision KB needs a dirty velocity only when native KB changed it.
        var after = victim.getVelocity();
        if (!after.equals(before)) victim.setVelocity(after);
    }
    private KnockbackProfile.Rod config(Player player) {
        Settings config = settings.get();
        var preference = players.get(player.getUniqueId());
        if (!config.enabled() || preference.excluded()) return null;
        var profile = config.profiles().get(config.rodProfile(preference.profile()));
        return profile.enabled() && profile.rod().enabled() ? profile.rod() : null;
    }
    public static boolean blocked(Integer previous, int now, int interval) {
        return previous != null && interval > 0 && Integer.toUnsignedLong(now - previous) < interval;
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventClassicPull(PlayerFishEvent event) {
        if (event.isCancelled() || event.getState() != PlayerFishEvent.State.CAUGHT_ENTITY
                || !(event.getCaught() instanceof LivingEntity)
                || !CombatTracker.owns(event.getPlayer()) || !CombatTracker.owns(event.getHook())
                || !ClassicRodContact.spent(event.getHook())
                    && (!settings.get().classicEnabled() || config(event.getPlayer()) == null)) return;
        // Cancellation happens before native pullEntity and before the client pull status packet (31).
        // A retained classic hook remains protected while a mode/exclusion change is being cleaned up.
        event.setCancelled(true);
        FishHook hook = event.getHook();
        removeOwnedHook(hook);
        recordReel(event); // This reel succeeded even though Classic cancelled the native pull.
    }
    private void recordReel(PlayerFishEvent event) {
        Player player = event.getPlayer();
        Times old = times.get(player.getUniqueId());
        // One retrieval can emit multiple CAUGHT_FISH events. Consume only the matching cast.
        RodSwing.Cast swing = old == null ? null : old.swing;
        boolean matches = swing != null && CombatTracker.owns(event.getHook()) && swing.matches(event.getHook());
        times.put(player.getUniqueId(), new Times(old == null ? null : old.cast, player.getTicksLived(), matches ? null : swing));
        if (matches && config(player) != null) swing.reel(player, event.getHand());
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void spawned(EntityAddToWorldEvent event) {
        // FISHING fires before launch. A later cancellation must not show a phantom cast.
        if (swings == RodSwing.DISABLED || !(event.getEntity() instanceof FishHook hook) || !CombatTracker.owns(hook)
                || !(hook.getShooter() instanceof Player player) || !CombatTracker.owns(player)) return;
        Times current = times.get(player.getUniqueId());
        if (current != null && current.swing != null) current.swing.spawned(player, hook);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void limit(PlayerFishEvent event) {
        Player player = event.getPlayer();
        if (event.getState() != PlayerFishEvent.State.FISHING || !CombatTracker.owns(player)) return;
        var rod = config(player);
        if (rod == null) return;
        Times previous = times.get(player.getUniqueId());
        int now = player.getTicksLived();
        if (previous != null && (blocked(previous.cast, now, rod.castTicks()) || blocked(previous.reel, now, rod.recastTicks())))
            event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void accepted(PlayerFishEvent event) {
        Player player = event.getPlayer();
        if (event.isCancelled() || !CombatTracker.owns(player)) return;
        var rod = config(player);
        if (rod == null) return;
        UUID id = player.getUniqueId();
        int now = player.getTicksLived();
        if (event.getState() == PlayerFishEvent.State.FISHING) {
            Times old = times.get(id);
            FishHook hook = event.getHook();
            boolean launched = CombatTracker.owns(hook);
            var swing = launched ? swings.prepare(player, hook, event.getHand()) : null;
            times.put(id, new Times(now, old == null ? null : old.reel, swing));
            Settings snapshot = settings.get();
            hooks.putIfAbsent(hook, Flight.PENDING);
            if (!snapshot.classicEnabled() && rod.horizontalSpeed() == 1 && rod.verticalSpeed() == 1
                    && rod.gravityMultiplier() == 1 && rod.maxDistance() == 0 && rod.lifetimeTicks() == 0) return;
            // The hook is not yet valid/spawned here. Ownership, not validity, allows safe launch tuning.
            if (launched) {
                ClassicRodFlight legacy = snapshot.classicEnabled() && motion != null && snapshot.classic().rodTuning().legacyFlight()
                        ? ClassicRodFlight.launch(hook, player, rod, motion) : null;
                if (legacy == null) launch(hook, rod);
                else hooks.put(hook, new Flight(null, 0, legacy));
            }
            hook.getScheduler().run(plugin, task -> {
                if (hook.isValid() && plugin.isEnabled() && settings.get() != snapshot) removeOwnedHook(hook);
                else if (!event.isCancelled() && hook.isValid() && plugin.isEnabled() && snapshot.enabled()) {
                    if (!launched) launch(hook, rod);
                    prepare(hook, rod, hooks.get(hook));
                    sweep(hook, snapshot);
                    if (!hook.isValid()) return;
                    start(hook, rod, snapshot);
                }
            }, null);
        } else if (isReel(event.getState())) {
            // REEL_IN runs just before the core discards a free hook. A real flight step
            // can be due before the hook's region scheduler gets to run, just like a slot change.
            if (event.getState() == PlayerFishEvent.State.REEL_IN && settings.get().classicEnabled()) {
                FishHook hook = event.getHook();
                if (CombatTracker.owns(hook) && hook.isValid() && hook.getTicksLived() > 0
                        && hook.getShooter() == player && player.getFishHook() == hook)
                    finishFlight(hook, settings.get(), rod);
            }
            recordReel(event);
        }
    }
    public static boolean isReel(PlayerFishEvent.State state) {
        return state == PlayerFishEvent.State.REEL_IN || state == PlayerFishEvent.State.IN_GROUND
                || state == PlayerFishEvent.State.CAUGHT_ENTITY || state == PlayerFishEvent.State.CAUGHT_FISH;
    }
    private void launch(FishHook hook, KnockbackProfile.Rod rod) {
        var velocity = hook.getVelocity();
        if (rod.horizontalSpeed() != 1 || rod.verticalSpeed() != 1) {
            velocity.setX(velocity.getX() * rod.horizontalSpeed()).setZ(velocity.getZ() * rod.horizontalSpeed())
                    .setY(velocity.getY() * rod.verticalSpeed());
            hook.setVelocity(velocity);
        }
    }
    private void start(FishHook hook, KnockbackProfile.Rod rod, Settings snapshot) {
        if (!snapshot.classicEnabled() && rod.gravityMultiplier() == 1 && rod.maxDistance() == 0 && rod.lifetimeTicks() == 0) return;
        Flight initial = hooks.get(hook);
        if (initial == null) return;
        var flight = new Flight(hook.getLocation(), hook.getTicksLived(), initial.legacy);
        hooks.replace(hook, flight);
        ScheduledTask[] holder = new ScheduledTask[1];
        ScheduledTask task = hook.getScheduler().runAtFixedRate(plugin, scheduled -> {
            if (!plugin.isEnabled() || settings.get() != snapshot || !snapshot.enabled() || !hook.isValid()) {
                scheduled.cancel(); tasks.remove(scheduled); hooks.remove(hook); return;
            }
            if (flight.expired(hook, rod)) { removeOwnedHook(hook); scheduled.cancel(); tasks.remove(scheduled); return; }
            prepare(hook, rod, flight);
            sweep(hook, snapshot);
            if (!hook.isValid()) { scheduled.cancel(); tasks.remove(scheduled); hooks.remove(hook); }
        }, () -> { if (holder[0] != null) tasks.remove(holder[0]); hooks.remove(hook); }, 1, 1);
        holder[0] = task;
        if (task != null && !task.isCancelled()) tasks.add(task);
    }
    private void prepare(FishHook hook, KnockbackProfile.Rod rod, Flight flight) {
        if (flight != null && flight.legacy != null) {
            if (ClassicRodContact.freeFlight(hook)) flight.legacy.prepare(hook);
        } else accelerateFall(hook, rod);
    }
    private void accelerateFall(FishHook hook, KnockbackProfile.Rod rod) {
        if (rod.gravityMultiplier() == 1 || !CombatTracker.owns(hook) || !hook.isValid() || !hook.hasGravity()
                || hook.getState() != FishHook.HookState.UNHOOKED || hook.getHookedEntity() != null
                || hook.isOnGround() || hook.isInWater() || !ClassicRodContact.freeFlight(hook)) return;
        var velocity = hook.getVelocity().clone();
        if (!cn.mx.modernkb.combat.KnockbackMath.finite(velocity)) return;
        // Add only the extra acceleration; native tick still supplies gravity and drag once.
        velocity.setY(velocity.getY() - NATIVE_GRAVITY * (rod.gravityMultiplier() - 1));
        hook.setVelocity(velocity);
    }
    /** Resolve the current flight step before the new slot can invalidate the hook or start a melee hit. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void switchFromRod(PlayerItemHeldEvent event) {
        Settings snapshot = settings.get();
        Player player = event.getPlayer();
        if (event.isCancelled() || !snapshot.classicEnabled() || !CombatTracker.owns(player)) return;
        var inventory = player.getInventory();
        if (!isRod(inventory.getItem(event.getPreviousSlot())) || isRod(inventory.getItem(event.getNewSlot()))
                || isRod(inventory.getItemInOffHand())) return;
        FishHook hook = player.getFishHook();
        if (hook == null || !CombatTracker.owns(hook) || !hook.isValid() || hook.getShooter() != player) return;
        var rod = config(player);
        if (rod == null || !hooks.containsKey(hook) || sweptEvents.containsKey(hook)) return;
        if (!ClassicRodContact.spent(hook) && (hook.getState() != FishHook.HookState.UNHOOKED
                || hook.getHookedEntity() != null || hook.isOnGround() || hook.isInWater())) return;
        finishFlight(hook, snapshot, rod);
        // Don't wait for shouldStopFishing on the next entity tick. A fast swap back
        // would otherwise reel the previous hook instead of casting a new one.
        if (settings.get() == snapshot && !event.isCancelled() && CombatTracker.owns(player)
                && CombatTracker.owns(hook) && hook.isValid() && player.getFishHook() == hook
                && hook.getShooter() == player) removeOwnedHook(hook);
    }
    private void finishFlight(FishHook hook, Settings snapshot, KnockbackProfile.Rod rod) {
        Flight flight = hooks.get(hook);
        if (flight == null || flight.expired(hook, rod) || ClassicRodContact.spent(hook)
                || sweptEvents.containsKey(hook)) return;
        if (flight.legacy != null) prepare(hook, rod, flight);
        sweep(hook, snapshot);
    }
    private static boolean isRod(ItemStack item) { return item != null && item.getType() == Material.FISHING_ROD; }
    private void sweep(FishHook hook, Settings snapshot) {
        if (!snapshot.classicEnabled() || !CombatTracker.owns(hook) || !hook.isValid()
                || ClassicRodContact.spent(hook)
                || hook.getState() != FishHook.HookState.UNHOOKED || hook.getHookedEntity() != null
                || hook.isOnGround() || hook.isInWater()
                || !(hook.getShooter() instanceof Player player) || !CombatTracker.owns(player)) return;
        var rod = config(player);
        if (rod == null || rod.impactStrength() <= 0) return;
        LivingEntity victim;
        int rewind = snapshot.classic().rodTuning().rewindTicks();
        Flight flight = hooks.get(hook);
        if (motion != null && (rewind > 0 || flight != null && flight.legacy != null)) {
            var step = hook.hasGravity() ? ClassicRodFlight.displacement(hook.getVelocity()) : hook.getVelocity();
            if (!cn.mx.modernkb.combat.KnockbackMath.finite(step)) return;
            victim = collision.trace(hook, step, rewind == 0 ? null
                    : targets -> history.pick(hook, player, targets, step, rewind, players));
        } else victim = collision.trace(hook);
        if (victim == null || victim == player || !CombatTracker.owns(victim)) return;
        // Dispatch through the usual protection listeners and the one existing impact pipeline.
        // Even a cancelled contact spends this hook; it stays visible but cannot retry.
        var hit = new ProjectileHitEvent(hook, victim);
        if (sweptEvents.putIfAbsent(hook, hit) != null) return;
        try {
            org.bukkit.Bukkit.getPluginManager().callEvent(hit);
            if (!hit.isCancelled() && settings.get() == snapshot && CombatTracker.owns(player) && config(player) == rod && CombatTracker.owns(hook)
                    && hook.isValid() && hook.getShooter() == player && !ClassicRodContact.spent(hook))
                applyImpact(hook, player, victim, rod);
        } finally {
            sweptEvents.remove(hook, hit);
            ClassicRodContact.finish(hook);
            if (CombatTracker.owns(hook) && hook.isValid()) hooks.putIfAbsent(hook, Flight.PENDING);
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moving(PlayerMoveEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || config.classic().rodTuning().rewindTicks() == 0
                || event instanceof PlayerTeleportEvent || !event.hasChangedPosition()) return;
        if (CombatTracker.owns(event.getPlayer())) history.move(event.getPlayer(), event.getFrom(), event.getTo());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) { history.forget(event.getPlayer()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) { history.forget(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) {
        history.forget(event.getPlayer());
        times.remove(event.getPlayer().getUniqueId());
        retirePlayerHooks(event.getPlayer());
    }
    @EventHandler public void respawn(PlayerRespawnEvent event) {
        history.forget(event.getPlayer());
        times.remove(event.getPlayer().getUniqueId());
        retirePlayerHooks(event.getPlayer());
    }
    @EventHandler public void removed(org.bukkit.event.entity.EntityRemoveEvent event) {
        if (event.getEntity() instanceof FishHook hook) hooks.remove(hook);
    }
    private void retirePlayerHooks(Player player) {
        for (FishHook hook : new ArrayList<>(hooks.keySet())) {
            Runnable retire = () -> {
                if (!CombatTracker.owns(hook) || !hook.isValid()) return;
                if (hook.getShooter() == player || hook.getHookedEntity() == player) removeOwnedHook(hook);
            };
            if (CombatTracker.owns(hook)) retire.run();
            else hook.getScheduler().run(plugin, task -> retire.run(), null);
        }
    }
    private void removeOwnedHook(FishHook hook) {
        if (!CombatTracker.owns(hook)) return;
        if (hook.isValid()) {
            hook.setHookedEntity(null);
            // Native tracking removal clears each viewer's hideEntity UUID record.
            hook.remove();
        }
        hooks.remove(hook);
    }
    public void reset() {
        tasks.forEach(ScheduledTask::cancel); tasks.clear(); times.clear(); history.clear();
        for (FishHook hook : new ArrayList<>(hooks.keySet())) {
            if (CombatTracker.owns(hook)) removeOwnedHook(hook);
            else hook.getScheduler().run(plugin, task -> removeOwnedHook(hook), null);
        }
        hooks.clear();
    }
    public void close() {
        tasks.forEach(ScheduledTask::cancel); tasks.clear(); times.clear(); history.clear();
        // Paper's main thread and Folia's normal shutdown thread can remove their owned
        // hooks now. Never schedule plugin tasks after disable or touch a foreign region.
        for (FishHook hook : new ArrayList<>(hooks.keySet())) removeOwnedHook(hook);
        hooks.clear();
    }
}
