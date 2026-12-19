package cn.mx.modernkb.config;

import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/** Validate the complete section before publishing a Classic settings snapshot. */
record RuleSection(ConfigurationSection yaml, String name) {
    static RuleSection read(ConfigurationSection root, String name, String... keys) {
        var section = root.getConfigurationSection(name);
        if (section == null) {
            if (root.contains(name)) throw new IllegalArgumentException("Expected a section: " + name);
            return null;
        }
        var allowed = Set.of(keys);
        for (String key : section.getKeys(false))
            if (!allowed.contains(key)) throw new IllegalArgumentException("Unknown field: " + name + "." + key);
        return new RuleSection(section, name);
    }
    boolean flag(String key) { return KnockbackProfile.bool(yaml, key, false); }
    double number(String key, double fallback, double min, double max) {
        Object raw = yaml.get(key);
        if (raw == null) return fallback;
        if (!(raw instanceof Number value) || !Double.isFinite(value.doubleValue())
                || value.doubleValue() < min || value.doubleValue() > max)
            throw new IllegalArgumentException(name + "." + key + " must be within " + min + ".." + max);
        return value.doubleValue();
    }
    int integer(String key, int fallback, int min, int max) {
        double value = number(key, fallback, min, max);
        if (value != Math.rint(value)) throw new IllegalArgumentException("Expected integer: " + name + "." + key);
        return (int) value;
    }
}
