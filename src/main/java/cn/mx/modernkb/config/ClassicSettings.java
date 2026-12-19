package cn.mx.modernkb.config;

import java.nio.file.Path;
import java.util.Set;

/** Attack charge and hurt immunity are deliberately separate settings. */
public record ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                              DefenceRules defence,
                              boolean protectVelocityFromSync, boolean resetSprintOnHit,
                              boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks,
                              UtilitiesRules utilities,
                              boolean clickDensityEnabled, boolean legacyHitEffects, boolean legacyAxeDamage,
                              DamageRules damage,
                              Consumables consumables, RodRules rodTuning) {
    /** Binary compatibility with the published 4.0.0 configuration constructor. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep, DefenceRules defence,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit, boolean jumpResetEnabled,
                           int jumpResetWindowTicks, int rodMeleeIntervalTicks, UtilitiesRules utilities,
                           boolean clickDensityEnabled, boolean legacyHitEffects, boolean legacyAxeDamage,
                           DamageRules damage, Consumables consumables) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, defence, protectVelocityFromSync, resetSprintOnHit,
                jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks, utilities, clickDensityEnabled,
                legacyHitEffects, legacyAxeDamage, damage, consumables, RodRules.defaults());
    }
    public record Consumables(boolean durations, boolean damage, boolean apples, boolean regeneration) {}
    public boolean legacyPotionEffects() { return consumables.durations(); }
    public boolean legacyPotionDamage() { return consumables.damage(); }
    public boolean legacyGoldenApples() { return consumables.apples(); }
    public boolean legacyNaturalRegen() { return consumables.regeneration(); }

    /** Retain the original constructor and accessors for existing callers. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks,
                           boolean clickDensityEnabled, boolean legacyHitEffects, boolean legacyAxeDamage,
                           boolean legacyPotionEffects, boolean legacyPotionDamage, boolean legacyGoldenApples,
                           boolean legacyNaturalRegen) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep,
                DefenceRules.defaults(),
                protectVelocityFromSync, resetSprintOnHit,
                jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks,
                UtilitiesRules.defaults(),
                clickDensityEnabled, legacyHitEffects, legacyAxeDamage,
                DamageRules.defaults(),
                new Consumables(legacyPotionEffects, legacyPotionDamage, legacyGoldenApples, legacyNaturalRegen));
    }
    /** Preserve the constructor used before consumable rules were added. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks,
                           boolean clickDensityEnabled, boolean legacyHitEffects, boolean legacyAxeDamage) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync, resetSprintOnHit,
                jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks, clickDensityEnabled,
                legacyHitEffects, legacyAxeDamage, true, true, true, false);
    }
    /** Compatibility constructor for integrations using the 2.2.0 settings shape. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks,
                           boolean clickDensityEnabled, boolean legacyHitEffects) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync, resetSprintOnHit,
                jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks, clickDensityEnabled, legacyHitEffects, true);
    }
    /** Compatibility constructor for integrations using the CPS-density settings shape. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks,
                           boolean clickDensityEnabled) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync,
                resetSprintOnHit, jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks, clickDensityEnabled, true);
    }
    /** Compatibility constructor for integrations using the 2.0.5 settings shape. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks, int rodMeleeIntervalTicks) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync,
                resetSprintOnHit, jumpResetEnabled, jumpResetWindowTicks, rodMeleeIntervalTicks, true);
    }
    /** Compatibility constructor for integrations using the 1.2.3 settings shape. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync, boolean resetSprintOnHit,
                           boolean jumpResetEnabled, int jumpResetWindowTicks) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync,
                resetSprintOnHit, jumpResetEnabled, jumpResetWindowTicks, rodHitIntervalTicks);
    }
    /** Compatibility constructor for integrations using the 1.2.0 settings shape. */
    public ClassicSettings(int hitIntervalTicks, int rodHitIntervalTicks, boolean disableSweep,
                           boolean protectVelocityFromSync) {
        this(hitIntervalTicks, rodHitIntervalTicks, disableSweep, protectVelocityFromSync, false, true, 2);
    }
    /** Same semantics as legacy KnockbackManager stop_sprint; the record accessor remains API compatible. */
    public boolean stopSprint() { return resetSprintOnHit; }
    /** A sword must not interrupt the rod's own accepted hit window. */
    public int effectiveRodMeleeTicks() { return Math.max(effectiveRodHitTicks(), rodMeleeIntervalTicks); }
    /** Only the same angler's sword may advance. Explicitly extended protection remains authoritative. */
    public int effectiveRodSwordTicks() {
        int full = effectiveRodMeleeTicks();
        if (full > hitIntervalTicks || full <= 8) return full;
        return Math.max(8, full - rodTuning.swordAdvanceTicks());
    }
    /** Rod damage(0) shares the classic hurt window; old short rod settings cannot shorten it. */
    public int effectiveRodHitTicks() { return Math.max(hitIntervalTicks, rodHitIntervalTicks); }
    public static ClassicSettings defaults() { return new ClassicSettings(10, 10, true, true, false, true, 2); }
    public static ClassicSettings load(Path file) {
        var yaml = YamlFiles.load(file);
        return read(yaml);
    }
    static ClassicSettings read(org.bukkit.configuration.file.YamlConfiguration yaml) {
        Set<String> allowed = Set.of("rod-tuning", "defence", "hit-interval-ticks", "rod-hit-interval-ticks", "disable-sweep", "protect-velocity-from-sync",
                "stop_sprint", "reset-sprint-on-hit", "jump-reset-enabled", "jump-reset-window-ticks", "rod-melee-interval-ticks",
                "utilities",
                "click-density-enabled", "legacy-hit-effects", "legacy-axe-damage",
                "legacy-potion-effects", "legacy-potion-damage", "legacy-golden-apples", "legacy-natural-regen", "damage");
        for (String key : yaml.getKeys(false)) if (!allowed.contains(key)) throw new IllegalArgumentException("Unknown classic combat field: " + key);
        boolean stopSprint = KnockbackProfile.bool(yaml, "stop_sprint", false);
        boolean legacyReset = KnockbackProfile.bool(yaml, "reset-sprint-on-hit", false);
        if (yaml.contains("stop_sprint") && yaml.contains("reset-sprint-on-hit") && stopSprint != legacyReset)
            throw new IllegalArgumentException("Conflicting stop_sprint and reset-sprint-on-hit; keep only stop_sprint");
        if (!yaml.contains("stop_sprint")) stopSprint = legacyReset;
        return new ClassicSettings(ticks(yaml.get("hit-interval-ticks"), 10, "hit-interval-ticks"),
                ticks(yaml.get("rod-hit-interval-ticks"), 10, "rod-hit-interval-ticks"),
                KnockbackProfile.bool(yaml, "disable-sweep", true),
                DefenceRules.read(yaml),
                KnockbackProfile.bool(yaml, "protect-velocity-from-sync", true),
                stopSprint, KnockbackProfile.bool(yaml, "jump-reset-enabled", true),
                ticks(yaml.get("jump-reset-window-ticks"), 2, "jump-reset-window-ticks"),
                ticks(yaml.get("rod-melee-interval-ticks"), 10, "rod-melee-interval-ticks"),
                UtilitiesRules.read(yaml),
                KnockbackProfile.bool(yaml, "click-density-enabled", true),
                KnockbackProfile.bool(yaml, "legacy-hit-effects", true),
                KnockbackProfile.bool(yaml, "legacy-axe-damage", true),
                DamageRules.read(yaml),
                new Consumables(KnockbackProfile.bool(yaml, "legacy-potion-effects", true),
                        KnockbackProfile.bool(yaml, "legacy-potion-damage", true),
                        KnockbackProfile.bool(yaml, "legacy-golden-apples", true),
                        KnockbackProfile.bool(yaml, "legacy-natural-regen", false)), RodRules.read(yaml));
    }
    private static int ticks(Object raw, int fallback, String key) {
        if (raw == null) return fallback;
        if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() != Math.rint(n.doubleValue())
                || n.doubleValue() < 1 || n.doubleValue() > 40) throw new IllegalArgumentException(key + " must be integer 1..40");
        return n.intValue();
    }
}
