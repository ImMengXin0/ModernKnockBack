package cn.mx.modernkb.config;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

public record UtilitiesRules(boolean potionThrowing, boolean instantFire, int fireTicks, boolean freeBrewing,
                             boolean restrictCrafting, Set<Material> deniedRecipes, boolean disableChorusFruit,
                             boolean limitChorusTeleport, double chorusDistance, boolean changeChorusFood,
                             int chorusNutrition, double chorusSaturation) {
    public UtilitiesRules { deniedRecipes = Set.copyOf(deniedRecipes); }
    public static UtilitiesRules defaults() {
        return new UtilitiesRules(false, false, 120, false, false, Set.of(Material.SHIELD),
                false, false, 8, false, 4, 2.4);
    }

    static UtilitiesRules read(ConfigurationSection root) {
        var c = RuleSection.read(root, "utilities", "potion-throwing", "instant-fire", "fire-ticks",
                "free-brewing", "restrict-crafting", "denied-recipes", "disable-chorus-fruit",
                "limit-chorus-teleport", "chorus-distance", "change-chorus-food", "chorus-nutrition",
                "chorus-saturation");
        if (c == null) return defaults();
        var denied = EnumSet.noneOf(Material.class);
        Object value = c.yaml().get("denied-recipes");
        if (value == null) denied.add(Material.SHIELD);
        else if (value instanceof List<?> list) {
            for (Object entry : list) {
                Material material = entry instanceof String name ? Material.getMaterial(name.trim().toUpperCase(Locale.ROOT)) : null;
                if (material == null || material.name().startsWith("LEGACY_") || material == Material.AIR)
                    throw new IllegalArgumentException("Invalid utilities.denied-recipes entry: " + entry);
                denied.add(material);
            }
        } else throw new IllegalArgumentException("Expected a list: utilities.denied-recipes");
        return new UtilitiesRules(c.flag("potion-throwing"), c.flag("instant-fire"), c.integer("fire-ticks", 120, 1, 12000),
                c.flag("free-brewing"), c.flag("restrict-crafting"), denied, c.flag("disable-chorus-fruit"),
                c.flag("limit-chorus-teleport"), c.number("chorus-distance", 8, 1, 8), c.flag("change-chorus-food"),
                c.integer("chorus-nutrition", 4, 0, 20), c.number("chorus-saturation", 2.4, 0, 20));
    }
}
