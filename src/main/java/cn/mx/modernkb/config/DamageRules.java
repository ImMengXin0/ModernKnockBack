package cn.mx.modernkb.config;

import org.bukkit.configuration.ConfigurationSection;

public record DamageRules(boolean tools, boolean sharpness, boolean sprintCriticals, boolean armour,
                          boolean randomProtection, boolean durability, int wearPerHit) {
    public static DamageRules defaults() { return new DamageRules(false, false, false, false, false, false, 1); }
    static DamageRules read(ConfigurationSection root) {
        var c = RuleSection.read(root, "damage", "tools", "sharpness", "sprint-criticals", "armour",
                "random-protection", "durability", "wear-per-hit");
        if (c == null) return defaults();
        return new DamageRules(c.flag("tools"), c.flag("sharpness"), c.flag("sprint-criticals"),
                c.flag("armour"), c.flag("random-protection"), c.flag("durability"), c.integer("wear-per-hit", 1, 1, 64));
    }
}
