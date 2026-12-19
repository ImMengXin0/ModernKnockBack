package cn.mx.modernkb.combat;

import cn.mx.modernkb.config.PlayerStore;
import cn.mx.modernkb.config.Settings;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import java.util.List;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Change the event's copy only. Never replace a player's hand or dispense a second set of effects. */
public final class ClassicConsumables implements Listener {
    private final Supplier<Settings> settings;
    private final PlayerStore players;

    public ClassicConsumables(Supplier<Settings> settings, PlayerStore players) {
        this.settings = settings;
        this.players = players;
    }

    private boolean eligible(Player player) {
        return CombatTracker.owns(player) && !players.get(player.getUniqueId()).excluded();
    }

    // Seconds, not rounded multiples of the modern duration. Instant, mixed and unknown types pass through.
    static int seconds(String type, boolean splash) {
        return switch (type) {
            case "regeneration", "poison" -> splash ? 33 : 45;
            case "strong_regeneration", "strong_poison" -> splash ? 16 : 22;
            case "long_regeneration", "long_poison" -> splash ? 90 : 120;
            case "swiftness", "fire_resistance", "strength", "leaping", "water_breathing", "invisibility" -> splash ? 135 : 180;
            case "strong_swiftness", "strong_strength", "strong_leaping", "slowness" -> splash ? 67 : 90;
            case "long_swiftness", "long_fire_resistance", "long_strength", "long_leaping",
                    "long_water_breathing", "long_invisibility" -> splash ? 360 : 480;
            case "long_slowness" -> splash ? 180 : 240;
            case "night_vision" -> 180;
            case "long_night_vision" -> 480;
            case "weakness" -> 90;
            case "long_weakness" -> 240;
            default -> 0;
        };
    }

    private static float scale(ItemStack item, boolean splash) {
        var contents = item.getData(DataComponentTypes.POTION_CONTENTS);
        if (contents == null || contents.potion() == null || !contents.customEffects().isEmpty()
                || item.isDataOverridden(DataComponentTypes.POTION_DURATION_SCALE)) return 1;
        var type = contents.potion();
        int seconds = seconds(type.getKey().getKey(), splash);
        if (seconds == 0) return 1;
        var effects = type.getPotionEffects();
        if (effects.size() != 1 || effects.getFirst().getDuration() <= 0) return 1;
        return seconds * 20f / effects.getFirst().getDuration();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void consume(PlayerItemConsumeEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !eligible(event.getPlayer())) return;
        ItemStack item = event.getItem();
        Material material = item.getType();
        if (config.modernItem(material.name())) return;
        if (material == Material.POTION && config.classic().legacyPotionEffects()) {
            float factor = scale(item, false);
            if (factor == 1) return;
            item.setData(DataComponentTypes.POTION_DURATION_SCALE, factor);
        } else if ((material == Material.GOLDEN_APPLE || material == Material.ENCHANTED_GOLDEN_APPLE)
                && config.classic().legacyGoldenApples()) {
            if (item.isDataOverridden(DataComponentTypes.CONSUMABLE)) return;
            var food = item.getData(DataComponentTypes.CONSUMABLE);
            if (food == null) return;
            var effects = apples(material == Material.ENCHANTED_GOLDEN_APPLE);
            item.setData(DataComponentTypes.CONSUMABLE, food.toBuilder()
                    .effects(List.of(ConsumeEffect.applyStatusEffects(effects, 1f))).build());
        } else return;
        // Paper may retain the altered consumable when more than one item remains.
        boolean creative = event.getPlayer().getGameMode() == GameMode.CREATIVE;
        if (event.getReplacement() == null && (creative || item.getAmount() > 1))
            event.setReplacement(event.getItem().asQuantity(creative ? item.getAmount() : item.getAmount() - 1));
        event.setItem(item);
    }

    static List<PotionEffect> apples(boolean enchanted) {
        var absorption = new PotionEffect(PotionEffectType.ABSORPTION, 2400, 0, false);
        if (!enchanted) return List.of(new PotionEffect(PotionEffectType.REGENERATION, 100, 1, false), absorption);
        return List.of(new PotionEffect(PotionEffectType.REGENERATION, 600, 4, false), absorption,
                new PotionEffect(PotionEffectType.RESISTANCE, 6000, 0, false),
                new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 6000, 0, false));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void splash(PotionSplashEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !config.classic().legacyPotionEffects()
                || config.modernItem("SPLASH_POTION")) return;
        ItemStack item = event.getPotion().getItem();
        if (item.getType() != Material.SPLASH_POTION) return;
        float factor = scale(item, true);
        if (factor == 1) return;
        // Keep vanilla distance falloff and any reduction already imposed by a region/team plugin.
        for (var target : event.getAffectedEntities()) {
            if (target instanceof Player player && eligible(player))
                event.setIntensity(player, Math.min(1, event.getIntensity(player) * factor));
        }
    }
}
