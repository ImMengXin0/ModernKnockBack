package cn.mx.modernkb;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.combat.*;
import cn.mx.modernkb.config.*;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.util.Vector;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ModernDeliveryTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private MockedStatic<Bukkit> bukkit;
    private Settings config;
    private ClassicCombat dispatch;
    private CombatTracker tracker;
    private KnockbackListener listener;
    private Player victim;
    private AbstractArrow arrow;
    private EntityDamageByEntityEvent damage;
    private final Vector target = new Vector(.38, -.16, -.1);
    private final Vector aged = new Vector(.38 * .91F, (-.16 - .08) * .98F, -.1 * .91F);

    @BeforeClass public static void attributes() { ClassicCombatTest.bootstrapAttributes(); }
    @Before public void setup() {
        bukkit = mockStatic(Bukkit.class);
        var manager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
        bukkit.when(Bukkit::getMinecraftVersion).thenReturn("1.21.11");
        victim = mock(Player.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(true);
        when(victim.getUniqueId()).thenReturn(UUID.randomUUID());
        when(victim.hasGravity()).thenReturn(true);
        var gravity = mock(AttributeInstance.class);
        when(gravity.getValue()).thenReturn(.08);
        when(victim.getAttribute(Attribute.GRAVITY)).thenReturn(gravity);
        arrow = mock(AbstractArrow.class);
        damage = mock(EntityDamageByEntityEvent.class);
        var source = mock(DamageSource.class);
        when(source.getDirectEntity()).thenReturn(arrow);
        when(damage.getDamageSource()).thenReturn(source);
        when(victim.getLastDamageCause()).thenReturn(damage);
        tracker = mock(CombatTracker.class);
        when(tracker.kind(victim)).thenReturn(CombatantKind.PLAYER);
        when(tracker.context(eq(victim), same(arrow), anyString(), anyBoolean()))
                .thenReturn(KnockbackMathTest.hit(HitType.ARROW, false, false, false, 1, false));
        config = new Settings(true, false, true, true, Set.of(), Map.of("default", KnockbackMathTest.profile()), Map.of(), Map.of());
        var players = new PlayerStore(temporary.getRoot().toPath().resolve("players.yml"));
        dispatch = new ClassicCombat(mock(Plugin.class), () -> config, players, tracker);
        listener = new KnockbackListener(() -> config, players, tracker, () -> false, dispatch);
    }
    @After public void close() { bukkit.close(); }

    private EntityKnockbackEvent hit() {
        var before = new Vector(.16, -.16, .1);
        when(victim.getVelocity()).thenReturn(before);
        var event = new EntityPushedByEntityAttackEvent(victim, EntityKnockbackEvent.Cause.ENTITY_ATTACK,
                arrow, target.clone().subtract(before));
        dispatch.nativeRodDamageKnockback(event);
        listener.knockback(event);
        when(victim.getVelocity()).thenReturn(aged.clone());
        return event;
    }

    private Vector send(Vector current) {
        var event = new PlayerVelocityEvent(victim, current.clone());
        dispatch.beginVelocity(event);
        dispatch.velocity(event);
        verify(victim, never()).setVelocity(any());
        return event.getVelocity();
    }

    @Test public void onlyRepairsOneAgedTrackerDeliveryOnOlderCores() {
        for (String version : List.of("1.21.11", "26.1.2", "26.2", "26.3")) {
            bukkit.when(Bukkit::getMinecraftVersion).thenReturn(version);
            hit();
            assertEquals(target, send(aged));
            assertEquals(aged, send(aged));
        }
        bukkit.when(Bukkit::getMinecraftVersion).thenReturn("26.4");
        hit();
        assertEquals(aged, send(aged));
    }

    @Test public void onlyRealModernHookContactsMayLackDamage() {
        when(victim.getLastDamageCause()).thenReturn(null);
        hit(); // no accepted arrow damage
        assertEquals(aged, send(aged));
        UUID caster = UUID.randomUUID();
        for (UUID source : List.of(caster, UUID.randomUUID())) {
            var hit = new HitContext(victim.getUniqueId(), caster, source, HitType.FISHING_ROD,
                    CombatantKind.PLAYER, CombatantKind.PLAYER, "UNKNOWN", false, false, false, 1, false);
            when(tracker.context(eq(victim), isNull(), eq("UNKNOWN"), anyBoolean())).thenReturn(hit);
            var before = new Vector(0, -.16, 0);
            when(victim.getVelocity()).thenReturn(before);
            var event = new EntityKnockbackEvent(victim, EntityKnockbackEvent.Cause.UNKNOWN,
                    target.clone().subtract(before));
            dispatch.nativeRodDamageKnockback(event);
            listener.knockback(event);
            when(victim.getVelocity()).thenReturn(aged.clone());
            assertEquals(source.equals(caster) ? aged : target, send(aged));
        }
    }

    @Test public void doesNotReplayAfterCancellationReloadModeChangeOrNewDamage() {
        hit().setCancelled(true);
        assertEquals(aged, send(aged));
        hit();
        config = config.withMode(CombatMode.MODERN, config.classic());
        assertEquals(aged, send(aged));
        hit();
        config = config.withMode(CombatMode.CLASSIC, config.classic());
        assertEquals(aged, send(aged));
        config = config.withMode(CombatMode.MODERN, config.classic());
        hit();
        var newer = mock(EntityDamageByEntityEvent.class);
        when(victim.getLastDamageCause()).thenReturn(newer);
        assertEquals(aged, send(aged));
    }

    @Test public void expiresAndDoesNotCorrectWhenWaterOrAnotherPluginOwnsMotion() {
        hit();
        when(victim.getTicksLived()).thenReturn(2);
        assertEquals(aged, send(aged));
        when(victim.isInWater()).thenReturn(true);
        hit();
        assertEquals(aged, send(aged));
        when(victim.isInWater()).thenReturn(false);
        hit();
        var cancelled = new PlayerVelocityEvent(victim, aged.clone());
        cancelled.setCancelled(true);
        dispatch.beginVelocity(cancelled);
        assertEquals(aged, cancelled.getVelocity());
        assertEquals(aged, send(aged));
    }

    @Test public void leavesOtherMotionIntactAndUsesLastComponentOfPunchArrow() {
        hit();
        var external = aged.clone().setZ(.08);
        assertEquals(external, send(external));
        hit();
        when(victim.getVelocity()).thenReturn(target.clone());
        assertEquals(target, send(target));
        hit();
        when(victim.getVelocity()).thenReturn(target.clone());
        var extra = new EntityPushedByEntityAttackEvent(victim, EntityKnockbackEvent.Cause.PUSH,
                arrow, new Vector(.6, .1, 0));
        dispatch.nativeRodDamageKnockback(extra);
        listener.knockback(extra);
        Vector finalMotion = target.clone().add(extra.getKnockback());
        Vector afterStep = new Vector(.98 * .91F, (-.06 - .08) * .98F, -.1 * .91F);
        when(victim.getVelocity()).thenReturn(afterStep);
        assertEquals(finalMotion, send(afterStep));
    }
}
