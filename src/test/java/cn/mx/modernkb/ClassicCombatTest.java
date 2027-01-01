package cn.mx.modernkb;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.combat.*;
import cn.mx.modernkb.config.*;
import cn.mx.modernkb.compat.RodVelocity;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.threadedregions.scheduler.*;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.Event;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.persistence.*;
import org.bukkit.plugin.*;
import org.bukkit.util.Vector;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClassicCombatTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private MockedStatic<Bukkit> bukkit;
    private ClassicCombat classic;
    private KnockbackListener listener;
    private Settings settings;
    private Player victim, attacker;
    private PlayerStore store;
    private CombatTracker tracker;
    private Plugin plugin;
    private PluginManager manager;
    private AttributeInstance speed;
    private Map<NamespacedKey,Object> persistent;
    private AtomicInteger immunity;
    private Map<net.kyori.adventure.key.Key,AttributeModifier> modifiers;
    private DamageSource.Builder rodSourceBuilder;
    private DamageSource rodSource;

    @BeforeClass public static void bootstrapAttributes() {
        // Lightweight registries for Bukkit's static Attribute and DamageType constants; no live server.
        try (var accessStatic = mockStatic(RegistryAccess.class)) {
            RegistryAccess access = mock(RegistryAccess.class);
            accessStatic.when(RegistryAccess::registryAccess).thenReturn(access);
            var registryEntries = new HashMap<String, Keyed>();
            org.mockito.stubbing.Answer<Object> registries = call -> {
                Class<?> entryType = call.getArgument(0) == DamageType.class || call.getArgument(0) == RegistryKey.DAMAGE_TYPE
                        ? DamageType.class : Attribute.class;
                return new Registry<Keyed>() {
                @Override public Keyed get(NamespacedKey key) {
                    return registryEntries.computeIfAbsent(entryType.getName() + "/" + key,
                            ignored -> (Keyed)Proxy.newProxyInstance(entryType.getClassLoader(),
                            new Class<?>[]{entryType}, (proxy, method, args) -> switch (method.getName()) {
                                case "getKey" -> key;
                                case "key" -> key;
                                case "equals" -> proxy == args[0];
                                case "hashCode" -> key.hashCode();
                                case "toString", "getTranslationKey", "translationKey", "name" -> key.toString();
                                default -> null;
                            }));
                }
                @Override public Iterator<Keyed> iterator() { return Collections.emptyIterator(); }
                @Override public java.util.stream.Stream<Keyed> stream() { return java.util.stream.Stream.empty(); }
                @Override public int size() { return registryEntries.size(); }
                @Override public NamespacedKey getKey(Keyed value) { return value.getKey(); }
                @Override public boolean hasTag(io.papermc.paper.registry.tag.TagKey<Keyed> key) { return false; }
                @Override public io.papermc.paper.registry.tag.Tag<Keyed> getTag(io.papermc.paper.registry.tag.TagKey<Keyed> key) { return null; }
                @Override public Collection<io.papermc.paper.registry.tag.Tag<Keyed>> getTags() { return List.of(); }
                @Override public java.util.stream.Stream<NamespacedKey> keyStream() { return registryEntries.values().stream().map(Keyed::getKey); }
            }; };
            doAnswer(registries).when(access).getRegistry(any(Class.class));
            doAnswer(registries).when(access).getRegistry(any(RegistryKey.class));
            assertNotNull(Attribute.ATTACK_SPEED);
            assertNotNull(DamageType.THROWN);
        }
    }
    @Before public void setup() {
        bukkit = mockStatic(Bukkit.class); manager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
        UnsafeValues unsafe = mock(UnsafeValues.class);
        bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
        rodSourceBuilder = mock(DamageSource.Builder.class, RETURNS_SELF);
        rodSource = mock(DamageSource.class);
        when(unsafe.createDamageSourceBuilder(eq(DamageType.THROWN))).thenReturn(rodSourceBuilder);
        when(rodSourceBuilder.build()).thenReturn(rodSource);
        plugin = mock(Plugin.class); when(plugin.namespace()).thenReturn("modernknockback"); when(plugin.getName()).thenReturn("ModernKnockback");
        when(plugin.isEnabled()).thenReturn(true);
        victim = player(1); attacker = player(0);
        tracker = mock(CombatTracker.class);
        when(tracker.kind(victim)).thenReturn(CombatantKind.PLAYER); when(tracker.kind(attacker)).thenReturn(CombatantKind.PLAYER);
        var source = new CombatTracker.Source(attacker.getUniqueId(), attacker.getUniqueId(), CombatantKind.PLAYER, HitType.MELEE, false, 1);
        when(tracker.source(eq(attacker), any())).thenReturn(source);
        var hit = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, 1, false);
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean())).thenReturn(hit);
        store = new PlayerStore(temporary.getRoot().toPath().resolve("players.yml"));
        settings = new Settings(true, false, true, true, Set.of(), Map.of("default", KnockbackMathTest.profile()), Map.of(), Map.of())
                .withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
        classic = new ClassicCombat(plugin, () -> settings, store, tracker);
        listener = new KnockbackListener(() -> settings, store, tracker, () -> true, classic);
        speed = mock(AttributeInstance.class);
        modifiers = new HashMap<>();
        when(speed.getModifier(any(net.kyori.adventure.key.Key.class))).thenAnswer(call -> modifiers.get(call.getArgument(0)));
        doAnswer(call -> { AttributeModifier value = call.getArgument(0); modifiers.put(value.getKey(), value); return null; }).when(speed).addTransientModifier(any());
        doAnswer(call -> { modifiers.remove(call.getArgument(0)); return null; }).when(speed).removeModifier(any(net.kyori.adventure.key.Key.class));
        when(victim.getAttribute(Attribute.ATTACK_SPEED)).thenReturn(speed);
        persistent = new HashMap<>();
        PersistentDataContainer data = victim.getPersistentDataContainer();
        when(data.has(any(NamespacedKey.class), eq(PersistentDataType.INTEGER))).thenAnswer(call -> persistent.containsKey(call.getArgument(0)));
        when(data.get(any(NamespacedKey.class), eq(PersistentDataType.INTEGER))).thenAnswer(call -> persistent.get(call.getArgument(0)));
        doAnswer(call -> { persistent.put(call.getArgument(0), call.getArgument(2)); return null; }).when(data).set(any(), eq(PersistentDataType.INTEGER), any());
        doAnswer(call -> { persistent.remove(call.getArgument(0)); return null; }).when(data).remove(any());
        immunity = new AtomicInteger(18);
        when(victim.getMaximumNoDamageTicks()).thenAnswer(call -> immunity.get());
        doAnswer(call -> { immunity.set(call.getArgument(0)); return null; }).when(victim).setMaximumNoDamageTicks(anyInt());
    }
    private Player player(double x) {
        Player player = mock(Player.class); when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(null, x, 64, 0));
        when(player.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        when(player.getVelocity()).thenReturn(new Vector()); when(player.getTicksLived()).thenReturn(100);
        when(player.isOnGround()).thenReturn(true); when(player.isValid()).thenReturn(true);
        EntityScheduler scheduler = mock(EntityScheduler.class); when(player.getScheduler()).thenReturn(scheduler);
        when(scheduler.run(any(), any(), any())).thenReturn(mock(ScheduledTask.class));
        when(scheduler.runDelayed(any(), any(), any(), anyLong())).thenReturn(mock(ScheduledTask.class));
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
        return player;
    }
    @After public void close() { if (bukkit != null) bukkit.close(); }
    private EntityDamageByEntityEvent damage() {
        EntityDamageByEntityEvent event = mock(EntityDamageByEntityEvent.class);
        when(event.getEntity()).thenReturn(victim); when(event.getDamager()).thenReturn(attacker);
        when(event.getCause()).thenReturn(EntityDamageEvent.DamageCause.ENTITY_ATTACK);
        when(event.getDamageSource()).thenReturn(mock(DamageSource.class)); when(event.getFinalDamage()).thenReturn(3d);
        when(victim.getLastDamageCause()).thenReturn(event);
        return event;
    }
    private EntityKnockbackEvent knockback() {
        return new com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent(victim, attacker,
                EntityKnockbackEvent.Cause.ENTITY_ATTACK, 0.4f, new Vector(0.4, 0.4, 0));
    }
    private PrePlayerAttackEntityEvent densityClick(Player clicker, LivingEntity target) {
        var event = new PrePlayerAttackEntityEvent(clicker, target, true);
        classic.beforeAttack(event); classic.attackDensity(event);
        return event;
    }
    private double incomingHorizontal(Player receiver, Player source, HitType type) {
        var context = new HitContext(receiver.getUniqueId(), source.getUniqueId(), source.getUniqueId(), type,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, 1, false);
        var event = new com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent(receiver, source,
                EntityKnockbackEvent.Cause.ENTITY_ATTACK, 0.4f, new Vector(0.4, 0.4, 0));
        var result = classic.calculate(event, context, KnockbackMathTest.profile(), settings);
        assertNotNull(result);
        return receiver.getVelocity().clone().add(result.impulse()).getX();
    }
    private AttributeInstance netheriteResistance(int pieces, double base, double nativeValue, AttributeModifier... extra) {
        var equipment = mock(org.bukkit.inventory.EntityEquipment.class);
        when(victim.getEquipment()).thenReturn(equipment);
        var slots = new org.bukkit.inventory.EquipmentSlot[]{org.bukkit.inventory.EquipmentSlot.HEAD,
                org.bukkit.inventory.EquipmentSlot.CHEST, org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET};
        var materials = new Material[]{Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
                Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS};
        var names = new String[]{"helmet", "chestplate", "leggings", "boots"};
        var values = new ArrayList<AttributeModifier>(List.of(extra));
        for (int i = 0; i < pieces; i++) {
            var item = weapon(materials[i]);
            when(equipment.getItem(slots[i])).thenReturn(item);
            values.add(new AttributeModifier(NamespacedKey.minecraft("armor." + names[i]), (double) .1f,
                    AttributeModifier.Operation.ADD_NUMBER));
        }
        var resistance = mock(AttributeInstance.class);
        when(victim.getAttribute(Attribute.KNOCKBACK_RESISTANCE)).thenReturn(resistance);
        when(resistance.getBaseValue()).thenReturn(base);
        when(resistance.getValue()).thenReturn(nativeValue);
        when(resistance.getModifiers()).thenReturn(values);
        return resistance;
    }
    @Test public void classicIgnoresOneToFourNetheritePiecesOnGroundAirSprintAndProjectiles() {
        for (int pieces = 0; pieces <= 4; pieces++) {
            var resistance = netheriteResistance(pieces, 0, pieces * (double) .1f);
            for (HitType type : new HitType[]{HitType.MELEE, HitType.FISHING_ROD, HitType.ARROW})
                for (boolean ground : new boolean[]{false, true}) for (boolean sprint : new boolean[]{false, true}) {
                    var context = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), type,
                            CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", ground, sprint, false, 1, false);
                    Vector before = new Vector(.7, -.2, -.3);
                    when(victim.getVelocity()).thenReturn(before);
                    var result = classic.calculate(knockback(), context, KnockbackMathTest.profile(), settings);
                    Vector after = before.clone().add(result.impulse());
                    boolean sprintBonus = type.melee() && sprint;
                    assertEquals(.4 + (sprintBonus ? .5 : 0), after.getX(), 1e-12);
                    assertEquals((ground ? .36075 : .24775) + (sprintBonus ? .1 : 0), after.getY(), 1e-12);
                    assertEquals(0, after.getZ(), 1e-12);
                }
            verify(resistance, never()).setBaseValue(anyDouble());
            verify(resistance, never()).removeModifier(any(AttributeModifier.class));
            verify(resistance, never()).removeModifier(any(net.kyori.adventure.key.Key.class));
        }
    }
    @Test public void classicPreservesOtherResistanceAndRecomputesMultipliersBeforeNativeClamp() {
        var added = new AttributeModifier(new NamespacedKey("custom", "resistance"), .1, AttributeModifier.Operation.ADD_NUMBER);
        var scalar = new AttributeModifier(new NamespacedKey("custom", "scalar"), .5, AttributeModifier.Operation.ADD_SCALAR);
        var multiplier = new AttributeModifier(new NamespacedKey("custom", "multiplier"), .5, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        netheriteResistance(4, .1, 1, added, scalar, multiplier);
        // Native capped (.1 + .1 + .4) * 1.5 * 1.5 at 1; without armor resistance is .45.
        assertEquals(.4 * .55, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        netheriteResistance(0, .3, .3);
        assertEquals(.4 * .7, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
    }
    @Test public void customArmorModifiersKeepTheirResistance() {
        var customKey = new AttributeModifier(new NamespacedKey("custom", "armor.helmet"), .2, AttributeModifier.Operation.ADD_NUMBER);
        netheriteResistance(4, 0, .6, customKey);
        assertEquals(.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        // A custom replacement of the vanilla modifier is not the built-in .1 armor bonus.
        var replacement = new AttributeModifier(NamespacedKey.minecraft("armor.helmet"), .2, AttributeModifier.Operation.ADD_NUMBER);
        netheriteResistance(0, 0, .2, replacement);
        var helmet = weapon(Material.NETHERITE_HELMET);
        when(victim.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.HEAD)).thenReturn(helmet);
        assertEquals(.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        netheriteResistance(1, 0, .1);
        var diamond = weapon(Material.DIAMOND_HELMET);
        when(victim.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.HEAD)).thenReturn(diamond);
        assertEquals(.36, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
    }
    @Test public void classicArmorChangesAreReadOnEachHitAndRespectResistanceFalseStillWorks() {
        var resistance = netheriteResistance(4, .2, .6);
        assertEquals(.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        when(resistance.getModifiers()).thenReturn(List.of()); when(resistance.getValue()).thenReturn(.2);
        when(victim.getEquipment()).thenReturn(null);
        assertEquals(.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        netheriteResistance(4, .2, .6);
        var result = classic.calculate(knockback(), tracker.context(victim, attacker, "ENTITY_ATTACK", false),
                KnockbackMathTest.profile("classic.respect-resistance", false), settings);
        assertEquals(.4, result.impulse().getX(), 1e-12);
    }
    @Test public void netheriteHitReplacesAttenuatedNativeVectorOnceAndProtectsDelivery() {
        netheriteResistance(4, 0, .4);
        classic.acceptedDamage(damage());
        var event = new com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent(victim, attacker,
                EntityKnockbackEvent.Cause.ENTITY_ATTACK, .24f, new Vector(.24, .24, 0));
        listener.knockback(event); classic.finishedKnockback(event);
        assertEquals(new Vector(.4, .36075, 0), event.getKnockback());
        var extra = knockback(); listener.knockback(extra); assertTrue(extra.isCancelled());
        when(victim.getVelocity()).thenReturn(event.getKnockback());
        var velocity = new PlayerVelocityEvent(victim, new Vector(.24, .24, 0));
        classic.beginVelocity(velocity); classic.velocity(velocity);
        assertEquals(new Vector(.4, .36075, 0), velocity.getVelocity());
        assertEquals(1, classic.applied());
    }
    @Test public void modernAndClassicModernWeaponsKeepNativeNetheriteResistance() {
        var resistance = netheriteResistance(4, 0, .4);
        for (boolean modernWeapon : new boolean[]{false, true}) {
            var context = tracker.context(victim, attacker, "ENTITY_ATTACK", false);
            if (modernWeapon) {
                settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.defaults()); enableModernItems("MACE");
                context = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MACE,
                        CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, 1, false, "MACE");
            } else settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
            when(tracker.context(eq(victim), any(), anyString(), anyBoolean())).thenReturn(context);
            var event = new com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent(victim, attacker,
                    EntityKnockbackEvent.Cause.ENTITY_ATTACK, .24f, new Vector(.24, .24, 0));
            listener.knockback(event);
            assertEquals(new Vector(.24, .24, 0), event.getKnockback());
        }
        verify(resistance, never()).getModifiers();
    }
    @Test public void clickDensityReducesOnlyTheClickersNewMeleeKnockbackAndExpires() {
        for (int i = 0; i < 5; i++) assertFalse(densityClick(victim, attacker).isCancelled());
        assertEquals(0.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        assertEquals(-0.4, incomingHorizontal(attacker, victim, HitType.MELEE), 1e-12);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.FISHING_ROD), 1e-12);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.ARROW), 1e-12);
        when(victim.getTicksLived()).thenReturn(101);
        assertEquals(0.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        when(victim.getTicksLived()).thenReturn(102);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        verify(victim, never()).setVelocity(any());
        verify(attacker, never()).setVelocity(any());
    }
    @Test public void sustainedAttacksDuringProtectionReduceOnlyTheClickersNextIncomingMelee() {
        classic.acceptedDamage(damage());
        for (int tick = 100; tick < 110; tick++) {
            when(attacker.getTicksLived()).thenReturn(tick);
            when(victim.getTicksLived()).thenReturn(tick);
            assertTrue(densityClick(attacker, victim).isCancelled());
        }
        assertEquals(-0.4 * 0.88, incomingHorizontal(attacker, victim, HitType.MELEE), 1e-12);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        assertEquals(10, classic.preventedHits());
    }
    @Test public void hurtWindowClicksCountButCannotOpenDamageOrStackKnockback() {
        classic.acceptedDamage(damage());
        for (int i = 0; i < 100; i++) assertTrue(densityClick(attacker, victim).isCancelled());
        assertEquals(-0.32, incomingHorizontal(attacker, victim, HitType.MELEE), 1e-12);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        var earlyDamage = damage(); when(earlyDamage.isCancelled()).thenReturn(false);
        classic.guardDamage(earlyDamage);
        verify(earlyDamage).setCancelled(true);
        assertEquals(101, classic.preventedHits());
        when(victim.getTicksLived()).thenReturn(109);
        assertTrue(densityClick(attacker, victim).isCancelled());
        when(victim.getTicksLived()).thenReturn(110);
        assertFalse(densityClick(attacker, victim).isCancelled());
        assertEquals(0, classic.applied());
    }
    @Test public void externalCancelledAttacksAndNonAttackAttemptsDoNotGrantDensity() {
        for (int i = 0; i < 5; i++) {
            var event = new PrePlayerAttackEntityEvent(victim, attacker, true);
            classic.beforeAttack(event); event.setCancelled(true); classic.attackDensity(event);
            var invalid = new PrePlayerAttackEntityEvent(victim, attacker, false);
            classic.beforeAttack(invalid); classic.attackDensity(invalid);
        }
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        // A listener invoked twice for the same event must not count another click.
        var single = densityClick(victim, attacker); classic.attackDensity(single);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
    }
    @Test public void clicksArrivingAfterCalculationCannotRetroactivelyRewriteAnOldHit() {
        var context = tracker.context(victim, attacker, "ENTITY_ATTACK", false);
        var oldHit = classic.calculate(knockback(), context, KnockbackMathTest.profile(), settings);
        for (int i = 0; i < 20; i++) densityClick(victim, attacker);
        assertEquals(0.4, oldHit.impulse().getX(), 1e-12);
        assertEquals(0.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        verify(victim, never()).setVelocity(any());
        verify(victim.getScheduler(), never()).runDelayed(any(), any(), any(), anyLong());
    }
    @Test public void changingTargetsCannotMultiplyDensityPastTheSamePlayerTickCap() {
        Player other = player(2); when(tracker.kind(other)).thenReturn(CombatantKind.PLAYER);
        for (int i = 0; i < 40; i++) densityClick(victim, i % 2 == 0 ? attacker : other);
        assertEquals(0.32, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        when(victim.getGameMode()).thenReturn(GameMode.CREATIVE);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        when(victim.getGameMode()).thenReturn(GameMode.SURVIVAL);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
    }
    @Test public void clickDensityClearsOnTeleportReloadExclusionBotAndConfigChange() throws Exception {
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        classic.teleport(new PlayerTeleportEvent(victim, victim.getLocation(), victim.getLocation()));
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        classic.refreshAll();
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        store.excluded(victim.getUniqueId(), true);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        store.excluded(victim.getUniqueId(), false);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        when(tracker.kind(victim)).thenReturn(CombatantKind.BOT);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        when(tracker.kind(victim)).thenReturn(CombatantKind.PLAYER);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(10, 10, true, true, false, true, 2, 10, false));
        for (int i = 0; i < 5; i++) densityClick(victim, attacker);
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
        settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
        assertEquals(0.4, incomingHorizontal(victim, attacker, HitType.MELEE), 1e-12);
    }
    @Test public void coincidentCriticalHitNeverUsesRandomNativeKnockbackDirection() {
        when(attacker.getLocation()).thenReturn(new Location(null, 0, 64, 0, 0, 80));
        when(victim.getLocation()).thenReturn(new Location(null, 0, 64, 0));
        var damage = damage(); when(damage.isCritical()).thenReturn(true);
        classic.acceptedDamage(damage);
        var critical = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, true, 1, false);
        for (Vector nativePush : new Vector[]{new Vector(0.4, 0.4, 0), new Vector(-0.4, 0.4, 0), new Vector(0, 0.4, -0.4)}) {
            var event = new com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent(victim, attacker,
                    EntityKnockbackEvent.Cause.ENTITY_ATTACK, 0.4f, nativePush);
            var calculation = classic.calculate(event, critical, KnockbackMathTest.profile(), settings);
            assertEquals(0, calculation.impulse().getX(), 1e-12);
            assertEquals(0.4, calculation.impulse().getZ(), 1e-12);
        }
    }
    @Test public void nearOverlappingCriticalHitKeepsItsFacingAcrossHeightAndPositionNoise() {
        var critical = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, true, 1, false);
        for (double height : new double[]{0, 0.25, 1.1}) {
            for (double noise : new double[]{-0.001, 0, 0.001}) {
                when(attacker.getLocation()).thenReturn(new Location(null, 0, 64 + height, 0, -90, 85));
                when(victim.getLocation()).thenReturn(new Location(null, noise, 64, -noise));
                var damage = damage(); when(damage.isCritical()).thenReturn(true);
                classic.acceptedDamage(damage);
                // Later look/position updates must not rotate a previously accepted hit.
                when(attacker.getLocation()).thenReturn(new Location(null, 2, 64, 2, 90, -70));
                var calculation = classic.calculate(knockback(), critical, KnockbackMathTest.profile(), settings);
                assertEquals("height=" + height + ", noise=" + noise, 0.4, calculation.impulse().getX(), 1e-12);
                assertEquals(0, calculation.impulse().getZ(), 1e-12);
            }
        }
    }
    @Test public void criticalOverlapSendsOneStableVectorForPlayersAndBotsWithSprintBonus() {
        UUID source = attacker.getUniqueId();
        UUID target = victim.getUniqueId();
        when(tracker.source(eq(attacker), any())).thenReturn(new CombatTracker.Source(source, source, CombatantKind.PLAYER, HitType.MELEE, true, 1));
        int tick = 100;
        for (CombatantKind kind : new CombatantKind[]{CombatantKind.PLAYER, CombatantKind.BOT}) {
            when(tracker.kind(victim)).thenReturn(kind);
            for (boolean grounded : new boolean[]{true, false}) {
                when(victim.getTicksLived()).thenReturn(tick); tick += 10;
                when(attacker.getLocation()).thenReturn(new Location(null, 0, 65, 0, -90, 85));
                when(victim.getLocation()).thenReturn(new Location(null, -0.001, 64, 0.001));
                Vector before = new Vector(-0.3, -0.2, 0.7);
                when(victim.getVelocity()).thenReturn(before);
                when(tracker.context(eq(victim), any(), anyString(), anyBoolean())).thenReturn(new HitContext(
                        target, source, source, HitType.MELEE, CombatantKind.PLAYER, kind,
                        "ENTITY_ATTACK", grounded, true, true, 1, false));
                var damage = damage(); when(damage.isCritical()).thenReturn(true); classic.acceptedDamage(damage);
                var first = knockback(); listener.knockback(first); classic.finishedKnockback(first);
                Vector after = before.clone().add(first.getKnockback());
                assertEquals(0.9, after.getX(), 1e-12);
                assertEquals(0, after.getZ(), 1e-12);
                assertEquals((grounded ? 0.36075 : 0.24775) + 0.1, after.getY(), 1e-12);
                when(victim.getVelocity()).thenReturn(after);
                var extra = knockback(); listener.knockback(extra); assertTrue(extra.isCancelled());
                var packet = new PlayerVelocityEvent(victim, new Vector(-0.4, 8, -0.4));
                classic.beginVelocity(packet); classic.velocity(packet); assertEquals(after, packet.getVelocity());
            }
        }
        assertEquals(4, classic.applied());
    }
    private Map<NamespacedKey, AttributeModifier> axeAttributes() {
        AttributeInstance damage = mock(AttributeInstance.class);
        when(victim.getAttribute(Attribute.ATTACK_DAMAGE)).thenReturn(damage);
        Map<NamespacedKey, AttributeModifier> values = new HashMap<>();
        when(damage.getModifier(any(net.kyori.adventure.key.Key.class))).thenAnswer(call -> values.get(call.getArgument(0)));
        doAnswer(call -> { AttributeModifier value = call.getArgument(0); values.put(value.getKey(), value); return null; })
                .when(damage).addTransientModifier(any());
        doAnswer(call -> { values.remove(call.getArgument(0)); return null; })
                .when(damage).removeModifier(any(net.kyori.adventure.key.Key.class));
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(victim.getInventory()).thenReturn(inventory);
        return values;
    }
    private org.bukkit.inventory.ItemStack axe(org.bukkit.Material material) {
        var item = mock(org.bukkit.inventory.ItemStack.class);
        when(item.getType()).thenReturn(material);
        when(victim.getInventory().getItemInMainHand()).thenReturn(item);
        return item;
    }
    private void enableModernItems(String... names) {
        settings = settings.withItems(new ItemCombat(Set.of(names), settings.withMode(CombatMode.MODERN, ClassicSettings.defaults())));
    }
    @Test public void reachOnlyVetoesExistingClassicAttacksAndHonoursBothPlayers() throws Exception {
        var defence = new ClassicDefence(plugin, () -> settings, store);
        var box = new org.bukkit.util.BoundingBox(3.11, 64, -.3, 3.71, 65.8, .3);
        when(attacker.getEyeLocation()).thenReturn(new Location(null, 0, 65.62, 0));
        when(victim.getBoundingBox()).thenReturn(box);
        java.util.function.BooleanSupplier rejected = () -> {
            var attack = new PrePlayerAttackEntityEvent(attacker, victim, true);
            defence.reach(attack);
            return attack.isCancelled();
        };
        assertFalse(rejected.getAsBoolean()); // 3.9 and default 4.0 both leave native reach alone.
        verify(victim, never()).getBoundingBox();
        var combat = temporary.newFile("combat.yml").toPath();
        java.nio.file.Files.writeString(combat, "defence:\n  limit-reach: true\n");
        settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.load(combat));
        assertTrue(rejected.getAsBoolean());
        assertEquals(3.11, box.getMinX(), 0); // Margin must not mutate the entity's body.
        when(attacker.getGameMode()).thenReturn(GameMode.CREATIVE);
        assertFalse(rejected.getAsBoolean());
        when(attacker.getGameMode()).thenReturn(GameMode.SURVIVAL);
        store.excluded(victim.getUniqueId(), true);
        assertFalse(rejected.getAsBoolean());
        store.excluded(victim.getUniqueId(), false);
        store.excluded(attacker.getUniqueId(), true);
        assertFalse(rejected.getAsBoolean());
        store.excluded(attacker.getUniqueId(), false);
        assertTrue(rejected.getAsBoolean());
        enableModernItems("IRON_SPEAR");
        var hand = mock(org.bukkit.inventory.PlayerInventory.class);
        when(attacker.getInventory()).thenReturn(hand);
        var spear = weapon(Material.IRON_SPEAR);
        when(hand.getItemInMainHand()).thenReturn(spear);
        assertFalse(rejected.getAsBoolean());
        var sword = weapon(Material.IRON_SWORD);
        when(hand.getItemInMainHand()).thenReturn(sword);
        assertTrue(rejected.getAsBoolean());
        settings = settings.withMode(CombatMode.MODERN, settings.classic());
        assertFalse(rejected.getAsBoolean());
        verify(attacker, never()).attack(any());
        verify(attacker, never()).getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
    }
    @Test public void naturalRegenIsOptInAndRestoresOnlyTheRateItChanged() throws Exception {
        var rate = new AtomicInteger(10);
        when(victim.getSaturatedRegenRate()).thenAnswer(call -> rate.get());
        when(victim.getUnsaturatedRegenRate()).thenReturn(80);
        doAnswer(call -> { rate.set(call.getArgument(0)); return null; }).when(victim).setSaturatedRegenRate(anyInt());
        classic.reconcile(victim);
        assertEquals(10, rate.get());
        var file = temporary.newFile("combat.yml").toPath();
        java.nio.file.Files.writeString(file, "legacy-natural-regen: true\n");
        settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.load(file));
        classic.reconcile(victim);
        assertEquals(80, rate.get());
        var heal = new EntityRegainHealthEvent(victim, .25, EntityRegainHealthEvent.RegainReason.SATIATED);
        var potion = new EntityRegainHealthEvent(victim, .25, EntityRegainHealthEvent.RegainReason.MAGIC_REGEN);
        classic.naturalHealing(heal);
        classic.naturalHealing(potion);
        assertEquals(1, heal.getAmount(), 0);
        assertEquals(.25, potion.getAmount(), 0);
        var exhaustion = new EntityExhaustionEvent(victim, EntityExhaustionEvent.ExhaustionReason.REGEN, 6);
        classic.naturalExhaustion(exhaustion);
        assertEquals(3, exhaustion.getExhaustion(), 0);
        settings = settings.withMode(CombatMode.MODERN, settings.classic());
        classic.reconcile(victim);
        assertEquals(10, rate.get());
        settings = settings.withMode(CombatMode.CLASSIC, settings.classic());
        classic.reconcile(victim);
        rate.set(25);
        classic.close();
        assertEquals(25, rate.get());
    }

    @Test public void strengthAndWeaknessPreserveVanillaModifiersAndDoNotStack() {
        var attributes = axeAttributes();
        var strength = NamespacedKey.minecraft("effect.strength");
        var weakness = NamespacedKey.minecraft("effect.weakness");
        var boost = new NamespacedKey("modernknockback", "potion_strength");
        var offset = new NamespacedKey("modernknockback", "potion_offset");
        var op = AttributeModifier.Operation.ADD_NUMBER;
        var vanilla = new AttributeModifier(strength, 6, op);
        attributes.put(strength, vanilla);
        classic.reconcile(victim);
        classic.reconcile(victim);
        assertEquals(3, attributes.size());
        assertSame(vanilla, attributes.get(strength));
        assertEquals(-6, attributes.get(offset).getAmount(), 0);
        assertEquals(2.6, attributes.get(boost).getAmount(), 0);
        assertEquals(AttributeModifier.Operation.ADD_SCALAR, attributes.get(boost).getOperation());
        attributes.remove(strength);
        attributes.put(weakness, new AttributeModifier(weakness, -4, op));
        classic.reconcile(victim);
        assertFalse(attributes.containsKey(boost));
        assertEquals(3.5, attributes.get(offset).getAmount(), 0);
        enableModernItems("MACE");
        axe(Material.MACE);
        classic.reconcile(victim);
        assertEquals(Set.of(weakness), attributes.keySet());
        axe(Material.IRON_SWORD);
        classic.reconcile(victim);
        assertTrue(attributes.containsKey(offset));
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        classic.reconcile(victim);
        assertEquals(Set.of(weakness), attributes.keySet());
    }

    @Test public void selectedItemsRestoreNativeAttackSpeedOnHeldSwitchAndReload() {
        axeAttributes(); enableModernItems("MACE", "DIAMOND_SPEAR");
        var key = new NamespacedKey(plugin, "classic_attack_speed");
        axe(Material.IRON_SWORD); classic.reconcile(victim); assertTrue(modifiers.containsKey(key));
        var mace = mock(org.bukkit.inventory.ItemStack.class); when(mace.getType()).thenReturn(Material.MACE);
        when(victim.getInventory().getItem(2)).thenReturn(mace);
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 0, 2));
        assertFalse(modifiers.containsKey(key));
        axe(Material.DIAMOND_SPEAR); classic.reconcile(victim); assertFalse(modifiers.containsKey(key));
        settings = settings.withItems(new ItemCombat(Set.of(), settings.items().modern()));
        classic.reconcile(victim); assertTrue(modifiers.containsKey(key));
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        classic.reconcile(victim); assertFalse(modifiers.containsKey(key));
    }
    @Test public void selectedAxeRetainsNativeDamageAndRestoresClassicWhenRemoved() {
        var values = axeAttributes(); enableModernItems("IRON_AXE");
        axe(Material.IRON_AXE); classic.reconcile(victim); assertTrue(values.isEmpty());
        settings = settings.withItems(ItemCombat.empty()); classic.reconcile(victim); assertEquals(1, values.size());
    }
    @Test public void selectedWeaponBypassesClassicTimingAndVectorButKeepsNativeImmunity() {
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var weapon = mock(org.bukkit.inventory.ItemStack.class); when(weapon.getType()).thenReturn(Material.MACE);
        when(attacker.getInventory()).thenReturn(inventory); when(inventory.getItemInMainHand()).thenReturn(weapon);
        enableModernItems("MACE");
        classic.acceptedDamage(damage());
        assertFalse(densityClick(attacker, victim).isCancelled());
        assertEquals(18, victim.getMaximumNoDamageTicks()); // Restore the pre-plugin value, not a hardcoded 20.
        var hit = damage(); classic.guardDamage(hit); verify(hit, never()).setCancelled(true);
        var context = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MACE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, .2, false, "MACE");
        var event = knockback(); assertNull(classic.calculate(event, context, KnockbackMathTest.profile(), settings));
        assertFalse(event.isCancelled());
        settings = settings.withItems(ItemCombat.empty());
        classic.reconcile(victim); assertEquals(20, victim.getMaximumNoDamageTicks());
    }
    @Test public void selectedWeaponNeverShortensNativeImmunityViaAnIntermediateClassicValue() {
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var weapon = mock(org.bukkit.inventory.ItemStack.class); when(weapon.getType()).thenReturn(Material.MACE);
        when(attacker.getInventory()).thenReturn(inventory); when(inventory.getItemInMainHand()).thenReturn(weapon);
        settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(4, 4, true, true)); enableModernItems("MACE");
        when(victim.getNoDamageTicks()).thenReturn(18);
        assertFalse(densityClick(attacker, victim).isCancelled());
        assertEquals(18, victim.getMaximumNoDamageTicks());
        verify(victim, never()).setNoDamageTicks(anyInt());
    }
    @Test public void rodToSelectedModernWeaponStillHonorsRodProtection() {
        enableModernItems("MACE");
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, .4));
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var weapon = mock(org.bukkit.inventory.ItemStack.class); when(weapon.getType()).thenReturn(Material.MACE);
        when(attacker.getInventory()).thenReturn(inventory); when(inventory.getItemInMainHand()).thenReturn(weapon);
        assertTrue(densityClick(attacker, victim).isCancelled());
        var early = damage(); classic.guardDamage(early); verify(early).setCancelled(true);
        when(victim.getTicksLived()).thenReturn(110);
        assertFalse(densityClick(attacker, victim).isCancelled());
    }
    @Test public void hybridImmunityKeepsElapsedTicksAcrossShortClassicAndNativeWindows() {
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var weapon = mock(org.bukkit.inventory.ItemStack.class); when(weapon.getType()).thenReturn(Material.MACE);
        when(attacker.getInventory()).thenReturn(inventory); when(inventory.getItemInMainHand()).thenReturn(weapon);
        settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(4, 4, true, true)); enableModernItems("MACE");
        classic.reconcile(victim); assertEquals(8, immunity.get());
        AtomicInteger remaining = new AtomicInteger(8);
        when(victim.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(victim).setNoDamageTicks(anyInt());
        densityClick(attacker, victim);
        assertEquals(18, immunity.get()); assertEquals(18, remaining.get());
        remaining.decrementAndGet(); // One tick elapsed since the original hit.
        for (int i = 0; i < 3; i++) {
            classic.reconcile(victim); assertEquals(8, immunity.get()); assertEquals(7, remaining.get());
            densityClick(attacker, victim); assertEquals(18, immunity.get()); assertEquals(17, remaining.get());
        }
        remaining.set(0); classic.reconcile(victim); densityClick(attacker, victim);
        assertEquals(0, remaining.get()); // An expired window must never be revived.
        remaining.set(200); classic.reconcile(victim); densityClick(attacker, victim);
        assertEquals(200, remaining.get()); // Leave an unrelated long protection untouched.
    }
    @Test public void classicAxesHave18BaseDamageAndNeverStackOrOverwriteOtherModifiers() {
        var values = axeAttributes();
        var foreignKey = new NamespacedKey("other", "strength");
        values.put(foreignKey, new AttributeModifier(foreignKey, 3, AttributeModifier.Operation.ADD_NUMBER));
        var materials = new org.bukkit.Material[]{org.bukkit.Material.WOODEN_AXE, org.bukkit.Material.GOLDEN_AXE,
                org.bukkit.Material.STONE_AXE, org.bukkit.Material.IRON_AXE, org.bukkit.Material.DIAMOND_AXE};
        double[] modern = {7, 7, 9, 9, 9}, legacy = {4, 4, 5, 6, 7};
        var key = new NamespacedKey(plugin, "classic_axe_damage");
        for (int i = 0; i < materials.length; i++) {
            axe(materials[i]); classic.reconcile(victim); classic.reconcile(victim);
            assertEquals(legacy[i], modern[i] + values.get(key).getAmount(), 0);
            assertEquals(AttributeModifier.Operation.ADD_NUMBER, values.get(key).getOperation());
            assertEquals(2, values.size());
            assertEquals(3, values.get(foreignKey).getAmount(), 0);
        }
        verify(victim.getAttribute(Attribute.ATTACK_DAMAGE), never()).setBaseValue(anyDouble());
    }
    @Test public void switchingItemsModernExclusionAndDisableRestoreAxeDamage() {
        var values = axeAttributes();
        axe(org.bukkit.Material.DIAMOND_AXE); classic.reconcile(victim);
        assertEquals(1, values.size());
        var sword = axe(org.bukkit.Material.DIAMOND_SWORD);
        when(victim.getInventory().getItem(2)).thenReturn(sword);
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 0, 2));
        assertTrue(values.isEmpty());
        axe(org.bukkit.Material.IRON_AXE); classic.reconcile(victim);
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults()); classic.reconcile(victim);
        assertTrue(values.isEmpty());
        settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.defaults()); classic.reconcile(victim);
        store.excluded(victim.getUniqueId(), true); classic.reconcile(victim);
        assertTrue(values.isEmpty());
        store.excluded(victim.getUniqueId(), false); classic.reconcile(victim);
        classic.close(); assertTrue(values.isEmpty());
    }
    @Test public void customWeaponAttributesAndPost18AxesKeepTheirOwnDamage() {
        var values = axeAttributes();
        var item = axe(org.bukkit.Material.DIAMOND_AXE);
        var meta = mock(org.bukkit.inventory.meta.ItemMeta.class);
        when(item.getItemMeta()).thenReturn(meta);
        when(meta.getAttributeModifiers(Attribute.ATTACK_DAMAGE)).thenReturn(List.of(
                new AttributeModifier(new NamespacedKey("custom", "weapon"), 15, AttributeModifier.Operation.ADD_NUMBER)));
        classic.reconcile(victim); assertTrue(values.isEmpty());
        axe(org.bukkit.Material.NETHERITE_AXE); classic.reconcile(victim); assertTrue(values.isEmpty());
        axe(org.bukkit.Material.COPPER_AXE); classic.reconcile(victim); assertTrue(values.isEmpty());
        axe(org.bukkit.Material.WOODEN_AXE); classic.reconcile(victim); assertEquals(1, values.size());
        settings = settings.withMode(CombatMode.CLASSIC,
                new ClassicSettings(10, 10, true, true, false, true, 2, 10, true, true, false));
        classic.reconcile(victim); assertTrue(values.isEmpty());
    }
    @Test public void nonAxesRestoreOldModifierWithoutInspectingItemMeta() {
        var values = axeAttributes();
        axe(org.bukkit.Material.IRON_AXE); classic.reconcile(victim); assertEquals(1, values.size());
        for (var material : new org.bukkit.Material[]{org.bukkit.Material.IRON_SWORD, org.bukkit.Material.AIR,
                org.bukkit.Material.NETHERITE_AXE, org.bukkit.Material.COPPER_AXE}) {
            var item = axe(material); classic.reconcile(victim);
            assertTrue(values.isEmpty()); verify(item, never()).getItemMeta();
        }
    }
    @Test public void switchBackRestoresOriginalImmunityAndRemovesOnlyOwnedModifier() {
        classic.reconcile(victim); classic.reconcile(victim);
        assertEquals(20, immunity.get()); assertEquals(1, modifiers.size());
        verify(speed, times(1)).addTransientModifier(any()); verify(speed, never()).setBaseValue(anyDouble());
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults()); classic.reconcile(victim);
        assertEquals(18, immunity.get()); assertTrue(modifiers.isEmpty()); assertTrue(persistent.isEmpty());
    }
    @Test public void classicCombatNeverDisablesProjectileTargeting() {
        AtomicBoolean collidable = new AtomicBoolean(true);
        when(victim.isCollidable()).thenAnswer(call -> collidable.get());
        doAnswer(call -> { collidable.set(call.getArgument(0)); return null; }).when(victim).setCollidable(anyBoolean());
        classic.reconcile(victim);
        assertTrue(collidable.get());
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        classic.reconcile(victim);
        assertTrue(collidable.get());
        verify(victim, never()).setCollidable(anyBoolean());
    }
    @Test public void externalImmunityChangesAreNotOverwrittenOnRestore() {
        classic.reconcile(victim); immunity.set(40);
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults()); classic.reconcile(victim);
        assertEquals(40, immunity.get());
    }
    @Test public void eachDamageHasOneClassicVectorAndExtraNativeComponentIsCancelled() {
        classic.acceptedDamage(damage());
        var first = knockback(); listener.knockback(first); classic.finishedKnockback(first);
        assertEquals(new Vector(0.4, 0.36075, 0), first.getKnockback());
        var second = knockback(); listener.knockback(second);
        assertTrue(second.isCancelled()); assertEquals(1, classic.applied()); assertEquals(1, classic.preventedComponents());
        verify(victim, never()).setVelocity(any());
    }
    @Test public void earlyAttacksDoNotResetCooldownOrDelayNextAcceptedAttack() {
        classic.acceptedDamage(damage());
        when(victim.getTicksLived()).thenReturn(109);
        var early = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(early);
        assertTrue(early.isCancelled()); verify(victim, never()).setNoDamageTicks(0); verify(attacker, never()).resetCooldown();
        when(victim.getTicksLived()).thenReturn(110);
        var allowed = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(allowed);
        assertFalse(allowed.isCancelled());
    }
    @Test public void damageCancellationAfterMonitorDoesNotDeduplicateOrReplayOldVector() {
        var damage = damage(); classic.acceptedDamage(damage); when(damage.isCancelled()).thenReturn(true);
        var first = knockback(); listener.knockback(first);
        var velocity = new PlayerVelocityEvent(victim, new Vector(0.1, 0.2, 0));
        classic.beginVelocity(velocity); classic.velocity(velocity);
        assertEquals(new Vector(0.1, 0.2, 0), velocity.getVelocity());
    }
    @Test public void classicFinalVelocitySurvivesSyncButModernDoesNotUseClassicProtection() {
        classic.acceptedDamage(damage()); var knockback = knockback(); listener.knockback(knockback); classic.finishedKnockback(knockback);
        // Native knockback applies the event delta before PlayerVelocityEvent is dispatched.
        when(victim.getVelocity()).thenReturn(new Vector(0.4, 0.36075, 0));
        var event = new PlayerVelocityEvent(victim, new Vector()); classic.beginVelocity(event);
        event.setVelocity(new Vector(0.4, 7, 0)); classic.velocity(event);
        assertEquals(new Vector(0.4, 0.36075, 0), event.getVelocity());
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        var modern = new PlayerVelocityEvent(victim, new Vector(0.3, 0.4, 0));
        classic.beginVelocity(modern); classic.velocity(modern); assertEquals(new Vector(0.3, 0.4, 0), modern.getVelocity());
    }
    @Test public void modeSwitchInsideApiCallbackCannotCommitOldModeVector() {
        doAnswer(call -> { if (call.getArgument(0) instanceof KnockbackModifyEvent)
            settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults()); return null;
        }).when(manager).callEvent(any());
        var event = knockback(); listener.knockback(event);
        assertEquals(new Vector(0.4, 0.4, 0), event.getKnockback()); assertEquals(0, classic.applied());
    }
    @Test public void crossRegionVictimIsNeverReadOrModified() {
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(false);
        clearInvocations(victim); classic.reconcile(victim); listener.knockback(knockback());
        verify(victim, never()).getVelocity(); verify(victim, never()).getPersistentDataContainer();
    }
    @Test public void rodPacketProtectionUsesCurrentVectorNotFrozenCollisionVector() {
        classic.applied(victim, new Vector(0.4, 0.36075, 0), settings,
                KnockbackMathTest.hit(HitType.FISHING_ROD, true, false, false, 1, false));
        when(victim.getTicksLived()).thenReturn(101);
        when(victim.getVelocity()).thenReturn(new Vector(0.35, 0.27, 0));
        var event = new PlayerVelocityEvent(victim, new Vector(0.35, 0.27, 0)); classic.beginVelocity(event);
        event.setVelocity(new Vector(0.35, 8, 0)); classic.velocity(event);
        assertEquals(new Vector(0.35, 0.27, 0), event.getVelocity());
    }
    @Test public void lateCancellationOfNativeKnockbackDoesNotConsumeTheReplacement() {
        classic.acceptedDamage(damage());
        var cancelled = knockback(); listener.knockback(cancelled); cancelled.setCancelled(true); classic.finishedKnockback(cancelled);
        assertEquals(0, classic.applied());
        var nextComponent = knockback(); listener.knockback(nextComponent); classic.finishedKnockback(nextComponent);
        assertFalse(nextComponent.isCancelled()); assertEquals(1, classic.applied());
    }
    @Test public void damageRejectedByAnotherPluginDoesNotCreateAnEarlyHitWindow() {
        var cancelled = damage(); classic.acceptedDamage(cancelled); when(cancelled.isCancelled()).thenReturn(true);
        var event = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(event);
        assertFalse(event.isCancelled());
    }
    @Test public void scopedRegularityAtTickFiveProducesOneClassicImpulseWithoutOpeningTheManualHitWindow() {
        tracker = new CombatTracker(plugin, () -> settings);
        classic = new ClassicCombat(plugin, () -> settings, store, tracker);
        listener = new KnockbackListener(() -> settings, store, tracker, () -> false, classic);
        classic.acceptedDamage(damage());
        when(victim.getTicksLived()).thenReturn(105);
        var manual = damage(); classic.guardDamage(manual); verify(manual).setCancelled(true);
        tracker.withType(attacker, victim, HitType.REGULARITY, () -> {
            var follow = damage(); classic.guardDamage(follow); verify(follow, never()).setCancelled(true);
            classic.acceptedDamage(follow);
            assertEquals(HitType.REGULARITY, tracker.context(victim, attacker, "ENTITY_ATTACK", false).type());
            var kb = knockback(); listener.knockback(kb); classic.finishedKnockback(kb);
            assertFalse(kb.isCancelled()); assertTrue(kb.getKnockback().lengthSquared() > 0); assertEquals(1, classic.applied());
            var other = damage(); Player otherPlayer = player(2); when(other.getDamager()).thenReturn(otherPlayer);
            classic.guardDamage(other); verify(other).setCancelled(true);
        });
        var after = damage(); classic.guardDamage(after); verify(after).setCancelled(true);
    }
    @Test public void largerDamageCannotBypassClassicHitInterval() {
        classic.acceptedDamage(damage());
        when(victim.getTicksLived()).thenReturn(101);
        var stronger = damage(); when(stronger.getFinalDamage()).thenReturn(10d);
        classic.guardDamage(stronger); verify(stronger).setCancelled(true);
    }
    private ProjectileHitEvent thrown(Class<? extends Projectile> type) {
        Projectile direct = mock(type);
        when(direct.getUniqueId()).thenReturn(UUID.randomUUID()); when(direct.getShooter()).thenReturn(attacker);
        when(direct.getVelocity()).thenReturn(new Vector(0, 0, 1));
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(direct)).thenReturn(true);
        return new ProjectileHitEvent(direct, victim);
    }
    private EntityDamageByEntityEvent resolveThrow(ClassicThrowables throwsListener, ProjectileHitEvent collision) {
        var direct = collision.getEntity();
        throwsListener.collision(collision);
        DamageSource source = mock(DamageSource.class); when(source.getDirectEntity()).thenReturn(direct);
        var damage = new EntityDamageByEntityEvent(direct, victim, EntityDamageEvent.DamageCause.PROJECTILE, source, 0);
        throwsListener.damage(damage); when(victim.getLastDamageCause()).thenReturn(damage);
        return damage;
    }
    private void spend(ClassicThrowables throwsListener, ProjectileHitEvent collision) {
        throwsListener.removed(new EntityRemoveEvent(collision.getEntity(), EntityRemoveEvent.Cause.HIT));
    }
    private void throwableEvents(boolean veto) {
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.EGG_SNOWBALL, true, false, false, 1, false));
        doAnswer(call -> { ((Runnable)call.getArgument(4)).run(); return null; }).when(tracker)
                .withSource(eq(attacker), eq(victim), any(Projectile.class), eq(HitType.EGG_SNOWBALL), any());
        doAnswer(call -> {
            var kb = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0, .4, .4));
            classic.nativeRodDamageKnockback(kb);
            if (!veto) listener.knockback(kb);
            classic.guardThrowableVector(kb); classic.finishedKnockback(kb);
            assertEquals(veto, kb.isCancelled()); return null;
        }).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
    }
    @Test public void nativeSnowballUsesTheSharedClassicProfileOnceAndKeepsSwordGuard() {
        var throwsListener = new ClassicThrowables(plugin, () -> settings, store, tracker, classic);
        var collision = thrown(Snowball.class); var damage = resolveThrow(throwsListener, collision);
        var nativeKB = new io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent(victim,
                EntityKnockbackEvent.Cause.ENTITY_ATTACK, collision.getEntity(), new Vector(.1, .4, 0));
        when(tracker.context(eq(victim), eq(collision.getEntity()), anyString(), anyBoolean())).thenReturn(
                KnockbackMathTest.hit(HitType.OTHER_PROJECTILE, true, false, false, 1, false));
        throwsListener.attributed(nativeKB); listener.knockback(nativeKB); classic.guardThrowableVector(nativeKB);
        classic.finishedKnockback(nativeKB); spend(throwsListener, collision);
        assertFalse(nativeKB.isCancelled()); assertFalse(damage.isCancelled());
        assertEquals(new Vector(0,.36075,.4),nativeKB.getKnockback());
        assertEquals(1,classic.applied()); assertTrue(densityClick(attacker, victim).isCancelled());
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).playHurtAnimation(anyFloat());
    }
    @Test public void cancelledNativeSnowballIsNeverReplacedAtDiscard() {
        var throwsListener = new ClassicThrowables(plugin, () -> settings, store, tracker, classic);
        var collision = thrown(Snowball.class); resolveThrow(throwsListener, collision);
        var event = new io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent(victim,
                EntityKnockbackEvent.Cause.ENTITY_ATTACK, collision.getEntity(), new Vector(.1, .4, 0));
        event.setCancelled(true); throwsListener.attributed(event); classic.finishedKnockback(event); spend(throwsListener, collision);
        assertEquals(0, classic.applied()); assertFalse(densityClick(attacker,victim).isCancelled());
        verify(victim, never()).knockback(anyDouble(),anyDouble(),anyDouble());
    }
    @Test public void alternatingEggAndSnowballShareOneWindowWithSwordAndNeverDealDamageTwice() {
        var l = new ClassicThrowables(plugin, () -> settings, store, tracker, classic); throwableEvents(false);
        var egg = thrown(Egg.class); resolveThrow(l, egg); spend(l, egg); spend(l, egg);
        when(victim.getTicksLived()).thenReturn(103);
        var early = thrown(Snowball.class); resolveThrow(l, early); spend(l, early);
        assertTrue(densityClick(attacker, victim).isCancelled());
        assertEquals(1, classic.applied());
        when(victim.getTicksLived()).thenReturn(110);
        var next = thrown(Snowball.class); resolveThrow(l, next); spend(l, next);
        assertEquals(2, classic.applied()); verify(victim, times(2)).playHurtAnimation(-90f);
        verify(victim, never()).damage(anyDouble(), any(DamageSource.class));
    }
    @Test public void cancelledCollisionDamageOrProfileCannotPushOrLockTheNextHit() {
        var l = new ClassicThrowables(plugin, () -> settings, store, tracker, classic); throwableEvents(true);
        var cancelled = thrown(Egg.class); resolveThrow(l, cancelled).setCancelled(true); spend(l, cancelled);
        var late = thrown(Snowball.class); resolveThrow(l, late); late.setCancelled(true); spend(l, late);
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
        var veto = thrown(Egg.class); resolveThrow(l, veto); spend(l, veto);
        assertEquals(0, classic.applied()); assertFalse(densityClick(attacker, victim).isCancelled());
        verify(victim, never()).playHurtAnimation(anyFloat());
    }
    @Test public void modernModeOrMissingNativeDamageNeverCreatesAThrowableHit() {
        var l = new ClassicThrowables(plugin, () -> settings, store, tracker, classic);
        var ignored = thrown(Egg.class); l.collision(ignored); spend(l, ignored);
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        var modern = thrown(Snowball.class); resolveThrow(l, modern); spend(l, modern);
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
    }
    private FishHook rodHook() {
        FishHook hook = mock(FishHook.class); when(hook.getVelocity()).thenReturn(new Vector(1, 0, 0));
        HookTestState.install(hook);
        when(hook.getShooter()).thenReturn(attacker); when(hook.isValid()).thenReturn(true);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(hook)).thenReturn(true);
        when(rodSource.getDirectEntity()).thenReturn(hook); when(rodSource.getCausingEntity()).thenReturn(attacker);
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.FISHING_ROD, true, false, false, 1, false));
        doAnswer(call -> { ((Runnable)call.getArgument(4)).run(); return null; }).when(tracker).withSource(eq(attacker), eq(victim), eq(hook), eq(HitType.FISHING_ROD), any());
        doAnswer(call -> {
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0.4, 0.4, 0));
            classic.nativeRodDamageKnockback(event);
            if (!event.isCancelled()) { listener.knockback(event); classic.finishedKnockback(event); }
            return null;
        }).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        return hook;
    }
    private void rodDamage(FishHook hook, java.util.function.Consumer<EntityDamageByEntityEvent> laterListener) {
        doAnswer(call -> {
            DamageSource source = call.getArgument(1);
            assertSame(rodSource, source);
            var event = new EntityDamageByEntityEvent(hook, victim, EntityDamageEvent.DamageCause.PROJECTILE, source, 0);
            classic.guardDamage(event);
            if (!event.isCancelled()) classic.acceptedDamage(event);
            laterListener.accept(event);
            if (!event.isCancelled()) when(victim.getLastDamageCause()).thenReturn(event);
            return null;
        }).when(victim).damage(eq(0d), any(DamageSource.class));
    }
    @Test public void successfulRodBlocksSwordThroughoutRodWindowAndAllowsTenTickBoundary() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        for (int tick = 100; tick < 110; tick++) {
            when(victim.getTicksLived()).thenReturn(tick);
            var attack = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(attack);
            assertTrue("Rod -> sword must not stack at tick " + tick, attack.isCancelled());
        }
        when(victim.getTicksLived()).thenReturn(110);
        var allowed = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(allowed);
        assertFalse(allowed.isCancelled());
        verify(attacker, never()).resetCooldown();
        verify(victim, times(1)).damage(0, rodSource);
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
    }
    @Test public void rodFollowupDamageAndKnockbackCannotBypassPreAttackProtectionForPlayersOrBots() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.MELEE, true, false, false, 1, false));
        for (CombatantKind kind : new CombatantKind[]{CombatantKind.PLAYER, CombatantKind.BOT}) {
            when(tracker.kind(victim)).thenReturn(kind);
            var attack = damage(); classic.guardDamage(attack); verify(attack).setCancelled(true);
            var component = knockback(); listener.knockback(component);
            assertTrue(component.isCancelled());
        }
        when(victim.getTicksLived()).thenReturn(110);
        var allowed = damage(); classic.guardDamage(allowed); verify(allowed, never()).setCancelled(true);
        assertEquals(1, classic.applied());
    }
    @Test public void rodGuardStartsBeforeKnockbackReturnsSoNestedLeftClickCannotStack() {
        FishHook hook = rodHook();
        AtomicBoolean blocked = new AtomicBoolean();
        rodDamage(hook, event -> {
            var nested = new PrePlayerAttackEntityEvent(attacker, victim, true);
            classic.beforeAttack(nested);
            blocked.set(nested.isCancelled());
        });
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        assertTrue(blocked.get());
    }
    @Test public void onlyTheAnglersOrdinarySwordCanUseTheLastTickOfAConfirmedZeroRod() {
        FishHook hook = rodHook(); rodDamage(hook, e -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, .4));
        var hand = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD);
        when(attacker.getInventory()).thenReturn(hand);
        when(hand.getItemInMainHand()).thenReturn(sword);
        when(victim.getTicksLived()).thenReturn(108);
        when(victim.getNoDamageTicks()).thenReturn(12);
        assertTrue(densityClick(attacker, victim).isCancelled());
        when(victim.getTicksLived()).thenReturn(109);
        assertTrue(densityClick(attacker, victim).isCancelled()); // Unrelated/extended immunity takes precedence.
        when(victim.getNoDamageTicks()).thenReturn(11);
        Player stranger = player(-1); when(stranger.getInventory()).thenReturn(hand);
        assertTrue(densityClick(stranger, victim).isCancelled());
        var axe = weapon(Material.IRON_AXE);
        when(hand.getItemInMainHand()).thenReturn(axe);
        assertTrue(densityClick(attacker, victim).isCancelled());
        when(hand.getItemInMainHand()).thenReturn(sword);
        var denied = new PrePlayerAttackEntityEvent(attacker, victim, true);
        classic.beforeAttack(denied); denied.setCancelled(true); classic.acceptSword(denied);
        verify(victim, never()).setNoDamageTicks(10);
        var attempt = new PrePlayerAttackEntityEvent(attacker, victim, true);
        classic.beforeAttack(attempt); assertFalse(attempt.isCancelled()); classic.acceptSword(attempt);
        verify(victim, times(1)).setNoDamageTicks(10);
        var source = mock(DamageSource.class); when(source.getDirectEntity()).thenReturn(attacker);
        var hit = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 5);
        classic.guardDamage(hit); assertFalse(hit.isCancelled()); classic.acceptedDamage(hit);
        when(victim.getLastDamageCause()).thenReturn(hit);
        var melee = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, 1, false, "IRON_SWORD");
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean())).thenReturn(melee);
        var first = knockback(); listener.knockback(first); classic.finishedKnockback(first); assertFalse(first.isCancelled());
        var extra = knockback(); listener.knockback(extra); assertTrue(extra.isCancelled());
        assertTrue(densityClick(attacker, victim).isCancelled());
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(rodHook(), attacker, victim, .4));
        assertEquals(2, classic.applied());
    }
    private EntityDamageByEntityEvent absorbedRodSword() {
        FishHook hook = rodHook(); rodDamage(hook, e -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, .4));
        when(victim.getTicksLived()).thenReturn(109);
        when(victim.getNoDamageTicks()).thenReturn(11);
        var hand = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD);
        when(attacker.getInventory()).thenReturn(hand);
        when(hand.getItemInMainHand()).thenReturn(sword);
        var swing = densityClick(attacker, victim); assertFalse(swing.isCancelled()); classic.acceptSword(swing);
        verify(victim).setNoDamageTicks(10);
        var source = mock(DamageSource.class); when(source.getDirectEntity()).thenReturn(attacker);
        var damage = spy(new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 6));
        doReturn(0d).when(damage).getFinalDamage(); // All six points were absorbed.
        classic.guardDamage(damage); assertFalse(damage.isCancelled()); classic.acceptedDamage(damage);
        when(victim.getLastDamageCause()).thenReturn(damage);
        var melee = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", true, false, false, 1, false, "IRON_SWORD");
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean())).thenReturn(melee);
        return damage;
    }
    @Test public void absorbedEarlySwordDeliversOneFreshVectorAndStartsItsOwnInterval() {
        absorbedRodSword();
        var previous = new Vector(.028, -.0784, 0);
        when(victim.getVelocity()).thenReturn(previous.clone());
        var kb = knockback(); listener.knockback(kb); classic.finishedKnockback(kb);
        assertFalse(kb.isCancelled());
        var after = previous.clone().add(kb.getKnockback());
        assertEquals(new Vector(.4, .36075, 0), after);
        when(victim.getVelocity()).thenReturn(after);
        var extra = knockback(); listener.knockback(extra); assertTrue(extra.isCancelled());
        var packet = new PlayerVelocityEvent(victim, previous); classic.beginVelocity(packet); classic.velocity(packet);
        assertEquals(after, packet.getVelocity()); assertEquals(2, classic.applied());
        when(victim.getTicksLived()).thenReturn(118); assertTrue(densityClick(attacker, victim).isCancelled());
        when(victim.getTicksLived()).thenReturn(119); assertFalse(densityClick(attacker, victim).isCancelled());
    }
    @Test public void zeroDamageWithoutAnAcceptedSwordVectorDoesNotExtendRodProtection() {
        absorbedRodSword();
        var kb = knockback(); listener.knockback(kb); kb.setCancelled(true); classic.finishedKnockback(kb);
        assertEquals(1, classic.applied());
        when(victim.getTicksLived()).thenReturn(110); assertFalse(densityClick(attacker, victim).isCancelled());
    }
    @Test public void lateVetoOfAbsorbedSwordCannotAuthorizeAnEarlyVector() {
        absorbedRodSword().setCancelled(true);
        var kb = knockback(); listener.knockback(kb); assertTrue(kb.isCancelled());
        assertEquals(1, classic.applied());
    }
    @Test public void cancelledEarlySwordRestoresOnlyItsOwnTimerAndCannotBeReused() {
        var hand = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD);
        when(attacker.getInventory()).thenReturn(hand);
        when(hand.getItemInMainHand()).thenReturn(sword);
        var source = mock(DamageSource.class); when(source.getDirectEntity()).thenReturn(attacker);
        AtomicInteger remaining = new AtomicInteger();
        when(victim.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(victim).setNoDamageTicks(anyInt());
        for (int i = 0; i < 3; i++) {
            when(victim.getTicksLived()).thenReturn(100 + i * 20);
            remaining.set(0);
            FishHook hook = rodHook(); rodDamage(hook, e -> {});
            assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, .4));
            remaining.set(11);
            when(victim.getTicksLived()).thenReturn(109 + i * 20);
            var swing = new PrePlayerAttackEntityEvent(attacker, victim, true);
            classic.beforeAttack(swing); classic.acceptSword(swing);
            assertFalse(swing.isCancelled()); assertEquals(10, remaining.get());
            var damage = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 5);
            if (i != 0) {
                classic.guardDamage(damage); assertFalse(damage.isCancelled());
                var nested = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 5);
                classic.guardDamage(nested); assertTrue(nested.isCancelled()); classic.acceptedDamage(nested);
                assertEquals(10, remaining.get());
            }
            if (i == 2) remaining.set(30);
            damage.setCancelled(true); classic.acceptedDamage(damage);
            assertEquals(i == 2 ? 30 : 11, remaining.get());
            var replay = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 5);
            classic.guardDamage(replay); assertTrue(replay.isCancelled());
        }
    }
    @Test public void rodThenSwordSequenceHasOneDamagePerAcceptedSwordAndOneVectorPerHit() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        AtomicInteger remaining = new AtomicInteger();
        when(victim.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(victim).setNoDamageTicks(anyInt());
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        when(victim.getVelocity()).thenReturn(new Vector(0.4, 0.36075, 0));
        when(tracker.context(eq(victim), any(), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.MELEE, true, false, false, 1, false));
        DamageSource source = mock(DamageSource.class); when(source.getDirectEntity()).thenReturn(attacker);
        int previousTick = 100, damageCount = 0, swordVectors = 0;
        double health = 20;
        for (int tick : new int[]{100, 109, 110, 110, 119, 120}) {
            remaining.set(Math.max(0, remaining.get() - (tick - previousTick))); previousTick = tick;
            when(victim.getTicksLived()).thenReturn(tick);
            var attempt = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(attempt);
            if (attempt.isCancelled()) continue;
            // The native damage path must enter the normal branch, not the larger-damage difference branch.
            assertTrue(remaining.get() <= victim.getMaximumNoDamageTicks() / 2);
            var damage = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 3);
            classic.guardDamage(damage); assertFalse(damage.isCancelled());
            classic.acceptedDamage(damage); when(victim.getLastDamageCause()).thenReturn(damage);
            remaining.set(victim.getMaximumNoDamageTicks());
            health -= damage.getFinalDamage(); damageCount++;
            Vector before = victim.getVelocity().clone();
            var base = knockback(); listener.knockback(base); classic.finishedKnockback(base);
            assertFalse(base.isCancelled()); swordVectors++;
            when(victim.getVelocity()).thenReturn(before.clone().add(base.getKnockback()));
            var sprintComponent = knockback(); listener.knockback(sprintComponent);
            assertTrue(sprintComponent.isCancelled());
            var packet = new PlayerVelocityEvent(victim, before); classic.beginVelocity(packet);
            packet.setVelocity(new Vector(1, 8, 0)); classic.velocity(packet);
            assertEquals(new Vector(0.4, 0.36075, 0), packet.getVelocity());
        }
        assertEquals(2, damageCount); assertEquals(14, health, 0); assertEquals(2, swordVectors);
        assertEquals(3, classic.applied()); assertEquals(4, classic.preventedHits());
        verify(victim, times(1)).damage(0, rodSource); verify(victim, never()).setNoDamageTicks(0);
        verify(attacker, never()).resetCooldown();
    }
    @Test public void rodFollowupIntervalIsConfigurableWithoutChangingRodRepeatInterval() {
        for (int interval : new int[]{1, 4, 14}) {
            settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(10, 4, true, true, false, true, 2, interval));
            when(victim.getTicksLived()).thenReturn(100);
            FishHook hook = rodHook(); rodDamage(hook, event -> {});
            assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
            int effective = Math.max(10, interval);
            when(victim.getTicksLived()).thenReturn(100 + effective - 1);
            var early = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(early);
            assertTrue(early.isCancelled());
            when(victim.getTicksLived()).thenReturn(100 + effective);
            var boundary = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(boundary);
            assertFalse(boundary.isCancelled());
            verify(victim, atLeastOnce()).setNoDamageTicks(20);
        }
    }
    @Test public void rodFollowupDoesNotAddAMeleeWindowAfterSwitchingToModern() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(sword);
        assertFalse(sword.isCancelled());
        var damage = damage(); classic.guardDamage(damage); verify(damage, never()).setCancelled(true);
    }
    @Test public void previousRodVelocityEventCannotOverwriteOrConsumeNewMeleeProtection() {
        classic.applied(victim, new Vector(0.5, 0.34, 0), settings,
                KnockbackMathTest.hit(HitType.FISHING_ROD, true, false, false, 1, false));
        var rodPacket = new PlayerVelocityEvent(victim, new Vector()); classic.beginVelocity(rodPacket);
        classic.acceptedDamage(damage());
        var sword = knockback(); listener.knockback(sword); classic.finishedKnockback(sword);
        when(victim.getVelocity()).thenReturn(new Vector(0.4, 0.36075, 0));
        rodPacket.setVelocity(new Vector(0.2, 0.25, 0)); classic.velocity(rodPacket);
        assertEquals(new Vector(0.2, 0.25, 0), rodPacket.getVelocity());
        var swordPacket = new PlayerVelocityEvent(victim, new Vector()); classic.beginVelocity(swordPacket);
        swordPacket.setVelocity(new Vector(0.4, 8, 0)); classic.velocity(swordPacket);
        assertEquals(new Vector(0.4, 0.36075, 0), swordPacket.getVelocity());
    }
    @Test public void cancelledRodKnockbackIsNotRetriedOrAppliedThroughAnotherPath() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        doAnswer(call -> {
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0.4, 0.4, 0));
            listener.knockback(event);
            event.setCancelled(true); classic.finishedKnockback(event);
            return null;
        }).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).setVelocity(any()); assertEquals(0, classic.applied());
        verify(victim, never()).playHurtAnimation(anyFloat());
        verify(hook).setHookedEntity(null); verify(hook, never()).remove();
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(sword);
        assertFalse(sword.isCancelled());
    }
    @Test public void verticalRodContactUsesCapturedYawForTheNativeRequest() {
        FishHook hook = rodHook(); when(hook.getVelocity()).thenReturn(new Vector(0, -.5, 0));
        when(attacker.getLocation()).thenReturn(new Location(null, 0, 64, 0, -90f, 0));
        rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, .4));
        verify(victim).knockback(eq(.4), doubleThat(x -> Math.abs(x + 1) < 1e-8), doubleThat(z -> Math.abs(z) < 1e-8));
    }
    @Test public void rodMakesRealZeroDamageHitWithHurtAnimationAndShortSwordProtection() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        classic.rodImpact(hook, attacker, victim, 0.4); classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, times(1)).damage(0, rodSource);
        verify(rodSourceBuilder).withDirectEntity(hook); verify(rodSourceBuilder).withCausingEntity(attacker);
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
        var order = inOrder(victim, hook);
        order.verify(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        order.verify(hook).setHookedEntity(null); order.verify(hook).setVelocity(new Vector(0, -0.05, 0));
        order.verify(victim).setVelocity(any());
        order.verify(victim).playHurtAnimation(-90f);
        order.verify(victim).hideEntity(plugin, hook);
        order.verify(hook).setHookedEntity(victim);
        order.verify(hook).setVelocity(new Vector());
        verify(attacker, never()).hideEntity(any(), any());
        verify(victim).setNoDamageTicks(20); verify(victim).setLastDamage(0);
        verify(victim, never()).setNoDamageTicks(0); verify(victim, never()).setHealth(anyDouble());
        var nextMelee = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(nextMelee);
        assertTrue(nextMelee.isCancelled()); assertEquals(1, classic.applied());
    }
    @Test public void cancellationAfterKnockbackMonitorStillRejectsVelocityNotificationAndProtection() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        doAnswer(call -> {
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0.4, 0.4, 0));
            listener.knockback(event); classic.finishedKnockback(event);
            event.setCancelled(true); // A later MONITOR handler ran before native velocity application.
            return null;
        }).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        var velocity = new PlayerVelocityEvent(victim, new Vector(0.1, 0.2, 0));
        classic.beginVelocity(velocity); velocity.setVelocity(new Vector(0.1, 8, 0)); classic.velocity(velocity);
        assertEquals(new Vector(0.1, 8, 0), velocity.getVelocity());
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(sword);
        assertFalse(sword.isCancelled());
    }
    @Test public void oldFourTickSettingCannotStackRodsOrExtendTheTenTickWindow() {
        settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(10, 4, true, true, false, true, 2, 4));
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        AtomicInteger remaining = new AtomicInteger();
        when(victim.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(victim).setNoDamageTicks(anyInt());
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        assertEquals(20, remaining.get());
        for (int tick = 101; tick < 110; tick++) {
            when(victim.getTicksLived()).thenReturn(tick); remaining.decrementAndGet();
            FishHook recast = rodHook();
            assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(recast, attacker, victim, 0.4));
            assertEquals(120 - tick, remaining.get());
            verify(recast, never()).setVelocity(any());
        }
        when(victim.getTicksLived()).thenReturn(110); remaining.decrementAndGet();
        FishHook boundary = rodHook(); rodDamage(boundary, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(boundary, attacker, victim, 0.4));
        verify(victim, times(2)).damage(0, rodSource);
        verify(victim, times(2)).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).setNoDamageTicks(0);
        assertEquals(2, classic.applied());
    }
    @Test public void repeatedCastsStayBlockedEvenIfAnotherPluginClearsNativeImmunity() {
        FishHook first = rodHook(); rodDamage(first, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(first, attacker, victim, 0.4));
        when(victim.getNoDamageTicks()).thenReturn(0);
        for (int tick : new int[]{102, 104, 106, 108, 109}) {
            when(victim.getTicksLived()).thenReturn(tick);
            FishHook recast = rodHook();
            assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(recast, attacker, victim, 0.4));
            verify(recast, never()).remove();
        }
        verify(victim, times(1)).damage(0, rodSource);
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, times(1)).playHurtAnimation(anyFloat());
    }
    @Test public void nestedRodAndSwordBeforeDamageMonitorCannotStack() {
        FishHook hook = rodHook();
        FishHook nested = mock(FishHook.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(nested)).thenReturn(true);
        doAnswer(call -> {
            assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(nested, attacker, victim, 0.4));
            var sword = new PrePlayerAttackEntityEvent(attacker, victim, true);
            classic.beforeAttack(sword); assertTrue(sword.isCancelled());
            var event = new EntityDamageByEntityEvent(hook, victim, EntityDamageEvent.DamageCause.PROJECTILE, rodSource, 0);
            classic.guardDamage(event); assertFalse(event.isCancelled());
            classic.acceptedDamage(event); when(victim.getLastDamageCause()).thenReturn(event);
            return null;
        }).when(victim).damage(eq(0d), any(DamageSource.class));
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verify(victim, times(1)).damage(0, rodSource);
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
        when(victim.getTicksLived()).thenReturn(110);
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true);
        classic.beforeAttack(sword); assertFalse(sword.isCancelled());
    }
    @Test public void positiveDamageAddedByAnotherPluginKeepsItsFullDamageWindow() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {
            event.setDamage(2);
            when(victim.getLastDamage()).thenReturn(2d);
            when(victim.getNoDamageTicks()).thenReturn(20);
        });
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, never()).setNoDamageTicks(anyInt());
        verify(victim, never()).setLastDamage(anyDouble());
        verify(victim, never()).playHurtAnimation(anyFloat());
        when(victim.getTicksLived()).thenReturn(102);
        var early = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(early);
        assertTrue(early.isCancelled());
        when(victim.getTicksLived()).thenReturn(110);
        var allowed = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(allowed);
        assertFalse(allowed.isCancelled());
    }
    @Test public void protectionInstalledDuringZeroDamageEventIsNotShortened() {
        FishHook hook = rodHook(); rodDamage(hook, event -> when(victim.getNoDamageTicks()).thenReturn(35));
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, never()).setNoDamageTicks(anyInt());
        verify(victim, never()).setLastDamage(anyDouble());
    }
    @Test public void rodIntervalLongerThanMeleeDoesNotCreateAnExtendedNativeImmunity() {
        settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(1, 4, true, true));
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim).setNoDamageTicks(2);
        when(victim.getTicksLived()).thenReturn(101);
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verify(victim, times(1)).damage(0, rodSource);
    }
    @Test public void impactStrengthPointFourUsesFullConfiguredRodVectorAndPointTwoUsesHalf() {
        settings = new Settings(true, false, true, true, Set.of(), Map.of("default", KnockbackMathTest.profile(
                "classic.horizontal-ground", 0.5274, "classic.horizontal-air", 0.5274,
                "classic.vertical-ground", 0.361375, "classic.vertical-air", 0.361375)), Map.of(), Map.of())
                .withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        var results = new ArrayList<Vector>();
        org.mockito.stubbing.Answer<Object> collect = call -> {
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0.2, 0.2, 0));
            listener.knockback(event); classic.finishedKnockback(event); results.add(event.getKnockback());
            return null;
        };
        doAnswer(collect).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        classic.rodImpact(hook, attacker, victim, 0.4);
        FishHook recast = rodHook(); rodDamage(recast, event -> {});
        doAnswer(collect).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        when(victim.getTicksLived()).thenReturn(110); classic.rodImpact(recast, attacker, victim, 0.2);
        assertEquals(new Vector(0.5274, 0.361375, 0), results.get(0));
        assertEquals(new Vector(0.2637, 0.1806875, 0), results.get(1));
    }
    @Test public void retainedHookCannotHitAgainAfterTheVictimImmunityExpires() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        when(victim.getTicksLived()).thenReturn(125);
        when(victim.getNoDamageTicks()).thenReturn(0);
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verify(victim, times(1)).damage(0, rodSource);
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(hook, times(1)).setHookedEntity(victim);
        verify(victim, times(1)).hideEntity(plugin, hook);
        verify(hook, times(1)).setVelocity(new Vector());
        verify(hook, never()).remove();
    }
    @Test public void nativeNonPlayerZeroDamageWindowAlsoUsesRodTiming() {
        settings = new Settings(true, true, true, true, Set.of(), settings.profiles(), Map.of(), Map.of())
                .withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
        LivingEntity mob = mock(LivingEntity.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(mob)).thenReturn(true);
        when(mob.getScheduler()).thenReturn(mock(EntityScheduler.class));
        when(mob.getUniqueId()).thenReturn(UUID.randomUUID());
        when(mob.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        when(mob.getMaximumNoDamageTicks()).thenReturn(20); when(mob.getTicksLived()).thenReturn(100);
        when(mob.getVelocity()).thenReturn(new Vector());
        when(mob.getLocation()).thenReturn(new Location(null, 1, 64, 0));
        AtomicInteger remaining = new AtomicInteger();
        when(mob.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(mob).setNoDamageTicks(anyInt());
        when(tracker.kind(mob)).thenReturn(CombatantKind.OTHER);
        FishHook hook = rodHook();
        doAnswer(call -> { ((Runnable)call.getArgument(4)).run(); return null; })
                .when(tracker).withSource(eq(attacker), eq(mob), eq(hook), eq(HitType.FISHING_ROD), any());
        doAnswer(call -> {
            var event = new EntityDamageByEntityEvent(hook, mob, EntityDamageEvent.DamageCause.PROJECTILE, rodSource, 0);
            classic.acceptedDamage(event); when(mob.getLastDamageCause()).thenReturn(event);
            remaining.set(20); // Native non-player damage(0) established ordinary immunity.
            return null;
        }).when(mob).damage(eq(0d), any(DamageSource.class));
        when(tracker.context(eq(mob), any(), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.FISHING_ROD, true, false, false, 1, false));
        doAnswer(call -> {
            var event = new EntityKnockbackEvent(mob, EntityKnockbackEvent.Cause.UNKNOWN, new Vector(0.4, 0.4, 0));
            listener.knockback(event); classic.finishedKnockback(event);
            return null;
        }).when(mob).knockback(anyDouble(), anyDouble(), anyDouble());
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, mob, 0.4));
        assertEquals(20, remaining.get()); verify(mob, never()).setNoDamageTicks(0);
    }
    @Test public void immediateRodConfirmsThenFlashesBeforeSendingOneProtectedVelocityAndAttaching() {
        RodVelocity.Transport transport = mock(RodVelocity.Transport.class);
        doCallRealMethod().when(transport).sendRod(any(), any());
        classic = new ClassicCombat(plugin, () -> settings, store, tracker, RodVelocity.immediate(transport));
        listener = new KnockbackListener(() -> settings, store, tracker, () -> true, classic);
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        Vector actual = new Vector(0.5, 0.34, 0);
        doAnswer(call -> {
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN, actual);
            listener.knockback(event); classic.finishedKnockback(event);
            when(victim.getVelocity()).thenReturn(actual);
            return null;
        }).when(victim).knockback(anyDouble(), anyDouble(), anyDouble());
        doAnswer(call -> {
            PlayerVelocityEvent event = call.getArgument(0);
            classic.beginVelocity(event);
            event.setVelocity(new Vector(0, 8, 0)); // a velocity synchronizer attempted to replace Y
            classic.velocity(event);
            return null;
        }).when(manager).callEvent(isA(PlayerVelocityEvent.class));
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        var order = inOrder(hook, transport, victim, manager);
        order.verify(hook).setVelocity(new Vector(0, -0.05, 0));
        order.verify(manager).callEvent(isA(PlayerVelocityEvent.class));
        order.verify(transport).flash(victim, rodSource);
        order.verify(victim).playHurtAnimation(-90f);
        order.verify(transport).send(victim, actual);
        order.verify(victim).hideEntity(plugin, hook);
        order.verify(hook).setHookedEntity(victim);
        verify(transport, times(1)).send(any(), any());
        verify(transport, times(1)).sendRod(victim, actual);
        verify(manager, times(1)).callEvent(isA(PlayerVelocityEvent.class));
        var later = new PlayerVelocityEvent(victim, new Vector(0, 1, 0));
        classic.beginVelocity(later); classic.velocity(later);
        assertEquals(new Vector(0, 1, 0), later.getVelocity());
    }
    @Test public void cancelledImmediateVelocityRemovesOnlyItsRodImmunityAndSwordLock() {
        RodVelocity.Transport transport = mock(RodVelocity.Transport.class);
        classic = new ClassicCombat(plugin, () -> settings, store, tracker, RodVelocity.immediate(transport));
        listener = new KnockbackListener(() -> settings, store, tracker, () -> true, classic);
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        AtomicInteger remaining = new AtomicInteger();
        when(victim.getNoDamageTicks()).thenAnswer(call -> remaining.get());
        doAnswer(call -> { remaining.set(call.getArgument(0)); return null; }).when(victim).setNoDamageTicks(anyInt());
        Vector before = victim.getVelocity().clone();
        doAnswer(call -> {
            PlayerVelocityEvent event = call.getArgument(0);
            classic.beginVelocity(event); event.setCancelled(true); classic.velocity(event);
            return null;
        }).when(manager).callEvent(isA(PlayerVelocityEvent.class));
        assertEquals(ClassicCombat.RodResult.REJECTED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verify(transport).discard(victim, before); verify(transport, never()).send(any(), any());
        verify(transport, never()).sendRod(any(), any());
        verify(transport, never()).flash(any(), any());
        verify(victim, never()).playHurtAnimation(anyFloat());
        verify(victim, never()).hideEntity(any(), any());
        verify(hook, never()).setHookedEntity(victim);
        assertEquals(0, remaining.get());
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(sword);
        assertFalse(sword.isCancelled());
    }
    @Test public void modeChangeInsideHookHideCannotAttachOrReplayTheAcceptedAnimation() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        doAnswer(call -> {
            settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
            return null;
        }).when(victim).hideEntity(plugin, hook);
        // The accepted velocity was already delivered before the hide event changed mode.
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        var order = inOrder(victim);
        order.verify(victim).playHurtAnimation(-90f);
        order.verify(victim).hideEntity(plugin, hook);
        order.verify(victim).showEntity(plugin, hook);
        verify(hook, never()).setHookedEntity(victim);
        verify(victim, times(1)).playHurtAnimation(anyFloat());
    }
    @Test public void regionChangeInsideHookHideDoesNotReadForeignVictimOrAttach() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {});
        doAnswer(call -> {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(false);
            clearInvocations(victim);
            return null;
        }).when(victim).hideEntity(plugin, hook);
        assertEquals(ClassicCombat.RodResult.APPLIED, classic.rodImpactResult(hook, attacker, victim, 0.4));
        verifyNoInteractions(victim);
        verify(hook, never()).setHookedEntity(victim);
    }
    @Test public void lateCancelledRodDamageProducesNoAnimationKnockbackOrImmunity() {
        FishHook hook = rodHook(); rodDamage(hook, event -> event.setCancelled(true));
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim).damage(0, rodSource);
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).playHurtAnimation(anyFloat()); verify(hook).setHookedEntity(null); verify(hook, never()).remove();
        verify(victim, never()).hideEntity(any(), any());
        verify(hook, never()).setHookedEntity(victim);
        verify(victim, never()).setNoDamageTicks(anyInt());
        assertEquals(0, classic.applied());
        var sword = new PrePlayerAttackEntityEvent(attacker, victim, true); classic.beforeAttack(sword);
        assertFalse(sword.isCancelled());
    }
    @Test public void rejectedNativeDamageWithoutAnEventDoesNotFakeAHit() {
        FishHook hook = rodHook();
        classic.rodImpact(hook, attacker, victim, 0.4); // e.g. PvP disabled or creative immunity.
        verify(victim).damage(0, rodSource);
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).playHurtAnimation(anyFloat());
        verify(hook).setHookedEntity(null); verify(hook, never()).remove();
    }
    @Test public void rodNeverClearsAnExistingDamageWindowToForceAHit() {
        FishHook hook = rodHook();
        when(victim.getNoDamageTicks()).thenReturn(15); when(victim.getLastDamage()).thenReturn(3d);
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, never()).damage(anyDouble(), any(DamageSource.class));
        verify(victim, never()).setNoDamageTicks(anyInt()); verify(victim, never()).setLastDamage(anyDouble());
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
    }
    @Test public void modeChangeDuringRodDamageCannotCommitOldClassicEffects() {
        FishHook hook = rodHook(); rodDamage(hook, event -> settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults()));
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, never()).knockback(anyDouble(), anyDouble(), anyDouble());
        verify(victim, never()).playHurtAnimation(anyFloat()); verify(hook).setHookedEntity(null); verify(hook).remove();
    }
    @Test public void nativeKnockbackInsideRodDamageIsSuppressedBeforeOneClassicVector() {
        FishHook hook = rodHook(); rodDamage(hook, event -> {
            var nativeEvent = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.DAMAGE, new Vector(2, 2, 2));
            classic.nativeRodDamageKnockback(nativeEvent); assertTrue(nativeEvent.isCancelled());
        });
        classic.rodImpact(hook, attacker, victim, 0.4);
        assertEquals(1, classic.applied());
        verify(victim, times(1)).knockback(anyDouble(), anyDouble(), anyDouble());
    }
    @Test public void foreignRegionOrExcludedRodTargetIsNeverDamaged() {
        FishHook hook = rodHook();
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(false);
        clearInvocations(victim);
        classic.rodImpact(hook, attacker, victim, 0.4); verifyNoInteractions(victim);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(true);
        store.excluded(victim.getUniqueId(), true);
        classic.rodImpact(hook, attacker, victim, 0.4);
        verify(victim, never()).damage(anyDouble(), any(DamageSource.class));
    }
    @Test public void exclusionRemovesClassicAttackSpeedAndImmunityChange() {
        classic.reconcile(victim); store.excluded(victim.getUniqueId(), true); classic.reconcile(victim);
        assertTrue(modifiers.isEmpty()); assertEquals(18, immunity.get());
    }
    private org.bukkit.inventory.ItemStack weapon(Material material) {
        var item = mock(org.bukkit.inventory.ItemStack.class);
        when(item.getType()).thenReturn(material);
        return item;
    }
    @Test public void everySpearKeepsNativeCooldownWhileSwordKeepsClassicSpeed() {
        enableModernItems(Arrays.stream(Material.values()).map(Enum::name).filter(name -> name.endsWith("_SPEAR")).toArray(String[]::new));
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(victim.getInventory()).thenReturn(inventory);
        var key = new NamespacedKey(plugin, "classic_attack_speed");
        int tested = 0;
        for (Material material : Material.values()) {
            if (!material.name().endsWith("_SPEAR")) continue;
            var sword = weapon(Material.IRON_SWORD);
            var spear = weapon(material);
            when(inventory.getItemInMainHand()).thenReturn(sword);
            classic.reconcile(victim);
            assertEquals(1024, modifiers.get(key).getAmount(), 0);
            when(inventory.getItemInMainHand()).thenReturn(spear);
            classic.reconcile(victim);
            assertFalse(material + " must not receive the classic speed bonus", modifiers.containsKey(key));
            tested++;
        }
        assertEquals(7, tested);
        verify(speed, never()).setBaseValue(anyDouble());
    }
    @Test public void hotbarSelectionUsesDestinationBeforeInventoryChanges() {
        enableModernItems("IRON_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD); var spear = weapon(Material.IRON_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(sword);
        when(inventory.getItem(0)).thenReturn(sword); when(inventory.getItem(1)).thenReturn(spear);
        classic.reconcile(victim);
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 0, 1));
        assertTrue(modifiers.isEmpty());
        // Even before the deferred refresh, changing back restores the sword's classic speed.
        when(inventory.getItemInMainHand()).thenReturn(spear);
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 1, 0));
        assertEquals(1, modifiers.size());
        verify(victim.getScheduler(), never()).run(any(), any(), any());
    }
    @Test public void offhandSwapUsesProspectiveMainHandWithoutWaitingATick() {
        enableModernItems("NETHERITE_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD); var spear = weapon(Material.NETHERITE_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(sword);
        classic.reconcile(victim);
        classic.swap(new org.bukkit.event.player.PlayerSwapHandItemsEvent(victim, spear, sword));
        assertTrue(modifiers.isEmpty());
        when(inventory.getItemInMainHand()).thenReturn(spear);
        classic.swap(new org.bukkit.event.player.PlayerSwapHandItemsEvent(victim, sword, spear));
        assertEquals(1, modifiers.size());
    }
    @Test public void pluginReplacementAndInventoryChangeReadActualHandNotContainerSlot() {
        enableModernItems("DIAMOND_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD); var spear = weapon(Material.DIAMOND_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(sword); classic.reconcile(victim);
        when(inventory.getItemInMainHand()).thenReturn(spear);
        var change = mock(io.papermc.paper.event.player.PlayerInventorySlotChangeEvent.class);
        when(change.getPlayer()).thenReturn(victim);
        classic.slotChanged(change); assertTrue(modifiers.isEmpty());
        when(inventory.getItemInMainHand()).thenReturn(sword);
        var equipment = mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.class);
        when(equipment.getEntity()).thenReturn(victim);
        when(equipment.getEquipmentChanges()).thenReturn(Map.of(org.bukkit.inventory.EquipmentSlot.HAND,
                mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.EquipmentChange.class)));
        classic.equipment(equipment); assertEquals(1, modifiers.size());
        when(inventory.getItemInMainHand()).thenReturn(spear);
        classic.equipment(equipment); assertTrue(modifiers.isEmpty());
    }
    @Test public void spearPreservesForeignModifiersAndNativeBase() {
        enableModernItems("WOODEN_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var spear = weapon(Material.WOODEN_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        var foreignKey = new NamespacedKey("other", "custom_speed");
        var foreign = new AttributeModifier(foreignKey, 0.25, AttributeModifier.Operation.ADD_NUMBER);
        modifiers.put(foreignKey, foreign);
        classic.reconcile(victim);
        assertEquals(2, modifiers.size());
        when(inventory.getItemInMainHand()).thenReturn(spear);
        classic.reconcile(victim); classic.reconcile(victim);
        assertEquals(Map.of(foreignKey, foreign), modifiers);
        verify(speed, never()).setBaseValue(anyDouble());
        verify(speed, never()).removeModifier(foreignKey);
    }
    @Test public void highModeAndExcludedPlayersNeverGainClassicSpeedWhenSwitchingWeapons() {
        enableModernItems("IRON_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD); var spear = weapon(Material.IRON_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItem(0)).thenReturn(sword); when(inventory.getItem(1)).thenReturn(spear);
        classic.reconcile(victim);
        store.excluded(victim.getUniqueId(), true);
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 1, 0));
        assertTrue(modifiers.isEmpty());
        classic.held(new org.bukkit.event.player.PlayerItemHeldEvent(victim, 0, 1));
        assertTrue(modifiers.isEmpty());
        store.excluded(victim.getUniqueId(), false);
        settings = settings.withMode(CombatMode.MODERN, ClassicSettings.defaults());
        classic.swap(new org.bukkit.event.player.PlayerSwapHandItemsEvent(victim, sword, spear));
        assertTrue(modifiers.isEmpty());
    }
    @Test public void spearRespawnAndRepeatedReconcileDoNotReintroduceBonus() {
        enableModernItems("GOLDEN_SPEAR");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var spear = weapon(Material.GOLDEN_SPEAR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(spear);
        var joined = mock(org.bukkit.event.player.PlayerJoinEvent.class);
        when(joined.getPlayer()).thenReturn(victim);
        classic.join(joined);
        var respawn = mock(org.bukkit.event.player.PlayerRespawnEvent.class);
        when(respawn.getPlayer()).thenReturn(victim);
        EntityScheduler scheduler = victim.getScheduler();
        doAnswer(call -> {
            java.util.function.Consumer<ScheduledTask> action = call.getArgument(1);
            action.accept(mock(ScheduledTask.class));
            return mock(ScheduledTask.class);
        }).when(scheduler).run(any(), any(), any());
        classic.respawn(respawn); classic.reconcile(victim);
        assertTrue(modifiers.isEmpty());
        assertEquals(settings.classic().hitIntervalTicks() * 2, immunity.get());
        verify(speed, never()).addTransientModifier(any());
    }
    @Test public void nullAndEmptyHandRetainClassicSpeed() {
        classic.reconcile(victim); assertEquals(1, modifiers.size());
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var air = weapon(Material.AIR);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(air);
        classic.reconcile(victim); assertEquals(1, modifiers.size());
        verify(speed, times(1)).addTransientModifier(any());
    }
    @Test public void allEquipmentEntryPointsUseConfigurableMaceExceptionAndHonorRemoval() {
        enableModernItems("MACE");
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var sword = weapon(Material.IRON_SWORD); var mace = weapon(Material.MACE);
        when(victim.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(sword); classic.reconcile(victim);
        classic.swap(new org.bukkit.event.player.PlayerSwapHandItemsEvent(victim, mace, sword));
        assertTrue(modifiers.isEmpty());
        when(inventory.getItemInMainHand()).thenReturn(mace);
        var slot = mock(io.papermc.paper.event.player.PlayerInventorySlotChangeEvent.class);
        when(slot.getPlayer()).thenReturn(victim); classic.slotChanged(slot); assertTrue(modifiers.isEmpty());
        var equipment = mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.class);
        when(equipment.getEntity()).thenReturn(victim);
        when(equipment.getEquipmentChanges()).thenReturn(Map.of(org.bukkit.inventory.EquipmentSlot.HAND,
                mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.EquipmentChange.class)));
        classic.equipment(equipment); assertTrue(modifiers.isEmpty());
        settings = settings.withItems(ItemCombat.empty()); classic.slotChanged(slot); assertEquals(1, modifiers.size());
        // Spears must also follow item.yml: removing the exception restores Classic behavior.
        var spear = weapon(Material.IRON_SPEAR);
        when(inventory.getItemInMainHand()).thenReturn(spear);
        classic.equipment(equipment); assertEquals(1, modifiers.size());
    }
    @Test public void foreignRegionEquipmentEventsNeverReadInventoryOrAttributes() {
        var held = new org.bukkit.event.player.PlayerItemHeldEvent(victim, 0, 1);
        var swap = new org.bukkit.event.player.PlayerSwapHandItemsEvent(victim, null, null);
        var slot = mock(io.papermc.paper.event.player.PlayerInventorySlotChangeEvent.class);
        when(slot.getPlayer()).thenReturn(victim);
        var equipment = mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.class);
        when(equipment.getEntity()).thenReturn(victim);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(false);
        clearInvocations(victim, speed);
        classic.held(held); classic.swap(swap); classic.slotChanged(slot); classic.equipment(equipment);
        verifyNoInteractions(victim, speed);
    }
    @Test public void nonMainHandEquipmentChangeDoesNotTouchCombatAttributes() {
        var equipment = mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.class);
        when(equipment.getEntity()).thenReturn(victim);
        when(equipment.getEquipmentChanges()).thenReturn(Map.of(org.bukkit.inventory.EquipmentSlot.OFF_HAND,
                mock(io.papermc.paper.event.entity.EntityEquipmentChangedEvent.EquipmentChange.class)));
        clearInvocations(victim, speed);
        classic.equipment(equipment);
        verify(victim, never()).getInventory(); verifyNoInteractions(speed);
    }
    @Test public void tickCounterWrapDoesNotBlockForever() {
        assertTrue(ClassicCombat.within(Integer.MAX_VALUE, Integer.MIN_VALUE + 2, 10));
        assertFalse(ClassicCombat.within(Integer.MAX_VALUE, Integer.MIN_VALUE + 9, 10));
        assertFalse(ClassicCombat.within(100, 1, 10));
    }
    @Test public void consecutiveAcceptedHitsReplaceMomentumAndDeduplicateForPlayersAndBots() {
        for (CombatantKind kind : new CombatantKind[]{CombatantKind.PLAYER, CombatantKind.BOT}) {
            when(tracker.kind(victim)).thenReturn(kind);
            for (int index = 0; index < 8; index++) {
                when(victim.getTicksLived()).thenReturn(100 + index * 10 + (kind == CombatantKind.BOT ? 100 : 0));
                Vector before = new Vector(index * 0.2, index % 2 == 0 ? -0.3 : 0.4, -index * 0.1);
                when(victim.getVelocity()).thenReturn(before);
                classic.acceptedDamage(damage());
                var first = knockback(); listener.knockback(first); classic.finishedKnockback(first);
                Vector after = before.clone().add(first.getKnockback());
                assertEquals(0.4, after.getX(), 1e-12);
                assertEquals(0.36075, after.getY(), 1e-12);
                assertEquals(0, after.getZ(), 1e-12);
                when(victim.getVelocity()).thenReturn(after);
                var extra = knockback(); listener.knockback(extra);
                assertTrue(extra.isCancelled());
                var velocity = new PlayerVelocityEvent(victim, new Vector(0.4, 8, 0));
                classic.beginVelocity(velocity); classic.velocity(velocity);
                assertEquals(0.36075, velocity.getVelocity().getY(), 1e-12);
            }
        }
        assertEquals(16, classic.applied());
    }
    @Test public void classicClientSprintProducesConsistentVectorsAfterNativeResetsAndHonorsStop() {
        // Exercise the actual tracker -> accepted damage -> classic vector -> velocity protection path.
        tracker = new CombatTracker(plugin, () -> settings);
        classic = new ClassicCombat(plugin, () -> settings, store, tracker);
        listener = new KnockbackListener(() -> settings, store, tracker, () -> true, classic);
        when(attacker.getType()).thenReturn(EntityType.PLAYER);
        when(victim.getType()).thenReturn(EntityType.PLAYER);
        tracker.toggleSprint(new org.bukkit.event.player.PlayerToggleSprintEvent(attacker, true));
        for (int index = 0; index < 5; index++) {
            int tick = 100 + index * 10;
            when(attacker.getTicksLived()).thenReturn(tick);
            when(victim.getTicksLived()).thenReturn(tick);
            if (index == 4) tracker.toggleSprint(new org.bukkit.event.player.PlayerToggleSprintEvent(attacker, false));
            tracker.preAttack(new PrePlayerAttackEntityEvent(attacker, victim, true));
            when(attacker.isSprinting()).thenReturn(false);
            Vector before = new Vector(index * 0.3, -0.2, 0.5);
            when(victim.getVelocity()).thenReturn(before);
            classic.acceptedDamage(damage());
            var event = knockback(); listener.knockback(event); classic.finishedKnockback(event);
            Vector after = before.clone().add(event.getKnockback());
            assertEquals(index == 4 ? 0.4 : 0.9, after.getX(), 1e-12);
            assertEquals(index == 4 ? 0.36075 : 0.46075, after.getY(), 1e-12);
            assertEquals(0, after.getZ(), 1e-12);
            when(victim.getVelocity()).thenReturn(after);
            var extra = knockback(); listener.knockback(extra); assertTrue(extra.isCancelled());
            var packet = new PlayerVelocityEvent(victim, new Vector(0.4, 8, 0));
            classic.beginVelocity(packet); classic.velocity(packet); assertEquals(after, packet.getVelocity());
        }
        verify(attacker, never()).setSprinting(anyBoolean());
    }
    @Test public void acceptedHitsNeverQueueAnExtraSprintResetEvenWithStopSprintEnabled() {
        for (boolean enabled : new boolean[]{false, true}) {
            settings = settings.withMode(CombatMode.CLASSIC, new ClassicSettings(10, 4, true, true, enabled, true, 2));
            UUID id = attacker.getUniqueId();
            when(tracker.source(eq(attacker), any())).thenReturn(new CombatTracker.Source(id, id, CombatantKind.PLAYER, HitType.MELEE, true, 1));
            classic.acceptedDamage(damage());
        }
        verify(attacker, never()).setSprinting(anyBoolean());
        EntityScheduler scheduler = attacker.getScheduler();
        verify(scheduler, never()).run(any(), any(), any());
    }
    @Test public void recentPlayerJumpIsRecognizedAsJumpResetByClassicCalculation() {
        when(victim.isOnGround()).thenReturn(true);
        classic.reconcile(victim);
        org.bukkit.Input input = mock(org.bukkit.Input.class);
        when(input.isJump()).thenReturn(true);
        classic.input(new org.bukkit.event.player.PlayerInputEvent(victim, input));
        classic.jump(new com.destroystokyo.paper.event.player.PlayerJumpEvent(victim,
                new Location(null, 1, 64, 0), new Location(null, 1, 64.1, 0)));
        when(victim.isOnGround()).thenReturn(false);
        when(victim.getVelocity()).thenReturn(new Vector(0.8, 0.42, -0.2));
        classic.move(new org.bukkit.event.player.PlayerMoveEvent(victim,
                new Location(null, 1, 64, 0), new Location(null, 1, 64.1, 0)));
        when(victim.getTicksLived()).thenReturn(101);
        classic.acceptedDamage(damage());
        HitContext air = new HitContext(victim.getUniqueId(), attacker.getUniqueId(), attacker.getUniqueId(), HitType.MELEE,
                CombatantKind.PLAYER, CombatantKind.PLAYER, "ENTITY_ATTACK", false, false, false, 1, false);
        var calculation = classic.calculate(knockback(), air, KnockbackMathTest.profile(), settings);
        assertNotNull(calculation);
        Vector finalVelocity = new Vector(0.8, 0.42, -0.2).add(calculation.impulse());
        assertEquals(new Vector(0.8, 0.24775, -0.1), finalVelocity);
    }
}
