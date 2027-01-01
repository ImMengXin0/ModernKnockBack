package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.config.*;
import cn.mx.modernkb.compat.RodVelocity;
import cn.mx.modernkb.compat.LeafVelocityDispatch;
import cn.mx.modernkb.compat.MovementEfficiencySync;
import cn.mx.modernkb.rod.ClassicRodContact;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/** Owns classic timing and per-hit deduplication, never queues an attack or a velocity. */
public final class ClassicCombat implements Listener {
    private static final double ATTACK_SPEED_BONUS = 1024;
    private static final class Hit {
        final Settings settings;
        final int tick;
        final EntityDamageByEntityEvent damage;
        final ClassicKnockbackMath.Attack attack;
        boolean applied;
        Hit(Settings settings, int tick, EntityDamageByEntityEvent damage, ClassicKnockbackMath.Attack attack) {
            this.settings = settings; this.tick = tick; this.damage = damage; this.attack = attack;
        }
    }
    private record Ground(double y, boolean limited) {}
    private record DensityAttempt(Settings settings, boolean blockedByClassic) {}
    // Read and written only by the victim's region. A swing can authorize exactly one damage event.
    private static final class SwordWindow {
        final UUID angler;
        final int immunity;
        int age = -1;
        EntityDamageByEntityEvent claimed;
        SwordWindow(UUID angler, int immunity) { this.angler = angler; this.immunity = immunity; }
    }
    private record ContactStamp(Settings settings, int tick, EntityDamageByEntityEvent damage,
                                EntityKnockbackEvent knockback, SwordWindow sword) {
        ContactStamp(Settings settings, int tick, EntityDamageByEntityEvent damage, EntityKnockbackEvent knockback) {
            this(settings, tick, damage, knockback, null);
        }
    }
    private record Pending(Settings settings, int tick, EntityDamageByEntityEvent damage,
                           EntityKnockbackEvent knockback, boolean rod, boolean leafFlush, Object generation) {}
    private record VelocityGuard(Pending token, Vector velocity, boolean leafFlushFollows) {}
    private static final class ContactScope {
        final Settings settings;
        final Projectile direct;
        final HitType type;
        final LivingEntity victim;
        final ClassicKnockbackMath.Attack attack;
        EntityDamageByEntityEvent damage;
        EntityKnockbackEvent knockback, requested;
        boolean damaging = true;
        boolean applied;
        int immunityWindow = -1;
        ContactScope(Settings settings, Projectile direct, LivingEntity victim, ClassicKnockbackMath.Attack attack) {
            this.settings = settings; this.direct = direct; this.type = direct instanceof FishHook ? HitType.FISHING_ROD : HitType.EGG_SNOWBALL; this.victim = victim; this.attack = attack;
        }
    }
    private record Prepared(Settings settings, HitContext context, Calculation calculation) {}
    public record Calculation(Vector impulse, Runnable commit) {}
    // Explicit callbacks can be initialized at enable, without scheduling a fake hit or
    // linking new capturing-lambda call sites inside the first real combat event.
    private final class HitCommit implements Runnable {
        private final boolean scopedContact;
        private final ContactScope rod;
        private final UUID id;
        private final Hit accepted;
        private final Settings config;
        private final int now;
        private final ClassicKnockbackMath.Attack attack;
        private final LivingEntity victim;
        HitCommit(boolean scopedContact, ContactScope rod, UUID id, Hit accepted, Settings config,
                  int now, ClassicKnockbackMath.Attack attack, LivingEntity victim) {
            this.scopedContact = scopedContact; this.rod = rod; this.id = id; this.accepted = accepted;
            this.config = config; this.now = now; this.attack = attack; this.victim = victim;
        }
        @Override public void run() {
            if (scopedContact) {
                rod.applied = true;
                Hit damageHit = hits.get(id);
                if (damageHit != null && damageHit.damage == rod.damage) damageHit.applied = true;
            } else {
                if (accepted != null) accepted.applied = true;
                else {
                    Hit synthetic = new Hit(config, now, null, attack); synthetic.applied = true; hits.put(id, synthetic);
                    var cleanup = new RemoveEntryTask<>(hits, id, synthetic);
                    victim.getScheduler().runDelayed(plugin, cleanup, cleanup, config.classic().hitIntervalTicks() + 1L);
                }
            }
            applied.increment();
        }
    }
    private final class PendingExpiry implements Consumer<ScheduledTask>, Runnable, BiFunction<UUID, Pending, Pending> {
        private final UUID id;
        private final Pending expected;
        PendingExpiry(UUID id, Pending expected) { this.id = id; this.expected = expected; }
        @Override public void accept(ScheduledTask ignored) { run(); }
        @Override public void run() { pending.computeIfPresent(id, this); }
        @Override public Pending apply(UUID ignored, Pending current) {
            // Leaf's follow-up shares a generation. A newer hit must never be removed.
            return current.generation == expected.generation ? null : current;
        }
    }
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final CombatTracker tracker;
    private final RodVelocity rodVelocity;
    private final NamespacedKey speedKey, axeKey, savedImmunityKey, appliedImmunityKey;
    private final boolean ownsEffects;
    private final Set<UUID> adjustedRegen = ConcurrentHashMap.newKeySet();
    private final Map<UUID, LivingEntity> managed = new ConcurrentHashMap<>();
    private final Map<UUID, Hit> hits = new ConcurrentHashMap<>();
    private final Map<UUID, Ground> grounds = new ConcurrentHashMap<>();
    private final ClassicProjectileDelivery rangedDelivery = new ClassicProjectileDelivery();
    private final ClassicTerrain terrain;
    private final ClassicJumpTracker jumps = new ClassicJumpTracker();
    private final ClassicClickDensity clickDensity = new ClassicClickDensity();
    private final Map<PrePlayerAttackEntityEvent, DensityAttempt> densityAttempts = new ConcurrentHashMap<>();
    private final Map<UUID, ContactStamp> contactHits = new ConcurrentHashMap<>();
    private final Map<UUID, ContactScope> activeContacts = new ConcurrentHashMap<>();
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<PlayerVelocityEvent, VelocityGuard> velocityEvents = new ConcurrentHashMap<>();
    private final Map<EntityKnockbackEvent, Prepared> prepared = new ConcurrentHashMap<>();
    private final Map<EntityKnockbackEvent, ContactScope> nativeThrows = new ConcurrentHashMap<>();
    private final ThreadLocal<ContactScope> contactScope = new ThreadLocal<>();
    private final LongAdder preventedHits = new LongAdder(), preventedComponents = new LongAdder(), applied = new LongAdder();

    public ClassicCombat(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker) {
        this(plugin, settings, players, tracker, RodVelocity.deferred());
    }
    public ClassicCombat(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker, RodVelocity rodVelocity) {
        this(plugin, settings, players, tracker, rodVelocity, true);
    }
    public boolean ownsEffects() { return ownsEffects; }
    public ClassicCombat(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker,
                         RodVelocity rodVelocity, boolean ownsEffects) {
        this(plugin, settings, players, tracker, rodVelocity, ownsEffects, player -> {});
    }
    public ClassicCombat(Plugin plugin, Supplier<Settings> settings, PlayerStore players, CombatTracker tracker,
                         RodVelocity rodVelocity, boolean ownsEffects, MovementEfficiencySync efficiencySync) {
        this.ownsEffects = ownsEffects;
        this.plugin = plugin; this.settings = settings; this.players = players; this.tracker = tracker;
        this.rodVelocity = rodVelocity;
        this.terrain = new ClassicTerrain(plugin, efficiencySync);
        speedKey = new NamespacedKey("modernknockback", "classic_attack_speed");
        axeKey = new NamespacedKey("modernknockback", "classic_axe_damage");
        savedImmunityKey = new NamespacedKey("modernknockback", "classic_previous_immunity");
        appliedImmunityKey = new NamespacedKey("modernknockback", "classic_applied_immunity");
    }
    private boolean eligible(LivingEntity entity, Settings config) {
        if (!CombatTracker.owns(entity) || players.get(entity.getUniqueId()).excluded()) return false;
        var kind = tracker.kind(entity);
        return config.affectOthers() || kind == CombatantKind.PLAYER || kind == CombatantKind.BOT;
    }
    /** Entity-region only. A transient modifier avoids overwriting item or other plugin base values. */
    public void reconcile(LivingEntity entity) {
        reconcile(entity, false);
    }
    private void reconcile(LivingEntity entity, boolean modernHit) {
        if (!CombatTracker.owns(entity)) return;
        Settings config = settings.get();
        if (!config.classicEnabled() || !eligible(entity, config)) { restore(entity); return; }
        managed.put(entity.getUniqueId(), entity);
        var data = entity.getPersistentDataContainer();
        if (entity instanceof Player player) {
            reconcileRegen(player, ownsEffects && config.classic().legacyNaturalRegen());
            reconcileWeapon(player, player.getInventory() == null ? null : player.getInventory().getItemInMainHand(), config);
        }
        if (!data.has(savedImmunityKey, PersistentDataType.INTEGER))
            data.set(savedImmunityKey, PersistentDataType.INTEGER, entity.getMaximumNoDamageTicks());
        setImmunity(entity, modernHit ? data.get(savedImmunityKey, PersistentDataType.INTEGER)
                : config.classic().hitIntervalTicks() * 2, modernHit);
    }
    // Keep vanilla food ticks, hunger requirements and the naturalRegeneration gamerule.
    // Only own the vanilla 10/80 rates. Do not reset another plugin's custom rate on exit.
    private void reconcileRegen(Player player, boolean enabled) {
        UUID id = player.getUniqueId();
        if (!enabled || player.getUnsaturatedRegenRate() != 80) {
            if (adjustedRegen.remove(id) && player.getSaturatedRegenRate() == 80) player.setSaturatedRegenRate(10);
        } else if (player.getSaturatedRegenRate() == 10) {
            player.setSaturatedRegenRate(80);
            adjustedRegen.add(id);
        } else if (player.getSaturatedRegenRate() != 80) adjustedRegen.remove(id);
    }
    private boolean legacyRegen(Player player) {
        Settings config = settings.get();
        return config.classicEnabled() && config.classic().legacyNaturalRegen()
                && adjustedRegen.contains(player.getUniqueId()) && !players.get(player.getUniqueId()).excluded()
                && player.getSaturatedRegenRate() == 80 && player.getUnsaturatedRegenRate() == 80;
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void naturalHealing(EntityRegainHealthEvent event) {
        if (event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED
                && event.getEntity() instanceof Player player && legacyRegen(player)) event.setAmount(1);
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void naturalExhaustion(EntityExhaustionEvent event) {
        if (event.getExhaustionReason() == EntityExhaustionEvent.ExhaustionReason.REGEN
                && event.getEntity() instanceof Player player && legacyRegen(player)) event.setExhaustion(3);
    }
    private void reconcileWeapon(Player player, org.bukkit.inventory.ItemStack item, Settings config) {
        boolean classic = config.classicEnabled() && eligible(player, config);
        boolean modern = classic && item != null && config.modernItem(item.getType().name());
        var rules = config.classic();
        boolean tools = ownsEffects && rules.damage().tools();
        reconcileTool(player, classic && !modern ? item : null, rules.legacyAxeDamage(), tools);
        if (ownsEffects) ClassicPotionDamage.reconcile(player, classic && !modern && config.classic().legacyPotionDamage());
        var speed = player.getAttribute(Attribute.ATTACK_SPEED);
        if (speed == null) return;
        if (!classic || modern) {
            if (speed.getModifier(speedKey) != null) speed.removeModifier(speedKey);
            clickDensity.clear(player.getUniqueId());
        } else if (speed.getModifier(speedKey) == null)
            speed.addTransientModifier(new AttributeModifier(speedKey, ATTACK_SPEED_BONUS, AttributeModifier.Operation.ADD_NUMBER));
    }
    private void setImmunity(LivingEntity entity, int duration, boolean modernHit) {
        var data = entity.getPersistentDataContainer();
        int oldDuration = entity.getMaximumNoDamageTicks();
        Integer applied = data.get(appliedImmunityKey, PersistentDataType.INTEGER);
        boolean modernTransition = modernHit || applied != null && applied == oldDuration
                && applied.equals(data.get(savedImmunityKey, PersistentDataType.INTEGER));
        data.set(appliedImmunityKey, PersistentDataType.INTEGER, duration);
        if (oldDuration != duration) {
            entity.setMaximumNoDamageTicks(duration);
            int remaining = entity.getNoDamageTicks();
            // Preserve elapsed time across hybrid weapon rules, rather than restarting a window
            // or turning a fresh short Classic window into an already-expired Modern window.
            // Leave zero/expired windows and longer spawn/plugin protections alone.
            if (modernTransition && remaining > 0 && remaining <= oldDuration) {
                int adjusted = Math.max(0, duration - (oldDuration - remaining));
                if (adjusted != remaining) entity.setNoDamageTicks(adjusted);
            } else if (remaining <= oldDuration && remaining > duration) entity.setNoDamageTicks(duration);
        }
    }
    private boolean modernWeapon(Entity source, Settings config) {
        return source instanceof LivingEntity living && CombatTracker.owns(living) && config.modernItem(CombatItems.held(living));
    }
    private boolean modernDamage(EntityDamageByEntityEvent event, Settings config) {
        Entity source = event.getDamageSource().getDirectEntity();
        return meleeDamage(event) && modernWeapon(source == null ? event.getDamager() : source, config);
    }
    private void reconcileEquipment(Player player, org.bukkit.inventory.ItemStack item) {
        if (!CombatTracker.owns(player)) return;
        reconcileWeapon(player, item, settings.get());
    }
    /** Change the base attribute before vanilla computes criticals, enchantments and armor. */
    private void reconcileTool(Player player, org.bukkit.inventory.ItemStack item, boolean axes, boolean tools) {
        var damage = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (damage == null) return;
        double adjustment = 0;
        if (item != null) {
            if (axes) adjustment = switch (item.getType()) {
                case WOODEN_AXE, GOLDEN_AXE, IRON_AXE -> -3;
                case STONE_AXE -> -4;
                case DIAMOND_AXE -> -2;
                default -> 0; // Copper/netherite did not exist in 1.8.
            };
            if (tools && adjustment == 0) adjustment = ClassicDamage.toolOffset(item.getType());
            if (adjustment != 0) {
                var meta = item.getItemMeta();
                // Explicit custom weapon attributes belong to their supplying plugin.
                if (meta != null && meta.getAttributeModifiers(Attribute.ATTACK_DAMAGE) != null) adjustment = 0;
            }
        }
        var previous = damage.getModifier(axeKey);
        if (previous != null && previous.getAmount() == adjustment) return;
        if (previous != null) damage.removeModifier(axeKey);
        if (adjustment != 0) damage.addTransientModifier(
                new AttributeModifier(axeKey, adjustment, AttributeModifier.Operation.ADD_NUMBER));
    }

    private void refreshEquipment(Player player) {
        player.getScheduler().run(plugin, task -> reconcile(player), null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void potionChanged(org.bukkit.event.entity.EntityPotionEffectEvent event) {
        if (!ownsEffects || !(event.getEntity() instanceof Player player) || !CombatTracker.owns(player)) return;
        var type = event.getModifiedType();
        if (type != org.bukkit.potion.PotionEffectType.STRENGTH && type != org.bukkit.potion.PotionEffectType.WEAKNESS) return;
        // The event fires before vanilla changes its modifiers. Clear now, then read the final attribute.
        ClassicPotionDamage.reconcile(player, false);
        if (settings.get().classicEnabled()) refreshEquipment(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void held(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (!CombatTracker.owns(player)) return;
        // The selected slot has not changed yet. Reconcile the destination synchronously,
        // before the next jab/lunge can sample the previous weapon's attack speed.
        reconcileEquipment(player, player.getInventory().getItem(event.getNewSlot()));
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent event) {
        if (!CombatTracker.owns(event.getPlayer())) return;
        reconcileEquipment(event.getPlayer(), event.getMainHandItem());
        refreshEquipment(event.getPlayer());
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void equipment(EntityEquipmentChangedEvent event) {
        if (event.getEntity() instanceof Player player
                && CombatTracker.owns(player)
                && event.getEquipmentChanges().containsKey(org.bukkit.inventory.EquipmentSlot.HAND))
            reconcileEquipment(player, player.getInventory().getItemInMainHand());
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void slotChanged(PlayerInventorySlotChangeEvent event) {
        // Read the actual hand, not a raw container slot. This also covers shop/plugin replacements.
        Player player = event.getPlayer();
        if (!CombatTracker.owns(player)) return;
        reconcileEquipment(player, player.getInventory().getItemInMainHand());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) { refreshEquipment(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void inventory(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) refreshEquipment(player);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) refreshEquipment(player);
    }
    private void restore(LivingEntity entity) {
        jumps.clear(entity.getUniqueId());
        clickDensity.clear(entity.getUniqueId());
        if (entity instanceof Player player) {
            terrain.clear(player);
            reconcileTool(player, null, false, false);
            reconcileRegen(player, false);
            if (ownsEffects) ClassicPotionDamage.reconcile(player, false);
            var speed = entity.getAttribute(Attribute.ATTACK_SPEED);
            if (speed != null && speed.getModifier(speedKey) != null) speed.removeModifier(speedKey);
        }
        var data = entity.getPersistentDataContainer();
        Integer previous = data.get(savedImmunityKey, PersistentDataType.INTEGER);
        Integer ours = data.get(appliedImmunityKey, PersistentDataType.INTEGER);
        if (previous != null && ours != null && entity.getMaximumNoDamageTicks() == ours) {
            entity.setMaximumNoDamageTicks(previous);
            int remaining = entity.getNoDamageTicks();
            if (remaining <= ours && remaining > previous) entity.setNoDamageTicks(previous);
        }
        data.remove(savedImmunityKey); data.remove(appliedImmunityKey);
        managed.remove(entity.getUniqueId(), entity);
    }
    public void refreshAll() {
        clickDensity.clear(); densityAttempts.clear();
        hits.clear(); pending.clear(); velocityEvents.clear(); prepared.clear(); nativeThrows.clear(); rangedDelivery.clear(); grounds.clear(); jumps.clear(); contactHits.clear();
        Set<LivingEntity> entities = new HashSet<>(managed.values());
        entities.addAll(Bukkit.getOnlinePlayers());
        for (LivingEntity entity : entities) {
            if (entity instanceof Player player && CombatTracker.owns(player)) terrain.clear(player);
            entity.getScheduler().run(plugin, task -> reconcile(entity), null);
        }
    }
    public static boolean within(int previous, int now, int interval) { return Integer.toUnsignedLong(now - previous) < interval; }
    private boolean blocked(LivingEntity victim, Settings config) {
        Hit hit = hits.get(victim.getUniqueId());
        return hit != null && hit.settings == config
                && within(hit.tick, victim.getTicksLived(), config.classic().hitIntervalTicks())
                // A fully absorbed sword starts a new interval only if its native KB was accepted.
                && (hit.damage == null || !hit.damage.isCancelled() && (hit.applied || hit.damage.getFinalDamage() > 0));
    }
    private boolean blockedByRod(LivingEntity victim, Settings config) {
        if (activeContacts.containsKey(victim.getUniqueId())) return true;
        ContactStamp hit = contactHits.get(victim.getUniqueId());
        // The stamp is installed immediately after the rod damage event succeeds and before
        // knockback is dispatched. This closes the same-tick rod->left-click race. A cancelled
        // knockback removes the stamp in rodImpactResult, so it cannot leave a false lock.
        return hit != null && hit.settings == config && !hit.damage.isCancelled()
                && (hit.knockback == null || !hit.knockback.isCancelled())
                && within(hit.tick, victim.getTicksLived(), config.classic().effectiveRodMeleeTicks());
    }
    // Only the angler may shorten a timer we set ourselves, while it still counts down as expected.
    private boolean canAdvanceSword(Player attacker, LivingEntity victim, Settings config, ContactStamp hit) {
        if (hit == null || hit.settings != config || hit.sword == null || !hit.sword.angler.equals(attacker.getUniqueId())) return false;
        int age = victim.getTicksLived() - hit.tick;
        if (age < config.classic().effectiveRodSwordTicks() || age >= config.classic().effectiveRodMeleeTicks()
                || age == hit.sword.age || hit.damage.isCancelled() || hit.knockback.isCancelled()
                || victim.getLastDamageCause() != hit.damage || victim.getLastDamage() != 0
                || activeContacts.containsKey(victim.getUniqueId()) || victim.getMaximumNoDamageTicks() != hit.sword.immunity
                || victim.getNoDamageTicks() != hit.sword.immunity - age) return false;
        String item = CombatItems.held(attacker);
        return item.endsWith("_SWORD") && !config.modernItem(item);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void acceptSword(PrePlayerAttackEntityEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !event.willAttack() || event.isCancelled()
                || !(event.getAttacked() instanceof LivingEntity victim) || !CombatTracker.owns(victim)) return;
        ContactStamp hit = contactHits.get(victim.getUniqueId());
        Player attacker = event.getPlayer();
        if (hit == null || hit.sword == null || !CombatTracker.owns(attacker) || !canAdvanceSword(attacker, victim, config, hit)
                || !eligible(victim, config) || players.get(attacker.getUniqueId()).excluded() || blocked(victim, config)) return;
        hit.sword.age = victim.getTicksLived() - hit.tick;
        hit.sword.claimed = null;
        victim.setNoDamageTicks(hit.sword.immunity / 2);
    }
    private SwordWindow pendingSword(LivingEntity victim, EntityDamageByEntityEvent damage) {
        ContactStamp hit = contactHits.get(victim.getUniqueId());
        if (hit == null || hit.sword == null || hit.settings != settings.get() || hit.sword.age < 0
                || hit.sword.age != victim.getTicksLived() - hit.tick || hit.sword.claimed != null
                || damage.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(damage.getDamager() instanceof Player player) || !CombatTracker.owns(player)
                || !hit.sword.angler.equals(player.getUniqueId()) || damage.getDamageSource().getDirectEntity() != player
                || !CombatItems.held(player).endsWith("_SWORD")) return null;
        return hit.sword;
    }
    private boolean claimSword(LivingEntity victim, EntityDamageByEntityEvent damage) {
        SwordWindow sword = pendingSword(victim, damage);
        if (sword == null) return false;
        sword.claimed = damage;
        return true;
    }
    // A protection plugin can still veto the damage after the pre-attack event. Restore only our timer.
    private void cancelSword(LivingEntity victim, EntityDamageByEntityEvent event) {
        ContactStamp hit = contactHits.get(victim.getUniqueId());
        if (hit == null || hit.sword == null || hit.settings != settings.get() || hit.sword.age < 0
                || hit.sword.age != victim.getTicksLived() - hit.tick) return;
        SwordWindow sword = hit.sword;
        if (sword.claimed != event && !claimSword(victim, event)) return;
        if (victim.getLastDamageCause() == hit.damage && victim.getLastDamage() == 0
                && victim.getMaximumNoDamageTicks() == sword.immunity && victim.getNoDamageTicks() == sword.immunity / 2)
            victim.setNoDamageTicks(sword.immunity - sword.age);
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void beforeAttack(PrePlayerAttackEntityEvent event) {
        reconcile(event.getPlayer());
        Settings config = settings.get();
        if (!config.classicEnabled() || !event.willAttack() || !(event.getAttacked() instanceof LivingEntity victim)
                || !eligible(victim, config) || players.get(event.getPlayer().getUniqueId()).excluded()) return;
        boolean modern = modernWeapon(event.getPlayer(), config);
        reconcile(victim, modern);
        if (modern) {
            // Rod-to-weapon protection still prevents a same-window rod + melee double hit.
            if (blockedByRod(victim, config)) { event.setCancelled(true); preventedHits.increment(); }
            return;
        }
        boolean blocked = blocked(victim, config) || blockedByRod(victim, config)
                && !canAdvanceSword(event.getPlayer(), victim, config, contactHits.get(victim.getUniqueId()));
        if (densityEligible(event.getPlayer(), config) && victim != event.getPlayer())
            densityAttempts.put(event, new DensityAttempt(config, blocked));
        if (blocked) { event.setCancelled(true); preventedHits.increment(); }
    }
    /** Count native attack attempts, including our hurt-window veto; external vetoes grant no sample. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void attackDensity(PrePlayerAttackEntityEvent event) {
        DensityAttempt attempt = densityAttempts.remove(event);
        if (attempt == null || attempt.settings != settings.get()
                || event.isCancelled() && !attempt.blockedByClassic) return;
        Player player = event.getPlayer();
        if (!densityEligible(player, attempt.settings) || !(event.getAttacked() instanceof LivingEntity victim)
                || !eligible(victim, attempt.settings)) return;
        clickDensity.record(player.getUniqueId(), player.getTicksLived(), attempt.settings);
    }
    private boolean densityEligible(Player player, Settings config) {
        if (!CombatTracker.owns(player)) return false;
        boolean allowed = config.classicEnabled() && !config.modernItem(CombatItems.held(player)) && config.classic().clickDensityEnabled()
                && !players.get(player.getUniqueId()).excluded() && tracker.kind(player) == CombatantKind.PLAYER
                && player.isValid() && !player.isDead() && !player.isFlying() && !player.isGliding()
                && !player.isInsideVehicle() && !player.isSwimming()
                && player.getGameMode() != org.bukkit.GameMode.CREATIVE && player.getGameMode() != org.bukkit.GameMode.SPECTATOR;
        if (!allowed) clickDensity.clear(player.getUniqueId());
        return allowed;
    }
    private boolean meleeDamage(EntityDamageByEntityEvent event) {
        return event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK;
    }
    private boolean combatDamage(EntityDamageByEntityEvent event) {
        return switch (event.getCause()) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK, PROJECTILE -> true;
            default -> false;
        };
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void guardDamage(EntityDamageByEntityEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !(event.getEntity() instanceof LivingEntity victim) || !eligible(victim, config) || !combatDamage(event)) return;
        boolean modern = modernDamage(event, config);
        reconcile(victim, modern);
        if (modern) {
            if (blockedByRod(victim, config)) { event.setCancelled(true); preventedHits.increment(); }
            return;
        }
        // Regularity is a five-tick enchantment follow-up, not another manual attack.
        // A scoped hit may pass only the normal hit window, never sweep or rod protection.
        boolean repeat = event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && tracker.isRegularityFollowUp(event.getDamager(), victim);
        if (config.classic().disableSweep() && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                || (!repeat && blocked(victim, config))
                || meleeDamage(event) && blockedByRod(victim, config) && (repeat || !claimSword(victim, event))) {
            event.setCancelled(true); preventedHits.increment();
        }
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void acceptedDamage(EntityDamageByEntityEvent event) {
        Settings config = settings.get();
        if (event.isCancelled()) {
            if (config.classicEnabled() && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                    && event.getEntity() instanceof LivingEntity victim && CombatTracker.owns(victim)) cancelSword(victim, event);
            return;
        }
        ContactScope rod = contactScope.get();
        if (rod != null && rod.damaging && event.getEntity() == rod.victim
                && event.getDamageSource().getDirectEntity() == rod.direct) {
            rod.damage = event;
            // Install the short rod->melee guard at MONITOR as soon as the damage event is
            // accepted. The final result still replaces this provisional stamp or removes it
            // if a later handler cancels the damage/KB.
            if (!event.isCancelled() && config == rod.settings)
                contactHits.put(rod.victim.getUniqueId(), new ContactStamp(config, rod.victim.getTicksLived(), event, null));
            return; // The rod pipeline checks final damage/KB before recording its follow-up window.
        }
        if (!config.classicEnabled() || !(event.getEntity() instanceof LivingEntity victim) || !eligible(victim, config)
                || !combatDamage(event)) return;
        if (event.getFinalDamage() <= 0) {
            // Absorption can leave a real sword strike with no health loss. Keep the exact
            // claimed event so calculate() can match its native KB during the rod window.
            ContactStamp contact = contactHits.get(victim.getUniqueId());
            if (contact == null || contact.settings != config || contact.sword == null || contact.sword.claimed != event
                    || contact.sword.age != victim.getTicksLived() - contact.tick) return;
        }
        Entity source = event.getDamageSource().getDirectEntity();
        if (source == null) source = event.getDamager();
        var sourceSnapshot = tracker.source(source, victim.getUniqueId());
        Hit value = new Hit(config, victim.getTicksLived(), event, snapshot(source, victim, sourceSnapshot.sprint(), 1));
        recordHit(victim, value);
    }
    private void recordHit(LivingEntity victim, Hit value) {
        hits.put(victim.getUniqueId(), value);
        // No final vector survives beyond this tick. Timing state is removed after the immunity window.
        var cleanup = new RemoveEntryTask<>(hits, victim.getUniqueId(), value);
        victim.getScheduler().runDelayed(plugin, cleanup, cleanup, value.settings.classic().hitIntervalTicks() + 1L);
    }
    private ClassicKnockbackMath.Attack snapshot(Entity source, LivingEntity victim, boolean sprint, double strength) {
        Vector direction = new Vector(), facing = new Vector(1, 0, 0);
        int enchantment = 0, punch = 0;
        if (CombatTracker.owns(source)) {
            if (source instanceof Projectile) direction = source.getVelocity();
            else direction = victim.getLocation().toVector().subtract(source.getLocation().toVector());
            Entity attacker = source;
            if (source instanceof Projectile projectile) attacker = projectile.getShooter() instanceof Entity e ? e : null;
            if (CombatTracker.owns(attacker) && attacker instanceof LivingEntity living) {
                double yaw = Math.toRadians(living.getLocation().getYaw());
                facing = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
                if (!(source instanceof Projectile) && living.getEquipment() != null)
                    enchantment = living.getEquipment().getItemInMainHand().getEnchantmentLevel(Enchantment.KNOCKBACK);
            }
            if (source instanceof AbstractArrow arrow && arrow.getWeapon() != null)
                punch = arrow.getWeapon().getEnchantmentLevel(Enchantment.PUNCH);
            // Resolve melee direction when the hit is accepted, before native knockback can
            // randomize a coincident XZ vector or a later listener changes position/yaw.
            if (source instanceof LivingEntity)
                direction = ClassicKnockbackMath.meleeDirection(direction, facing);
            else if (source instanceof FishHook)
                direction = ClassicKnockbackMath.horizontal(direction, facing);
        }
        return new ClassicKnockbackMath.Attack(direction, facing, sprint, enchantment, punch, strength);
    }
    boolean contactBlocked(LivingEntity victim, Settings config) {
        ContactStamp previous = contactHits.get(victim.getUniqueId());
        return blocked(victim, config) || victim.getNoDamageTicks() > victim.getMaximumNoDamageTicks() / 2 && victim.getLastDamage() >= 0
                || activeContacts.containsKey(victim.getUniqueId()) || previous != null && previous.settings == config
                && !previous.damage.isCancelled() && (previous.knockback == null || !previous.knockback.isCancelled())
                && within(previous.tick, victim.getTicksLived(), config.classic().effectiveRodHitTicks());
    }
    void claimNativeThrowable(EntityKnockbackEvent event, Projectile direct, Player victim, Settings config, EntityDamageByEntityEvent damage) {
        ContactScope contact = new ContactScope(config, direct, victim, snapshot(direct, victim, false, 1));
        contact.damaging = false; contact.damage = damage; contact.requested = event;
        nativeThrows.put(event, contact);
    }
    boolean isNativeThrowable(EntityKnockbackEvent event) { return nativeThrows.containsKey(event); }
    void finishNativeThrowable(Player victim, Settings config, EntityDamageByEntityEvent damage, EntityKnockbackEvent event) {
        ContactStamp stamp = contactHits.get(victim.getUniqueId());
        if (stamp == null || stamp.damage != damage || stamp.knockback != event || event.isCancelled() || damage.isCancelled()) return;
        int max = victim.getMaximumNoDamageTicks();
        // The core started the ordinary hurt window. Respect a third party's independent timer.
        if (victim.getNoDamageTicks() == max && victim.getLastDamage() == 0)
            victim.setNoDamageTicks(max / 2 + Math.min(config.classic().effectiveRodHitTicks(), max - max / 2));
    }
    private ContactScope contactFor(EntityKnockbackEvent event) {
        ContactScope nativeThrow = event == null ? null : nativeThrows.get(event);
        return nativeThrow != null ? nativeThrow : contactScope.get();
    }
    /** null means leave this type to modern impulse handling; cancelled means suppress a repeated native component. */
    public Calculation calculate(EntityKnockbackEvent event, HitContext context, KnockbackProfile profile, Settings config) {
        if (!config.classicEnabled() || config.modernAttack(context) || !(event.getEntity() instanceof LivingEntity victim)) return null;
        if (context.type() == HitType.SWEEP && config.classic().disableSweep()) { event.setCancelled(true); return null; }
        boolean supported = context.type().melee() || context.type() == HitType.ARROW || context.type() == HitType.CROSSBOW
                || context.type().classicContact() || context.type() == HitType.OTHER_PROJECTILE;
        if (!supported || event.getCause() == EntityKnockbackEvent.Cause.EXPLOSION || event.getCause() == EntityKnockbackEvent.Cause.SHIELD_BLOCK) return null;
        UUID id = victim.getUniqueId();
        int now = victim.getTicksLived();
        ContactScope rod = contactFor(event);
        boolean scopedContact = rod != null && rod.victim == victim && context.type() == rod.type;
        if (!scopedContact && context.type().melee() && blockedByRod(victim, config)) {
            Hit sword = hits.get(id);
            ContactStamp contact = contactHits.get(id);
            if (sword == null || sword.settings != config || sword.tick != now || sword.damage == null
                    || sword.damage.isCancelled() || victim.getLastDamageCause() != sword.damage
                    || contact == null || contact.sword == null || contact.sword.claimed != sword.damage
                    || !contact.sword.angler.equals(context.attacker())) {
                event.setCancelled(true); preventedComponents.increment(); return null;
            }
        }
        if (scopedContact && rod.applied) { event.setCancelled(true); preventedComponents.increment(); return null; }
        Hit hit = scopedContact ? null : hits.get(id);
        if (hit != null && hit.settings == config && hit.tick == now && hit.damage != null && hit.damage.isCancelled()) return null;
        if (hit != null && (hit.settings != config || hit.tick != now || hit.damage != null && victim.getLastDamageCause() != hit.damage)) hit = null;
        if (hit != null && hit.applied) { event.setCancelled(true); preventedComponents.increment(); return null; }
        Entity source = event instanceof EntityPushedByEntityAttackEvent attack ? attack.getPushedBy() : null;
        ClassicKnockbackMath.Attack attack = scopedContact ? rod.attack : hit != null ? hit.attack : snapshot(source, victim, context.sprinting(), 1);
        Vector before = victim.getVelocity();
        if (attack.direction().lengthSquared() < 1e-12)
            attack = new ClassicKnockbackMath.Attack(event.getKnockback().clone().add(before.clone().multiply(0.5)),
                    attack.facing(), attack.sprint(), attack.enchantment(), attack.punch(), attack.strength());
        double resistance = profile.classic().respectResistance() ? ClassicResistance.value(victim) : 0;
        boolean limited = context.type().melee() && profile.classic().yLimit() && heightLimited(victim, profile);
        boolean jumpReset = config.classic().jumpResetEnabled() && context.type().melee()
                && isJumpReset(victim, context, before, config.classic().jumpResetWindowTicks());
        double densityReduction = context.type().melee() && victim instanceof Player player && densityEligible(player, config)
                ? clickDensity.reduction(id, now, config) : 0;
        Vector impulse = ClassicKnockbackMath.impulse(before, context, profile, attack,
                resistance, limited, jumpReset, densityReduction);
        return new Calculation(impulse, new HitCommit(scopedContact, rod, id, hit, config, now, attack, victim));
    }
    private boolean isJumpReset(LivingEntity victim, HitContext context, Vector before, int window) {
        if (!(victim instanceof Player player) || !trackJump(player, settings.get())
                || context.grounded() || before.getY() <= 0.05) return false;
        return jumps.recent(player, window, settings.get());
    }
    public void prepare(EntityKnockbackEvent event, HitContext context, Settings config, Calculation calculation) {
        prepared.put(event, new Prepared(config, context, calculation));
        ContactScope rod = contactFor(event);
        if (rod != null && rod.victim == event.getEntity() && context.type() == rod.type) rod.knockback = event;
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void finishedKnockback(EntityKnockbackEvent event) {
        Prepared value = prepared.remove(event);
        ContactScope nativeThrow = nativeThrows.remove(event);
        if (value == null || event.isCancelled() || value.settings != settings.get()
                || !(event.getEntity() instanceof LivingEntity victim) || !CombatTracker.owns(victim)) return;
        value.calculation.commit().run();
        if (nativeThrow != null) {
            var stamp = new ContactStamp(value.settings, victim.getTicksLived(), nativeThrow.damage, event);
            contactHits.put(victim.getUniqueId(), stamp);
            expireContact(victim, stamp);
        }
        if (victim instanceof Player player && value.context.grounded())
            terrain.track(player, event, value.settings);
        applied(victim, value.settings, value.context, event, nativeThrow);
    }
    private void expireContact(LivingEntity victim, ContactStamp stamp) {
        var cleanup = new RemoveEntryTask<>(contactHits, victim.getUniqueId(), stamp);
        victim.getScheduler().runDelayed(plugin, cleanup, cleanup, stamp.settings.classic().effectiveRodMeleeTicks() + 1L);
    }
    private boolean heightLimited(LivingEntity victim, KnockbackProfile profile) {
        UUID id = victim.getUniqueId();
        double y = victim.getLocation().getY();
        if (victim.isOnGround()) { grounds.put(id, new Ground(y, false)); return false; }
        Ground ground = grounds.get(id);
        if (ground == null) {
            Ground initial = new Ground(y, false), previous = grounds.putIfAbsent(id, initial);
            ground = previous == null ? initial : previous;
        }
        boolean limited = ground.limited || y - ground.y > profile.classic().maxHeight();
        if (limited != ground.limited) grounds.put(id, new Ground(ground.y, limited));
        return limited;
    }
    /** Compatibility signature; protection samples the applied entity motion when velocity is dispatched. */
    public void applied(LivingEntity victim, Vector impulse, Settings config, HitContext context) {
        applied(victim, config, context, null, null);
    }
    /** A modern item hit owns its native dispatch, including any remaining native KB components. */
    public void releaseVelocity(LivingEntity victim) {
        rangedDelivery.clear(victim.getUniqueId());
        pending.remove(victim.getUniqueId());
        if (victim instanceof Player player) terrain.clear(player);
    }
    void recordRangedDelivery(EntityKnockbackEvent event, HitContext hit, Settings config) {
        rangedDelivery.record(event, hit.type(), config);
        // Thrown tridents use the profile's native impulse, not Classic's melee calculation.
        if (config.classicEnabled() && hit.type() == HitType.TRIDENT && hit.grounded()
                && event.getEntity() instanceof Player player) terrain.track(player, event, config);
    }
    private void applied(LivingEntity victim, Settings config, HitContext context, EntityKnockbackEvent knockback, ContactScope nativeThrow) {
        if (!config.classic().protectVelocityFromSync() || !(victim instanceof Player)) return;
        Hit hit = hits.get(victim.getUniqueId());
        boolean rod = context.type().classicContact();
        ContactScope scope = nativeThrow != null ? nativeThrow : contactScope.get();
        EntityDamageByEntityEvent damage = rod
                ? scope != null && scope.victim == victim ? scope.damage : null : hit == null ? null : hit.damage;
        Pending value = new Pending(config, victim.getTicksLived(), damage, knockback, rod, false, new Object());
        UUID id = victim.getUniqueId();
        pending.put(id, value);
        var cleanup = new PendingExpiry(id, value);
        victim.getScheduler().runDelayed(plugin, cleanup, cleanup, rod ? 2 : 1);
    }
    private boolean valid(Pending value, Player victim) {
        return value.settings == settings.get() && value.settings.classicEnabled()
                && !players.get(victim.getUniqueId()).excluded()
                && within(value.tick, victim.getTicksLived(), value.rod ? 2 : 1)
                && (value.damage == null || !value.damage.isCancelled() && victim.getLastDamageCause() == value.damage)
                && (value.knockback == null || !value.knockback.isCancelled());
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void beginVelocity(PlayerVelocityEvent event) {
        Player victim = event.getPlayer();
        if (!CombatTracker.owns(victim)) return;
        Vector ranged = rangedDelivery.consume(event, settings.get(), players);
        Pending value = pending.get(victim.getUniqueId());
        if (value == null) return;
        if (!valid(value, victim) || event.isCancelled()) { pending.remove(victim.getUniqueId(), value); return; }
        LeafVelocityDispatch.Stage stage = value.rod ? LeafVelocityDispatch.Stage.NONE : LeafVelocityDispatch.stage();
        if (value.leafFlush && stage != LeafVelocityDispatch.Stage.IN_FLUSH) {
            pending.remove(victim.getUniqueId(), value);
            return;
        }
        // Native melee events can contain the pre-hit motion; the entity already has the actual
        // final KB. Capture it now, before sync, including later native/event changes and movement.
        Vector current = ranged != null ? ranged : victim.getVelocity().clone();
        if (!KnockbackMath.finite(current)) { pending.remove(victim.getUniqueId(), value); return; }
        velocityEvents.put(event, new VelocityGuard(value, current,
                !value.leafFlush && stage == LeafVelocityDispatch.Stage.BEFORE_FLUSH));
    }
    /** Finish within this velocity dispatch; never defer or replay a previous hit's motion. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void velocity(PlayerVelocityEvent event) {
        Player victim = event.getPlayer();
        if (!CombatTracker.owns(victim)) return;
        VelocityGuard value = velocityEvents.remove(event);
        if (value == null) return;
        // A nested hit can replace the pending token during another plugin's velocity handler.
        // The earlier event must neither replay its rod vector nor consume the new melee token.
        boolean current = pending.remove(victim.getUniqueId(), value.token);
        if (!event.isCancelled() && current && valid(value.token, victim)) {
            event.setVelocity(value.velocity);
            // KnockbackSync can change entity motion directly. Native dispatch only copies the
            // event back when it differs from its initial value, so equal vectors need this too.
            // Consume the token first; supported cores' setVelocity does not fire another event.
            if (!victim.getVelocity().equals(value.velocity)) victim.setVelocity(value.velocity.clone());
            if (value.leafFlushFollows && valid(value.token, victim)) {
                Pending token = value.token;
                // Leaf fires a second event synchronously inside its native tracker flush.
                // Give only that exact path one new token; never replay this captured vector.
                pending.putIfAbsent(victim.getUniqueId(), new Pending(token.settings, token.tick, token.damage,
                        token.knockback, false, true, token.generation));
            }
        }
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void takeoff(PlayerVelocityEvent event) {
        terrain.dispatch(event, settings.get(), players);
    }
    public enum RodResult { INACTIVE, REJECTED, APPLIED }
    /** Compatibility entry point: true means classic owns the collision, not that KB was accepted. */
    public boolean rodImpact(FishHook hook, Player shooter, LivingEntity victim, double strength) {
        return rodImpactResult(hook, shooter, victim, strength) != RodResult.INACTIVE;
    }
    public RodResult rodImpactResult(FishHook hook, Player shooter, LivingEntity victim, double strength) {
        return contactImpact(hook, shooter, victim, strength, null);
    }
    // Eggs and snowballs already fired their native damage event. Reuse its final decision,
    // never deal synthetic damage again. Only the fishing hook needs claiming and detaching.
    RodResult contactImpact(Projectile direct, Player shooter, LivingEntity victim, double strength,
                            EntityDamageByEntityEvent nativeDamage) {
        FishHook hook = direct instanceof FishHook fish ? fish : null;
        Settings config = settings.get();
        if (!config.classicEnabled()) return RodResult.INACTIVE;
        if (!CombatTracker.owns(direct) || !CombatTracker.owns(shooter) || !eligible(victim, config)
                || shooter == victim || players.get(shooter.getUniqueId()).excluded() || victim.isDead() || victim.isInvulnerable()) {
            detachHook(hook);
            return RodResult.REJECTED;
        }
        if (hook != null && !ClassicRodContact.claim(hook)) return RodResult.REJECTED;
        reconcile(victim);
        // 1.8's projectile damage(0) cannot bypass an existing ordinary damage immunity window.
        int now = victim.getTicksLived();
        if (contactBlocked(victim, config)) {
            ClassicRodContact.passThrough(hook);
            return RodResult.REJECTED;
        }
        int previousImmunity = victim.getNoDamageTicks();
        double previousDamage = victim.getLastDamage();
        Vector previousVelocity = victim.getVelocity().clone();
        ContactScope old = contactScope.get();
        ContactScope current = new ContactScope(config, direct, victim, snapshot(direct, victim, false, strength / 0.4));
        if (activeContacts.putIfAbsent(victim.getUniqueId(), current) != null) {
            detachHook(hook);
            return RodResult.REJECTED;
        }
        contactScope.set(current);
        try {
            tracker.withSource(shooter, victim, direct, current.type, () -> {
                if (hook != null) {
                    DamageSource source = DamageSource.builder(DamageType.THROWN)
                            .withDirectEntity(hook).withCausingEntity(shooter).build();
                    victim.damage(0, source);
                } else current.damage = nativeDamage;
                current.damaging = false;
                EntityDamageByEntityEvent damage = current.damage;
                // Check the final event after every listener, including later MONITOR handlers.
                if (damage == null || damage.isCancelled() || settings.get() != config || victim.isDead()
                        || victim.getLastDamageCause() != damage) return;
                contactHits.put(victim.getUniqueId(), new ContactStamp(config, now, damage, null));
                boolean zeroDamage = damage.getDamage() == 0 && damage.getFinalDamage() == 0;
                if (damage.getFinalDamage() > 0) recordHit(victim, new Hit(config, now, damage, current.attack));
                if (zeroDamage) {
                    int maximum = victim.getMaximumNoDamageTicks(), half = maximum / 2;
                    int remaining = victim.getNoDamageTicks();
                    // Establish the complete classic zero-hit window, as damage(0) did in 1.8.
                    // Never clear pre-existing damage immunity or an externally extended protection.
                    if (previousImmunity <= half && (remaining <= half || !(victim instanceof Player)
                            && remaining == maximum && victim.getLastDamage() == 0)) {
                        victim.setLastDamage(0);
                        int window = config.classic().effectiveRodHitTicks();
                        current.immunityWindow = half + Math.min(window, maximum - half);
                        victim.setNoDamageTicks(current.immunityWindow);
                    }
                }
                victim.knockback(strength, -current.attack.direction().getX(), -current.attack.direction().getZ());
            });
        } catch (RuntimeException | Error failure) {
            discardContact(current, previousImmunity, previousDamage);
            throw failure;
        } finally {
            activeContacts.remove(victim.getUniqueId(), current);
            if (old == null) contactScope.remove(); else contactScope.set(old);
            // Spend the native contact first. Only a delivered, accepted hit may attach below.
            detachHook(hook);
        }
        if (current.applied && current.knockback != null && !current.knockback.isCancelled()
                && current.damage != null && !current.damage.isCancelled() && settings.get() == config) {
            contactHits.computeIfPresent(victim.getUniqueId(), (id, stamp) -> stamp.settings == config && stamp.damage == current.damage
                    ? new ContactStamp(config, now, current.damage, current.knockback) : stamp);
            UUID victimId = victim.getUniqueId(), shooterId = shooter.getUniqueId();
            BooleanSupplier currentHit = () -> {
                ContactStamp stamp = contactHits.get(victimId);
                return CombatTracker.owns(victim) && CombatTracker.owns(shooter)
                        && settings.get() == config && victim.getLastDamageCause() == current.damage
                        && !current.damage.isCancelled() && !current.knockback.isCancelled()
                        && !players.get(victimId).excluded() && !players.get(shooterId).excluded()
                        && stamp != null && stamp.damage == current.damage && stamp.knockback == current.knockback;
            };
            boolean sent;
            try {
                DamageSource feedback = hook != null && current.damage.getDamage() == 0 && current.damage.getFinalDamage() == 0
                        ? current.damage.getDamageSource() : null;
                sent = currentHit.getAsBoolean() && (!(victim instanceof Player player)
                        || rodVelocity.deliver(player, previousVelocity, currentHit, feedback));
            } catch (RuntimeException | Error failure) {
                discardContact(current, previousImmunity, previousDamage);
                throw failure;
            }
            if (sent) {
                if (!currentHit.getAsBoolean()) return RodResult.APPLIED;
                boolean zero = current.damage.getDamage() == 0 && current.damage.getFinalDamage() == 0;
                ContactStamp completed = contactHits.get(victimId);
                if (completed == null || completed.damage != current.damage) return RodResult.APPLIED;
                if (hook != null && zero && current.immunityWindow > 0
                        && config.classic().effectiveRodSwordTicks() < config.classic().effectiveRodMeleeTicks()) {
                    var armed = new ContactStamp(config, now, current.damage, current.knockback,
                            new SwordWindow(shooterId, current.immunityWindow));
                    if (!contactHits.replace(victimId, completed, armed)) return RodResult.APPLIED;
                    completed = armed;
                }
                expireContact(victim, completed);
                if (hook != null) ClassicRodContact.attach(hook, victim, plugin, currentHit);
                else if (zero && victim instanceof Player) {
                    // CraftBukkit adds 90 degrees; native yaw 0 matches the fixed 1.8 tilt.
                    victim.playHurtAnimation(-90f);
                    var sound = victim.getHurtSound();
                    if (sound != null) victim.getWorld().playSound(victim, sound, SoundCategory.PLAYERS, 1, 1);
                }
                return RodResult.APPLIED;
            }
        }
        discardContact(current, previousImmunity, previousDamage);
        return RodResult.REJECTED;
    }
    private void discardContact(ContactScope current, int previousImmunity, double previousDamage) {
        LivingEntity victim = current.victim;
        Settings config = current.settings;
        // Remove only this rod's state, never a newer hit installed by a nested listener.
        contactHits.computeIfPresent(victim.getUniqueId(), (id, stamp) ->
                stamp.settings == config && stamp.damage == current.damage ? null : stamp);
        if (settings.get() == config && current.damage != null && victim.getLastDamageCause() == current.damage
                && current.damage.getDamage() == 0 && current.damage.getFinalDamage() == 0
                && current.immunityWindow >= 0 && victim.getNoDamageTicks() == current.immunityWindow) {
            victim.setNoDamageTicks(previousImmunity);
            victim.setLastDamage(previousDamage);
        }
        Pending value = pending.get(victim.getUniqueId());
        if (value != null && value.settings == config && value.rod && value.damage == current.damage)
            pending.remove(victim.getUniqueId(), value);
    }
    private void detachHook(FishHook hook) {
        if (hook == null || !CombatTracker.owns(hook)) return;
        if (settings.get().classicEnabled()) ClassicRodContact.finish(hook);
        else {
            // A mode switch during damage must not leave an old classic projectile active.
            if (hook.isValid()) hook.setHookedEntity(null);
            hook.remove();
        }
    }
    /** Non-player entities may emit native KB during damage(0); apply the classic vector once afterwards. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void nativeRodDamageKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Player p) rangedDelivery.begin(p, event);
        ContactScope rod = contactScope.get();
        if (rod == null || event.getEntity() != rod.victim) return;
        if (rod.damaging) event.setCancelled(true);
        else if (rod.type == HitType.EGG_SNOWBALL && rod.requested == null && event.getCause() == EntityKnockbackEvent.Cause.UNKNOWN)
            rod.requested = event;
    }
    /** A veto in either public profile event must not leak the fallback native 0.4 push. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void guardThrowableVector(EntityKnockbackEvent event) {
        ContactScope contact = contactFor(event);
        if (contact != null && contact.requested == event && !prepared.containsKey(event)) event.setCancelled(true);
    }
    private boolean trackJump(Player player, Settings config) {
        if (!CombatTracker.owns(player)) return false;
        boolean allowed = config.classicEnabled() && config.classic().jumpResetEnabled()
                && !players.get(player.getUniqueId()).excluded() && tracker.kind(player) == CombatantKind.PLAYER
                && !player.isFlying() && !player.isGliding() && !player.isInsideVehicle() && !player.isSwimming();
        if (!allowed) jumps.clear(player.getUniqueId());
        return allowed;
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void jump(PlayerJumpEvent event) {
        Settings config = settings.get();
        if (trackJump(event.getPlayer(), config)) jumps.jump(event, config);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void input(PlayerInputEvent event) {
        if (trackJump(event.getPlayer(), settings.get())) jumps.input(event);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void move(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent) return;
        Player player = event.getPlayer();
        if (!CombatTracker.owns(player)) return;
        UUID id = player.getUniqueId();
        Settings config = settings.get();
        if (!config.classicEnabled() || !eligible(player, config)) {
            grounds.remove(id); jumps.clear(id); return;
        }
        if (trackJump(player, config)) jumps.move(event);
        if (event.isCancelled()) return;
        boolean onGround = player.isOnGround();
        if (onGround) grounds.put(id, new Ground(event.getTo().getY(), false));
    }
    @EventHandler public void join(PlayerJoinEvent event) { reconcile(event.getPlayer()); }
    @EventHandler public void added(com.destroystokyo.paper.event.entity.EntityAddToWorldEvent event) {
        if (event.getEntity() instanceof LivingEntity living)
            living.getScheduler().run(plugin, task -> reconcile(living), null);
    }
    @EventHandler public void respawn(PlayerRespawnEvent event) {
        clear(event.getPlayer());
        event.getPlayer().getScheduler().run(plugin, task -> reconcile(event.getPlayer()), null);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) { clear(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { restore(event.getPlayer()); clear(event.getPlayer()); }
    @EventHandler public void death(EntityDeathEvent event) { clear(event.getEntity()); }
    @EventHandler public void removed(EntityRemoveEvent event) {
        var entity = event.getEntity();
        clear(entity);
        managed.remove(entity.getUniqueId());
        if (entity instanceof Player player) reconcileRegen(player, false);
    }
    private void clear(Entity entity) {
        if (entity instanceof Player player) terrain.clear(player);
        UUID id = entity.getUniqueId();
        rangedDelivery.clear(id); hits.remove(id); pending.remove(id); grounds.remove(id);
        jumps.clear(id); clickDensity.clear(id); contactHits.remove(id);
    }
    public long preventedHits() { return preventedHits.sum(); }
    public long preventedComponents() { return preventedComponents.sum(); }
    public long applied() { return applied.sum(); }
    public void close() {
        clickDensity.clear(); densityAttempts.clear();
        // Paper owns all entities here. Folia disallows scheduling new plugin tasks during disable;
        // persistent immunity markers are recovered on the next enable/join, modifiers are transient.
        for (LivingEntity entity : new ArrayList<>(managed.values())) if (CombatTracker.owns(entity)) restore(entity);
        adjustedRegen.clear();
        hits.clear(); pending.clear(); velocityEvents.clear(); prepared.clear(); nativeThrows.clear(); rangedDelivery.clear(); grounds.clear(); jumps.clear(); contactHits.clear(); managed.clear(); contactScope.remove();
    }
}
