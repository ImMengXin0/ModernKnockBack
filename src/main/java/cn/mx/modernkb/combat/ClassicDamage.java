package cn.mx.modernkb.combat;

import cn.mx.modernkb.config.*;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;

/** Native attacks only: a delayed ability calling damage(amount, attacker) is not a second sword swing. */
@SuppressWarnings({"deprecation", "removal"})
public final class ClassicDamage implements Listener {
    private record Swing(UUID target, int tick, Settings settings) {}
    private record Wear(int tick, Settings settings, EntityDamageEvent hit) {}
    private final Map<UUID, Swing> swings = new ConcurrentHashMap<>();
    private final Map<UUID, Wear> wear = new ConcurrentHashMap<>();
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    public ClassicDamage(Supplier<Settings> settings, PlayerStore players) {
        this.settings = settings;
        this.players = players;
    }

    static double toolOffset(Material material) {
        return switch (material) {
            case WOODEN_SWORD, GOLDEN_SWORD, STONE_SWORD, COPPER_SWORD, IRON_SWORD, DIAMOND_SWORD, NETHERITE_SWORD,
                 WOODEN_PICKAXE, GOLDEN_PICKAXE, STONE_PICKAXE, COPPER_PICKAXE, IRON_PICKAXE, DIAMOND_PICKAXE,
                 NETHERITE_PICKAXE -> 1;
            case WOODEN_SHOVEL, GOLDEN_SHOVEL, STONE_SHOVEL, COPPER_SHOVEL, IRON_SHOVEL, DIAMOND_SHOVEL,
                 NETHERITE_SHOVEL -> -.5;
            case TRIDENT -> -1;
            default -> 0;
        };
    }

    private boolean active(Player player) {
        return CombatTracker.owns(player) && !players.get(player.getUniqueId()).excluded();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swing(PrePlayerAttackEntityEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !event.willAttack()) return;
        DamageRules rules = config.classic().damage();
        if (!rules.sharpness() && !rules.sprintCriticals()) return;
        Player player = event.getPlayer();
        if (!active(player) || !(event.getAttacked() instanceof LivingEntity victim) || !CombatTracker.owns(victim)) return;
        if (victim instanceof Player other && !active(other)) return;
        if (!config.modernItem(CombatItems.held(player)))
            swings.put(player.getUniqueId(), new Swing(victim.getUniqueId(), player.getTicksLived(), config));
    }

    static double sharpnessDelta(int level) {
        return level <= 0 ? 0 : level * 1.25 - (.5 + level * .5);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void melee(EntityDamageByEntityEvent event) {
        if (event.getCause() != DamageCause.ENTITY_ATTACK || !(event.getDamager() instanceof Player player)) return;
        Swing swing = swings.remove(player.getUniqueId());
        if (swing == null || swing.settings != settings.get() || swing.tick != player.getTicksLived()
                || !swing.target.equals(event.getEntity().getUniqueId()) || !active(player)
                || event.getDamage() <= 0 || event.getDamageSource().getDirectEntity() != player) return;
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (swing.settings.modernItem(hand.getType().name())) return;
        var rules = swing.settings.classic().damage();
        double bonus = rules.sharpness() ? sharpnessDelta(hand.getEnchantmentLevel(Enchantment.SHARPNESS)) : 0;
        if (rules.sprintCriticals() && !event.isCritical() && player.isSprinting() && player.getFallDistance() > 0
                && !player.isOnGround() && !player.isClimbing() && !player.isInWater() && !player.isInsideVehicle()
                && !player.isFlying() && !player.isGliding() && !player.hasPotionEffect(PotionEffectType.BLINDNESS)) {
            var damage = player.getAttribute(Attribute.ATTACK_DAMAGE);
            if (damage != null) bonus += .5 * Math.min(damage.getValue(), event.getDamage());
        }
        if (bonus != 0) event.setDamage(event.getDamage() + bonus);
    }

    static double armourFraction(double points) { return Math.clamp(points, 0, 20) / 25; }
    static int protectionPoints(int level, double weight) {
        return level < 1 ? 0 : (int) Math.floor((6.0 + (double) level * level) * weight / 3);
    }
    static int protection(Player player, DamageCause cause, boolean random) {
        int score = 0;
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item == null || item.getType().isAir()) continue;
            score += protectionPoints(item.getEnchantmentLevel(Enchantment.PROTECTION), .75);
            if (cause == DamageCause.PROJECTILE)
                score += protectionPoints(item.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION), 1.5);
            if (cause == DamageCause.BLOCK_EXPLOSION || cause == DamageCause.ENTITY_EXPLOSION)
                score += protectionPoints(item.getEnchantmentLevel(Enchantment.BLAST_PROTECTION), 1.5);
        }
        int cap = Math.min(25, score);
        return random ? (cap + 1) / 2 + ThreadLocalRandom.current().nextInt(cap / 2 + 1) : cap;
    }
    private static boolean physical(DamageCause cause) {
        return switch (cause) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK, PROJECTILE, BLOCK_EXPLOSION, ENTITY_EXPLOSION -> true;
            default -> false;
        };
    }
    private boolean eligible(EntityDamageEvent event, Player player, Settings config) {
        if (!config.classicEnabled() || !physical(event.getCause()) || !active(player)) return false;
        if (event.getDamageSource().getCausingEntity() instanceof Player source) {
            if (!active(source)) return false;
            if (event.getCause() == DamageCause.ENTITY_ATTACK && config.modernItem(CombatItems.held(source))) return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void armour(EntityDamageEvent event) {
        Settings config = settings.get();
        if (!config.classic().damage().armour() || !(event.getEntity() instanceof Player player)
                || !eligible(event, player, config) || !event.isApplicable(DamageModifier.ARMOR)) return;
        var armour = player.getAttribute(Attribute.ARMOR);
        if (armour == null || event.getDamage(DamageModifier.ARMOR) >= 0) return;
        double raw = event.getDamage();
        for (DamageModifier stage : DamageModifier.values()) {
            if (stage == DamageModifier.ARMOR) break;
            if (stage != DamageModifier.BASE && event.isApplicable(stage)) raw += event.getDamage(stage);
        }
        if (raw <= 0) return;
        double original = raw + event.getDamage(DamageModifier.ARMOR);
        double loss = raw * armourFraction(armour.getValue());
        event.setDamage(DamageModifier.ARMOR, -loss);
        double remaining = raw - loss;
        if (event.isApplicable(DamageModifier.RESISTANCE) && original > 0) {
            double resisted = Math.clamp(-event.getDamage(DamageModifier.RESISTANCE) / original, 0, 1) * remaining;
            event.setDamage(DamageModifier.RESISTANCE, -resisted);
            remaining -= resisted;
        }
        if (event.isApplicable(DamageModifier.MAGIC)) {
            int epf = protection(player, event.getCause(), config.classic().damage().randomProtection());
            double reduced = remaining * armourFraction(epf);
            event.setDamage(DamageModifier.MAGIC, -reduced);
            remaining -= reduced;
        }
        if (event.isApplicable(DamageModifier.ABSORPTION))
            event.setDamage(DamageModifier.ABSORPTION, -Math.min(remaining, player.getAbsorptionAmount()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void accepted(EntityDamageEvent event) {
        Settings config = settings.get();
        if (!config.classic().damage().durability() || !(event.getEntity() instanceof Player player)
                || !eligible(event, player, config) || event.getDamage() <= 0
                || event.getCause() == DamageCause.BLOCK_EXPLOSION || event.getCause() == DamageCause.ENTITY_EXPLOSION) return;
        wear.put(player.getUniqueId(), new Wear(player.getTicksLived(), config, event));
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void durability(PlayerItemDamageEvent event) {
        Player player = event.getPlayer();
        Wear stamp = wear.get(player.getUniqueId());
        if (stamp == null || stamp.settings != settings.get() || stamp.hit.isCancelled()
                || stamp.tick != player.getTicksLived() || event.getDamage() <= 0) return;
        ItemStack item = event.getItem();
        if (item.getType() == Material.ELYTRA || !Arrays.asList(player.getInventory().getArmorContents()).contains(item)) return;
        int saved = Math.max(0, event.getOriginalDamage() - event.getDamage());
        event.setDamage(Math.max(0, stamp.settings.classic().damage().wearPerHit() - saved));
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        swings.remove(id);
        wear.remove(id);
    }
}
