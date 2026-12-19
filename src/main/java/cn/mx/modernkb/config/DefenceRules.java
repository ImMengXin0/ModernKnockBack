package cn.mx.modernkb.config;

import org.bukkit.configuration.ConfigurationSection;

public record DefenceRules(boolean swordBlocking, boolean shieldReduction, boolean disableOffhand,
                           boolean limitReach, double survivalReach, double creativeReach, double hitboxMargin,
                           boolean changePearlCooldown, int pearlCooldownTicks) {
    public static DefenceRules defaults() { return new DefenceRules(false, false, false, false, 3, 4, .1, false, 0); }
    static DefenceRules read(ConfigurationSection root) {
        var c = RuleSection.read(root, "defence", "sword-blocking", "shield-reduction", "disable-offhand",
                "limit-reach", "survival-reach", "creative-reach", "hitbox-margin",
                "change-pearl-cooldown", "pearl-cooldown-ticks");
        if (c == null) return defaults();
        return new DefenceRules(c.flag("sword-blocking"), c.flag("shield-reduction"), c.flag("disable-offhand"),
                c.flag("limit-reach"), c.number("survival-reach", 3, 0, 6), c.number("creative-reach", 4, 0, 6),
                c.number("hitbox-margin", .1, 0, 1), c.flag("change-pearl-cooldown"),
                c.integer("pearl-cooldown-ticks", 0, 0, 12000));
    }
}
