package cn.mx.modernkb.config;

import org.bukkit.configuration.ConfigurationSection;

/** Classic fishing hooks only. A value of zero disables the respective timing adjustment. */
public record RodRules(boolean legacyFlight, int rewindTicks, int swordAdvanceTicks) {
    public static RodRules defaults() { return new RodRules(true, 1, 1); }

    static RodRules read(ConfigurationSection root) {
        var c = RuleSection.read(root, "rod-tuning", "legacy-flight", "rewind-ticks", "sword-advance-ticks");
        if (c == null) return defaults();
        return new RodRules(KnockbackProfile.bool(c.yaml(), "legacy-flight", true),
                c.integer("rewind-ticks", 1, 0, 2), c.integer("sword-advance-ticks", 1, 0, 2));
    }
}
