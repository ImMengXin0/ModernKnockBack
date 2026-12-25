package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.config.*;
import cn.mx.modernkb.profiler.KnockbackProfiler;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.util.Vector;

public final class KnockbackListener implements Listener {
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final CombatTracker tracker;
    private final Predicate<CombatMode> sync;
    private final Predicate<Player> syncParticipant;
    private final ClassicCombat classic;
    private final KnockbackProfiler profiler;
    private final LongAdder handled = new LongAdder();
    private final LongAdder nativeHandled = new LongAdder();
    private final LongAdder nativeFallbacks = new LongAdder();
    private final LongAdder nativeMismatches = new LongAdder();
    public KnockbackListener(Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, BooleanSupplier sync) {
        this(settings, players, tracker, sync, null);
    }
    public KnockbackListener(Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, BooleanSupplier sync, ClassicCombat classic) {
        this(settings, players, tracker, sync, classic, null);
    }
    public KnockbackListener(Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, BooleanSupplier sync,
                             ClassicCombat classic, KnockbackProfiler profiler) {
        this(settings, players, tracker, mode -> sync.getAsBoolean(), classic, profiler, player -> true);
    }
    public KnockbackListener(Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, Predicate<CombatMode> sync,
                             ClassicCombat classic, KnockbackProfiler profiler, Predicate<Player> syncParticipant) {
        this.settings = settings; this.players = players; this.tracker = tracker; this.sync = sync;
        this.syncParticipant = syncParticipant;
        this.classic = classic;
        this.profiler = profiler;
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void knockback(EntityKnockbackEvent event) {
        Settings config = settings.get();
        if (!config.enabled() || !(event.getEntity() instanceof LivingEntity victim) || !CombatTracker.owns(victim)) return;
        CombatantKind kind = tracker.kind(victim);
        if (!config.affectOthers() && kind != CombatantKind.PLAYER && kind != CombatantKind.BOT) return;
        var preference = players.get(victim.getUniqueId());
        if (preference.excluded()) return;
        HitContext context = tracker.context(victim,
                event instanceof EntityPushedByEntityAttackEvent attack ? attack.getPushedBy() : null,
                event.getCause().name(), config.mode() == CombatMode.MODERN && config.preserveSyncY() && sync.test(config.mode()));
        // Only real PvP melee can delegate Y. Resolve the recipient after classification, never for a projectile or bot.
        if (config.mode() == CombatMode.MODERN && context.syncOwnsVertical()
                && victim instanceof Player player && !syncParticipant.test(player)) context = context.withSyncVertical(false);
        if (config.classicEnabled() && classic != null && classic.isNativeThrowable(event)) context = context.asClassicThrowable();
        Settings combat = config.combatSettings(context);
        boolean modernItem = combat != config;
        if (modernItem) {
            if (classic != null) classic.releaseVelocity(victim);
            if (!combat.enabled()) return;
            context = context.withSyncVertical(combat.preserveSyncY() && sync.test(config.mode()) && context.type().melee()
                    && context.attackerKind() == CombatantKind.PLAYER && context.victimKind() == CombatantKind.PLAYER);
        }
        Vector original = event.getKnockback();
        if (!KnockbackMath.finite(original)) return;
        KnockbackProfileEvent selection = new KnockbackProfileEvent(context, combat.select(context, preference.profile()), combat.mode());
        Bukkit.getPluginManager().callEvent(selection);
        if (profiler != null) profiler.context(event, context, config, combat, selection.getProfile());
        KnockbackProfile profile = combat.profiles().get(selection.getProfile());
        if (selection.isCancelled() || profile == null || !profile.enabled()) return;
        ClassicCombat.Calculation legacy = classic == null || modernItem ? null : classic.calculate(event, context, profile, config);
        if (event.isCancelled()) return;
        NativeKnockbackMath.Result calculation;
        if (legacy != null) calculation = new NativeKnockbackMath.Result(legacy.impulse(), false, "classic-vector");
        else if (profile.nativeSettings().enabled()) {
            if (NativeKnockbackMath.supports(event, context)) {
                double strength = event instanceof com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent attack
                        ? attack.getKnockbackStrength() : Double.NaN;
                calculation = NativeKnockbackMath.calculate(original, victim.getVelocity(), strength, context, profile);
            } else calculation = NativeKnockbackMath.fallback(original, context, profile, "unsupported-event");
        } else calculation = NativeKnockbackMath.fallback(original, context, profile, "");
        if (profiler != null) profiler.calculation(event, calculation.impulse(), calculation.nativeApplied(), calculation.fallbackReason());
        var modification = new KnockbackModifyEvent(context, selection.getProfile(), original, calculation.impulse(),
                calculation.nativeApplied(), calculation.fallbackReason(), combat.mode());
        Bukkit.getPluginManager().callEvent(modification);
        if (modification.isCancelled() || event.isCancelled() || settings.get() != config) return;
        Vector result = modification.getImpulse();
        if (context.syncOwnsVertical()) result.setY(original.getY());
        event.setKnockback(result);
        if (profiler != null) profiler.applied(event, result);
        if (legacy != null) classic.prepare(event, context, config, legacy);
        // The existing tracker guard validates the actual three-axis step, damage identity and tick.
        // Enable it for old Modern cores too. Never opt Classic's Modern weapon exceptions into it.
        if (classic != null && (combat.classicEnabled() || config.mode() == CombatMode.MODERN
                && needsRangedGuard(context))) classic.recordRangedDelivery(event, context, combat);
        handled.increment();
        if (calculation.nativeApplied()) nativeHandled.increment();
        else if (legacy == null && profile.nativeSettings().enabled()) {
            nativeFallbacks.increment();
            if (!calculation.fallbackReason().equals("unsupported-event")) nativeMismatches.increment();
        }
    }
    private static boolean needsRangedGuard(HitContext hit) {
        boolean ranged = switch (hit.type()) {
            case ARROW, CROSSBOW, TRIDENT -> true;
            // A source-less withHitType call identifies the attacker as the source, not a hook.
            case FISHING_ROD -> hit.source() != null && hit.attacker() != null && !hit.source().equals(hit.attacker());
            default -> false;
        };
        if (!ranged) return false;
        // 26.4 (MC-297196) synchronizes before the next movement step. A Via client doesn't change the server tick.
        return switch (Bukkit.getMinecraftVersion()) {
            case "1.21.11", "26.1", "26.1.1", "26.1.2", "26.2", "26.3" -> true;
            default -> false;
        };
    }
    public long handled() { return handled.sum(); }
    public long nativeHandled() { return nativeHandled.sum(); }
    public long nativeFallbacks() { return nativeFallbacks.sum(); }
    public long nativeMismatches() { return nativeMismatches.sum(); }
}
